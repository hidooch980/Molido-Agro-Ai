"""Offline sync -> CRM/ERP bridge: pushed customer, supplier and product records
must be visible to the CRM/ERP read APIs without breaking the sync contract."""
import os
import tempfile
from pathlib import Path

os.environ.setdefault("MOLIDO_JWT_SECRET", "sync-bridge-test-secret-minimum-32-chars")
os.environ.setdefault("MOLIDO_DATA_KEY", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY")
os.environ.setdefault("MOLIDO_DB_PATH", str(Path(tempfile.gettempdir()) / "molido-sync-bridge-tests.sqlite3"))

from fastapi.testclient import TestClient

import app

PASSWORD = "Strong-test-password-123"


def make_client(tmp_path, monkeypatch) -> TestClient:
    monkeypatch.setattr(app, "DB_PATH", tmp_path / "bridge.sqlite3")
    app.init_db()
    return TestClient(app.app)


def account(client: TestClient, username: str) -> dict[str, str]:
    response = client.post("/v1/auth/register", json={"username": username, "password": PASSWORD})
    assert response.status_code == 200, response.text
    return {"Authorization": f"Bearer {response.json()['accessToken']}"}


def push(client, headers, key, entity_type, entity_id, payload, operation="CREATE", base_version=0):
    response = client.post("/v1/sync/push", headers=headers, json={"operations": [{
        "idempotencyKey": key,
        "entityType": entity_type,
        "entityId": entity_id,
        "operation": operation,
        "payload": payload,
        "baseVersion": base_version,
    }]})
    assert response.status_code == 200, response.text
    return response.json()["results"][0]


def test_customer_and_supplier_reach_the_crm(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_parties")

    assert push(client, headers, "op-customer-1", "customer", "cust-1",
                {"name": "مشتری نمونه", "phone": "09120000000"})["status"] == "applied"
    assert push(client, headers, "op-supplier-1", "supplier", "sup-1",
                {"name": "تأمین‌کننده نمونه", "phone": "09121111111"})["status"] == "applied"

    customers = client.get("/v1/crm/customers", headers=headers).json()["items"]
    assert [(item["id"], item["name"]) for item in customers] == [("cust-1", "مشتری نمونه")]
    suppliers = client.get("/v1/erp/suppliers", headers=headers).json()["items"]
    assert [(item["id"], item["name"]) for item in suppliers] == [("sup-1", "تأمین‌کننده نمونه")]


def test_product_mirrors_its_sku_into_the_erp(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_products")

    push(client, headers, "op-product-1", "product", "prod-1",
         {"sku": "CUC-500", "name": "خیار گلخانه‌ای", "unit": "kg", "salePrice": 120000})

    products = client.get("/v1/erp/products", headers=headers).json()["items"]
    assert len(products) == 1
    assert products[0]["id"] == "prod-1"
    assert products[0]["sku"] == "CUC-500"
    assert products[0]["name"] == "خیار گلخانه‌ای"


def test_a_later_update_replaces_the_mirror_instead_of_duplicating_it(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_updates")

    push(client, headers, "op-update-1", "customer", "cust-upd", {"name": "نام اول"})
    push(client, headers, "op-update-2", "customer", "cust-upd", {"name": "نام دوم"}, operation="UPDATE", base_version=1)

    customers = client.get("/v1/crm/customers", headers=headers).json()["items"]
    assert [(item["id"], item["name"]) for item in customers] == [("cust-upd", "نام دوم")]


def test_a_deleted_record_is_removed_from_the_crm(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_deletes")

    push(client, headers, "op-delete-1", "supplier", "sup-del", {"name": "حذف شدنی"})
    push(client, headers, "op-delete-2", "supplier", "sup-del", {}, operation="DELETE", base_version=1)

    assert client.get("/v1/erp/suppliers", headers=headers).json()["items"] == []
    # The tombstone still exists in the generic record store for other devices.
    changes = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    assert [change["deleted"] for change in changes if change["entityId"] == "sup-del"] == [0, 1]


def test_the_bridge_is_account_isolated(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    owner = account(client, "bridge_owner")
    other = account(client, "bridge_other")

    push(client, owner, "op-isolation-1", "customer", "cust-owner", {"name": "مالک"})

    assert client.get("/v1/crm/customers", headers=other).json()["items"] == []


def test_offline_ticket_reaches_crm_and_preserves_domain_status(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_tickets")
    push(client, headers, "ticket-customer-1", "customer", "ticket-customer", {"name": "Buyer"})
    payload = {"customerId": "ticket-customer", "subject": "Quality issue",
               "description": "Please check", "priority": "NORMAL", "status": "OPEN"}
    push(client, headers, "ticket-create-1", "support_ticket", "ticket-1", payload)
    tickets = client.get("/v1/crm/tickets", headers=headers).json()["items"]
    assert len(tickets) == 1 and tickets[0]["id"] == "ticket-1" and tickets[0]["status"] == "OPEN"
    response = client.patch("/v1/crm/tickets/ticket-1", params={"status": "RESOLVED"}, headers=headers)
    assert response.json()["status"] == "RESOLVED"
    remote = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    ticket_changes = [change for change in remote if change["entityId"] == "ticket-1"]
    assert ticket_changes[-1]["version"] == 2 and ticket_changes[-1]["payload"]["status"] == "RESOLVED"
    stale = push(client, headers, "ticket-stale-1", "support_ticket", "ticket-1",
                 {**payload, "subject": "Stale issue"}, operation="UPDATE", base_version=1)
    assert stale["status"] == "conflict"
    push(client, headers, "ticket-update-1", "support_ticket", "ticket-1",
         {**payload, "subject": "Updated issue"}, operation="UPDATE", base_version=2)
    ticket = client.get("/v1/crm/tickets", headers=headers).json()["items"][0]
    assert ticket["subject"] == "Updated issue" and ticket["status"] == "RESOLVED"
    changes = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    assert [change for change in changes if change["entityId"] == "ticket-1"][-1]["payload"]["status"] == "RESOLVED"
    push(client, headers, "ticket-delete-1", "support_ticket", "ticket-1", {}, operation="DELETE", base_version=3)
    assert client.get("/v1/crm/tickets", headers=headers).json()["items"] == []


def test_offline_ticket_cannot_reference_another_accounts_customer(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    owner = account(client, "ticket_customer_owner")
    other = account(client, "ticket_other_account")
    push(client, owner, "owner-customer-1", "customer", "foreign-customer", {"name": "Owner"})
    result = push(client, other, "foreign-ticket-1", "support_ticket", "foreign-ticket", {
        "customerId": "foreign-customer", "subject": "Subject", "description": "Details"})
    assert result["projectionStatus"] == "skipped_missing_customer"
    assert client.get("/v1/crm/tickets", headers=other).json()["items"] == []


def test_ticket_created_by_api_and_status_are_visible_to_account_devices(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "api_ticket_sync")
    other = account(client, "api_ticket_other")
    customer = client.post("/v1/crm/customers", headers=headers, json={"name": "Buyer"}).json()
    response = client.post("/v1/crm/tickets", headers=headers, json={
        "customerId": customer["id"], "subject": "Help", "description": "Details"})
    assert response.status_code == 200, response.text
    ticket_id = response.json()["id"]
    first = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()
    change = next(x for x in first["changes"] if x["entityId"] == ticket_id)
    assert change["version"] == 1 and change["payload"]["status"] == "OPEN"
    assert client.post("/v1/sync/pull", headers=other, json={"cursor": 0}).json()["changes"] == []
    assert client.patch(f"/v1/crm/tickets/{ticket_id}", headers=headers, params={"status": "RESOLVED"}).status_code == 200
    changes = client.post("/v1/sync/pull", headers=headers, json={"cursor": first["cursor"]}).json()["changes"]
    assert len(changes) == 1 and changes[0]["version"] == 2 and changes[0]["payload"]["status"] == "RESOLVED"


def test_opportunity_created_by_api_is_visible_only_to_owner_devices(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    owner = account(client, "api_opportunity_owner")
    other = account(client, "api_opportunity_other")
    customer = client.post("/v1/crm/customers", headers=owner, json={"name": "Buyer"}).json()
    response = client.post("/v1/crm/opportunities", headers=owner, json={
        "customerId": customer["id"], "title": "Supply", "expectedValue": 42})
    assert response.status_code == 200, response.text
    changes = client.post("/v1/sync/pull", headers=owner, json={"cursor": 0}).json()["changes"]
    change = next(x for x in changes if x["entityId"] == response.json()["id"])
    assert change["entityType"] == "opportunity" and change["version"] == 1
    assert change["payload"]["title"] == "Supply"
    assert client.post("/v1/sync/pull", headers=other, json={"cursor": 0}).json()["changes"] == []


def test_offline_opportunity_is_projected_updated_and_deleted(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_opportunity")
    push(client, headers, "opportunity-customer", "customer", "buyer-1", {"name": "Buyer"})
    payload = {"customerId": "buyer-1", "title": "Supply crop", "stage": "LEAD", "expectedValue": 50}
    result = push(client, headers, "opportunity-create", "opportunity", "opp-1", payload)
    assert result["projectionStatus"] == "applied"
    assert client.get("/v1/crm/opportunities", headers=headers).json()["items"][0]["title"] == "Supply crop"
    push(client, headers, "opportunity-update", "opportunity", "opp-1",
         {**payload, "stage": "QUALIFIED"}, operation="UPDATE", base_version=1)
    assert client.get("/v1/crm/opportunities", headers=headers).json()["items"][0]["stage"] == "QUALIFIED"
    push(client, headers, "opportunity-delete", "opportunity", "opp-1", {}, operation="DELETE", base_version=2)
    assert client.get("/v1/crm/opportunities", headers=headers).json()["items"] == []


def test_offline_order_is_only_a_draft_and_cannot_overwrite_transition(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_order")
    push(client, headers, "order-customer", "customer", "buyer", {"name": "Buyer"})
    push(client, headers, "order-product", "product", "product", {"name": "Crop", "sku": "CROP", "unit": "kg"})
    body = {"partyId": "buyer", "status": "DRAFT", "lines": [{"productId": "product", "quantity": 2, "unitPrice": 7}]}
    created = push(client, headers, "order-create", "sales_order", "order-one", body)
    assert created["projectionStatus"] == "applied"
    order = client.get("/v1/erp/orders", headers=headers).json()["items"][0]
    assert order["status"] == "DRAFT" and order["total"] == 14
    assert client.get("/v1/erp/inventory/balances", headers=headers).json()["items"] == []
    assert client.post("/v1/erp/orders/order-one/transition", headers=headers, json={"action": "CANCEL", "idempotencyKey": "cancel-order-01"}).status_code == 200
    changes = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    order_changes = [change for change in changes if change["entityId"] == "order-one"]
    assert order_changes[-1]["version"] == 2 and order_changes[-1]["payload"]["status"] == "CANCELLED"
    assert client.post("/v1/erp/orders/order-one/transition", headers=headers, json={"action": "CANCEL", "idempotencyKey": "cancel-order-01"}).status_code == 200
    replay_changes = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    assert len([change for change in replay_changes if change["entityId"] == "order-one"]) == 2
    update = push(client, headers, "order-update", "sales_order", "order-one", body, operation="UPDATE", base_version=2)
    assert update["status"] == "conflict"
    assert client.get("/v1/erp/orders", headers=headers).json()["items"][0]["status"] == "CANCELLED"


def test_purchase_order_waits_for_product_and_retries_without_duplicate(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_purchase")
    push(client, headers, "purchase-supplier", "supplier", "supplier", {"name": "Supplier"})
    body = {"partyId": "supplier", "lines": [{"productId": "seed", "quantity": 4, "unitPrice": 3}]}
    first = push(client, headers, "purchase-create", "purchase_order", "purchase-one", body)
    assert first["projectionStatus"] == "skipped_missing_product"
    assert client.get("/v1/erp/orders", headers=headers).json()["items"] == []
    push(client, headers, "purchase-product", "product", "seed", {"name": "Seed", "sku": "SEED", "unit": "kg"})
    replay = push(client, headers, "purchase-create", "purchase_order", "purchase-one", body)
    assert replay["projectionStatus"] == "applied"
    orders = client.get("/v1/erp/orders", headers=headers).json()["items"]
    assert len(orders) == 1 and orders[0]["type"] == "PURCHASE" and orders[0]["total"] == 12


def test_retry_projects_after_customer_arrives_without_creating_a_second_change(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_retry")
    payload = {"customerId": "late-customer", "subject": "Question", "description": "Need help"}
    first = push(client, headers, "retry-ticket", "support_ticket", "ticket-retry", payload)
    assert first["projectionStatus"] == "skipped_missing_customer"
    push(client, headers, "retry-customer", "customer", "late-customer", {"name": "Buyer"})
    replay = push(client, headers, "retry-ticket", "support_ticket", "ticket-retry", payload)
    assert replay["projectionStatus"] == "applied" and replay["serverVersion"] == 1
    assert len(client.get("/v1/crm/tickets", headers=headers).json()["items"]) == 1
    changes = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    assert len([x for x in changes if x["entityId"] == "ticket-retry"]) == 1


def test_retry_of_old_failed_projection_does_not_resurrect_deleted_record(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_retry_deleted")
    payload = {"customerId": "buyer", "subject": "Question", "description": "Need help"}
    first = push(client, headers, "old-ticket", "support_ticket", "old-ticket", payload)
    assert first["projectionStatus"] == "skipped_missing_customer"
    push(client, headers, "delete-old-ticket", "support_ticket", "old-ticket", {}, operation="DELETE", base_version=1)
    push(client, headers, "new-buyer", "customer", "buyer", {"name": "Buyer"})
    push(client, headers, "old-ticket", "support_ticket", "old-ticket", payload)
    assert client.get("/v1/crm/tickets", headers=headers).json()["items"] == []


def test_a_duplicate_sku_never_breaks_the_sync_push(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    headers = account(client, "bridge_duplicates")

    push(client, headers, "op-dup-1", "product", "prod-dup-1", {"sku": "SAME", "name": "اول", "unit": "kg"})
    second = push(client, headers, "op-dup-2", "product", "prod-dup-2", {"sku": "SAME", "name": "دوم", "unit": "kg"})
    assert second["status"] == "applied"

    products = client.get("/v1/erp/products", headers=headers).json()["items"]
    assert [item["sku"] for item in products] == ["SAME"]
    # Both records remain durable in the generic store even though one could not be mirrored.
    records = client.post("/v1/sync/pull", headers=headers, json={"cursor": 0}).json()["changes"]
    assert {change["entityId"] for change in records} == {"prod-dup-1", "prod-dup-2"}
