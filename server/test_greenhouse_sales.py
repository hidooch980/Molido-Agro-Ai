import base64, os, secrets
os.environ.setdefault("MOLIDO_JWT_SECRET", secrets.token_hex(32))
os.environ.setdefault("MOLIDO_DATA_KEY", base64.b64encode(secrets.token_bytes(32)).decode())
from fastapi.testclient import TestClient
import app


def _client(tmp_path, monkeypatch):
    monkeypatch.setattr(app, "DB_PATH", tmp_path / "test.sqlite3")
    app.init_db()
    c = TestClient(app.app)
    token = c.post(
        "/v1/auth/register",
        json={"username": "grower_sales", "password": "strong-password-123"},
    ).json()["accessToken"]
    return c, {"Authorization": f"Bearer {token}"}


def _push(c, h, key, entity_type, entity_id, payload):
    return c.post(
        "/v1/sync/push",
        json={"operations": [{
            "idempotencyKey": key, "entityType": entity_type, "entityId": entity_id,
            "operation": "CREATE", "payload": payload, "baseVersion": 0,
        }]},
        headers=h,
    ).json()["results"][0]


def test_sale_income_requires_one_greenhouse(tmp_path, monkeypatch):
    c, h = _client(tmp_path, monkeypatch)
    unassigned = _push(c, h, "sale-unassigned", "financial_entry", "s1",
                       {"id": "s1", "type": "INCOME", "category": "فروش محصول", "amount": 1000})
    assert unassigned["status"] == "conflict"
    gh1 = _push(c, h, "sale-gh1", "financial_entry", "s2",
                {"id": "s2", "greenhouseId": "gh1", "type": "INCOME", "category": "فروش محصول", "amount": 1000})
    assert gh1["status"] == "applied"
    gh2 = _push(c, h, "sale-gh2", "financial_entry", "s3",
                {"id": "s3", "greenhouseId": "gh2", "type": "INCOME", "category": "فروش محصول", "amount": 2000})
    assert gh2["status"] == "applied"
    order = _push(c, h, "order-unassigned", "sales_order", "o1", {"id": "o1", "total": 5000})
    assert order["status"] == "conflict"


def test_shared_pool_and_allocation_rules(tmp_path, monkeypatch):
    c, h = _client(tmp_path, monkeypatch)
    pool = _push(c, h, "pool-1", "financial_entry", "p1",
                 {"id": "p1", "type": "SHARED_POOL", "category": "خرید مشترک", "amount": 100001})
    assert pool["status"] == "applied"
    pool_with_gh = _push(c, h, "pool-2", "financial_entry", "p2",
                         {"id": "p2", "greenhouseId": "gh1", "type": "SHARED_POOL",
                          "category": "خرید مشترک", "amount": 1000})
    assert pool_with_gh["status"] == "conflict"
    alloc = _push(c, h, "alloc-p1-gh1", "financial_entry", "alloc-p1-gh1",
                  {"id": "alloc-p1-gh1", "greenhouseId": "gh1", "type": "EXPENSE",
                   "category": "سهم هزینه مشترک", "amount": 75001,
                   "allocationOf": "p1", "allocationBasis": "USAGE"})
    assert alloc["status"] == "applied"
    alloc_bad = _push(c, h, "alloc-bad", "financial_entry", "alloc-bad",
                      {"id": "alloc-bad", "type": "EXPENSE",
                       "category": "سهم هزینه مشترک", "amount": 100})
    assert alloc_bad["status"] == "conflict"
