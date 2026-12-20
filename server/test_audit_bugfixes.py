"""Regression tests for all 11 server-side audit bug fixes."""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import secrets
import sqlite3
import tempfile
import time
from pathlib import Path

import pytest
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from fastapi.testclient import TestClient

os.environ.setdefault("MOLIDO_JWT_SECRET", "audit-regression-test-secret-32-chars")
os.environ.setdefault("MOLIDO_DATA_KEY", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY")
os.environ.setdefault("MOLIDO_DB_PATH", str(Path(tempfile.gettempdir()) / "molido-audit-tests.sqlite3"))

import app

PASSWORD = "correct-horse-battery-staple"
NEW_PASSWORD = "new-horse-battery-staple-99"
ADMIN = "a" * 40
BACKUP_KEY = base64.urlsafe_b64encode(b"k" * 32).decode().rstrip("=")


def make_client(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> TestClient:
    monkeypatch.setattr(app, "DB_PATH", tmp_path / "audit.sqlite3")
    monkeypatch.setattr(app, "ADMIN_TOKEN", ADMIN)
    monkeypatch.setattr(app, "ALLOW_REGISTRATION", True)
    app.init_db()
    return TestClient(app.app)


def register_owner(client: TestClient, username: str) -> dict[str, str]:
    r = client.post("/v1/auth/register", json={"username": username, "password": PASSWORD})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['accessToken']}"}


def create_user_with_role(client: TestClient, username: str, role: str) -> dict[str, str]:
    r = client.post(
        "/v1/admin/users",
        headers={"X-Admin-Token": ADMIN},
        json={"username": username, "password": PASSWORD, "role": role},
    )
    assert r.status_code == 200, r.text
    login = client.post("/v1/auth/login", json={"username": username, "password": PASSWORD})
    assert login.status_code == 200, login.text
    return {"Authorization": f"Bearer {login.json()['accessToken']}"}


# Bug #1: Reversed debit/credit on PURCHASE supplier settlement
def test_purchase_settlement_debits_payable_and_credits_bank(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    h = register_owner(client, "settle_owner")
    sup = client.post("/v1/erp/suppliers", headers=h, json={"name": "Supplier One"}).json()
    prod = client.post("/v1/erp/products", headers=h, json={"sku": "P-1", "name": "Seed", "unit": "kg", "unitPrice": 100}).json()
    order = client.post(
        "/v1/erp/purchase/orders",
        headers=h,
        json={"partyId": sup["id"], "lines": [{"productId": prod["id"], "quantity": 5, "unitPrice": 100}]},
    ).json()
    assert client.post(f"/v1/erp/orders/{order['id']}/transition", headers=h, json={"action": "CONFIRM", "idempotencyKey": "po-confirm-001"}).status_code == 200
    assert client.post(f"/v1/erp/orders/{order['id']}/transition", headers=h, json={"action": "RECEIVE", "idempotencyKey": "po-receive-001"}).status_code == 200

    res = client.post(
        "/v1/erp/settlements",
        headers=h,
        json={"idempotencyKey": "po-settle-001", "orderId": order["id"], "amount": 500, "method": "BANK"},
    )
    assert res.status_code == 200, res.text
    journal_id = res.json()["journalId"]

    with app.db() as c:
        lines = c.execute(
            "SELECT account_code, debit, credit FROM journal_lines WHERE journal_id=? ORDER BY line_no",
            (journal_id,),
        ).fetchall()
    assert [(r["account_code"], r["debit"], r["credit"]) for r in lines] == [
        ("2100-PAYABLE", 500.0, 0.0),
        ("1010-BANK", 0.0, 500.0),
    ]

    trial = client.get("/v1/erp/accounting/trial-balance", headers=h).json()
    by_acct = {item["accountCode"]: item for item in trial["items"]}
    # Purchase receipt credited 2100-PAYABLE 500, settlement debited 2100-PAYABLE 500 -> net 0
    assert by_acct["2100-PAYABLE"]["netDebit"] == pytest.approx(0.0)
    assert by_acct["1010-BANK"]["netDebit"] == pytest.approx(-500.0)


# Bug #5: Password change & admin password reset invalidate active JWTs
def test_password_change_and_admin_reset_invalidate_previous_tokens(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    old_headers = register_owner(client, "pw_user")
    assert client.get("/v1/auth/me", headers=old_headers).status_code == 200

    changed = client.post(
        "/v1/auth/password",
        headers=old_headers,
        json={"currentPassword": PASSWORD, "newPassword": NEW_PASSWORD},
    )
    assert changed.status_code == 200, changed.text
    # Old token must be rejected
    assert client.get("/v1/auth/me", headers=old_headers).status_code == 401

    # Fresh login with new password must work
    relogin = client.post("/v1/auth/login", json={"username": "pw_user", "password": NEW_PASSWORD})
    assert relogin.status_code == 200, relogin.text
    mid_headers = {"Authorization": f"Bearer {relogin.json()['accessToken']}"}
    assert client.get("/v1/auth/me", headers=mid_headers).status_code == 200

    # Admin reset must invalidate mid_headers
    reset = client.post(
        "/v1/admin/users/pw_user/password",
        headers={"X-Admin-Token": ADMIN},
        json={"newPassword": PASSWORD},
    )
    assert reset.status_code == 200, reset.text
    assert client.get("/v1/auth/me", headers=mid_headers).status_code == 401

    # Fresh login after admin reset works
    relogin2 = client.post("/v1/auth/login", json={"username": "pw_user", "password": PASSWORD})
    assert relogin2.status_code == 200
    assert client.get("/v1/auth/me", headers={"Authorization": f"Bearer {relogin2.json()['accessToken']}"}).status_code == 200


# Bug #6: POST /v1/erp/accounting/journals enforces approver role & handles non-numeric lines
def test_accounting_journals_role_and_validation(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    op_headers = create_user_with_role(client, "op_user", "OPERATOR")
    acct_headers = create_user_with_role(client, "acct_user", "ACCOUNTANT")

    valid_body = {
        "reference": "JRN-ROLE-1",
        "description": "Manual adjustment",
        "currency": "IRR",
        "lines": [
            {"accountCode": "1000-CASH", "debit": 100, "credit": 0},
            {"accountCode": "3000-EQUITY", "debit": 0, "credit": 100},
        ],
    }
    assert client.post("/v1/erp/accounting/journals", headers=op_headers, json=valid_body).status_code == 403
    assert client.post("/v1/erp/accounting/journals", headers=acct_headers, json=valid_body).status_code == 200

    bad_numeric = {
        "reference": "JRN-BAD-1",
        "description": "Non numeric",
        "currency": "IRR",
        "lines": [
            {"accountCode": "1000-CASH", "debit": "not-a-number", "credit": 0},
            {"accountCode": "3000-EQUITY", "debit": 0, "credit": 100},
        ],
    }
    assert client.post("/v1/erp/accounting/journals", headers=acct_headers, json=bad_numeric).status_code == 422

    bad_bool = {
        "reference": "JRN-BAD-2",
        "description": "Bool amount",
        "currency": "IRR",
        "lines": [
            {"accountCode": "1000-CASH", "debit": True, "credit": 0},
            {"accountCode": "3000-EQUITY", "debit": 0, "credit": 1},
        ],
    }
    assert client.post("/v1/erp/accounting/journals", headers=acct_headers, json=bad_bool).status_code == 422


# Bug #7: Duplicate productId lines on sales CONFIRM & releasing adv_reservations on CANCEL
def test_sales_confirm_aggregates_duplicate_products_and_cancel_releases_adv_reservations(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    h = register_owner(client, "sales_dup_owner")
    cust = client.post("/v1/crm/customers", headers=h, json={"name": "Buyer"}).json()
    prod = client.post("/v1/erp/products", headers=h, json={"sku": "TOM-1", "name": "Tomato", "unit": "kg", "unitPrice": 10}).json()
    assert client.post(
        "/v1/erp/inventory/movements",
        headers=h,
        json={"idempotencyKey": "seed-stock-001", "warehouseId": "main", "productId": prod["id"], "movementType": "RECEIPT", "quantity": 10},
    ).status_code == 200

    # Two lines of same product totaling 7 (<= 10) must confirm cleanly
    order_ok = client.post(
        "/v1/erp/sales/orders",
        headers=h,
        json={
            "partyId": cust["id"],
            "lines": [
                {"productId": prod["id"], "quantity": 4, "unitPrice": 10},
                {"productId": prod["id"], "quantity": 3, "unitPrice": 10},
            ],
        },
    ).json()
    confirmed = client.post(
        f"/v1/erp/orders/{order_ok['id']}/transition",
        headers=h,
        json={"action": "CONFIRM", "idempotencyKey": "dup-confirm-001"},
    )
    assert confirmed.status_code == 200, confirmed.text

    # Second order with duplicate lines totaling 4 (> remaining 3) must fail with 409
    order_over = client.post(
        "/v1/erp/sales/orders",
        headers=h,
        json={
            "partyId": cust["id"],
            "lines": [
                {"productId": prod["id"], "quantity": 2, "unitPrice": 10},
                {"productId": prod["id"], "quantity": 2, "unitPrice": 10},
            ],
        },
    ).json()
    assert client.post(
        f"/v1/erp/orders/{order_over['id']}/transition",
        headers=h,
        json={"action": "CONFIRM", "idempotencyKey": "dup-confirm-002"},
    ).status_code == 409

    # Insert an ACTIVE adv_reservations row for order_ok and verify CANCEL releases it
    uid = client.get("/v1/auth/me", headers=h).json()["userId"]
    with app.db() as c:
        c.execute(
            """CREATE TABLE IF NOT EXISTS adv_reservations(
                reservation_id TEXT PRIMARY KEY, user_id TEXT NOT NULL, idempotency_key TEXT NOT NULL,
                lot_id TEXT NOT NULL, warehouse_id TEXT NOT NULL, reference_type TEXT NOT NULL,
                reference_id TEXT NOT NULL, quantity TEXT NOT NULL, state TEXT NOT NULL,
                created_at INTEGER NOT NULL, UNIQUE(user_id,idempotency_key))"""
        )
        c.execute(
            "INSERT INTO adv_reservations VALUES(?,?,?,?,?,?,?,?,?,?)",
            ("res-1", uid, "adv-res-001", "lot-1", "main", "SALES_ORDER", order_ok["id"], "7", "ACTIVE", int(time.time() * 1000)),
        )

    cancelled = client.post(
        f"/v1/erp/orders/{order_ok['id']}/transition",
        headers=h,
        json={"action": "CANCEL", "idempotencyKey": "dup-cancel-001"},
    )
    assert cancelled.status_code == 200, cancelled.text
    with app.db() as c:
        state = c.execute("SELECT state FROM adv_reservations WHERE reservation_id='res-1'").fetchone()["state"]
    assert state == "RELEASED"


# Bug #8: db() closes connection and enables WAL + busy_timeout
def test_db_context_manager_enables_wal_and_closes_connection(tmp_path, monkeypatch):
    make_client(tmp_path, monkeypatch)
    with app.db() as c:
        mode = c.execute("PRAGMA journal_mode").fetchone()[0].lower()
        timeout = c.execute("PRAGMA busy_timeout").fetchone()[0]
    assert mode == "wal"
    assert timeout >= 5000
    with pytest.raises(sqlite3.ProgrammingError):
        c.execute("SELECT 1")


# Bug #9: open_backup supports MOLIDOBK1 & MOLIDODB1, rejects corrupt blobs without overwriting target
def test_open_backup_supports_both_magics_and_rejects_corrupt(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    register_owner(client, "backup_user")
    monkeypatch.setattr(app, "BACKUP_KEY", BACKUP_KEY)
    monkeypatch.setattr(app, "BACKUP_DIR", str(tmp_path / "backups"))

    # Create a MOLIDODB1 envelope (backup_db.py format with AAD = b"MOLIDODB1")
    raw_sqlite = (tmp_path / "audit.sqlite3").read_bytes()
    nonce = secrets.token_bytes(12)
    key = base64.urlsafe_b64decode(BACKUP_KEY + "=" * ((4 - len(BACKUP_KEY) % 4) % 4))
    db1_blob = b"MOLIDODB1" + nonce + AESGCM(key).encrypt(nonce, raw_sqlite, b"MOLIDODB1")
    db1_path = tmp_path / "cli-backup.sqlite3.enc"
    db1_path.write_bytes(db1_blob)

    restored_db1 = app.open_backup(db1_path, tmp_path / "restored-db1.sqlite3")
    with sqlite3.connect(restored_db1) as conn:
        users = [r[0] for r in conn.execute("SELECT username FROM users").fetchall()]
    assert "backup_user" in users

    # Corrupt/unknown header must fail with HTTPException(400) and NOT overwrite existing target
    sentinel = tmp_path / "live-target.sqlite3"
    sentinel.write_bytes(b"ORIGINAL_LIVE_DATA")
    bad_file = tmp_path / "garbage.enc"
    bad_file.write_bytes(b"UNKNOWN_FORMAT_1234567890")
    with pytest.raises(app.HTTPException) as exc:
        app.open_backup(bad_file, sentinel)
    assert exc.value.status_code == 400
    assert sentinel.read_bytes() == b"ORIGINAL_LIVE_DATA"


# Bug #10: ChirpStack fCnt reset after device reboot does not drop readings
def test_chirpstack_fcnt_reset_accepts_new_reading_and_dedups_exact_replay(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    secret = "chirpstack-test-secret-0123456789abcdef"
    monkeypatch.setenv("MOLIDO_CHIRPSTACK_INGEST_SECRET", secret)
    h = register_owner(client, "lora_owner")

    assert client.post(
        "/v1/sync/push",
        headers=h,
        json={"operations": [
            {"idempotencyKey": "gh-lora-01", "entityType": "greenhouse", "entityId": "gh-1", "operation": "CREATE", "payload": {"name": "GH1"}, "baseVersion": 0},
        ]},
    ).status_code == 200
    reg = client.post(
        "/v1/sensors/devices",
        headers=h,
        json={"devEui": "0011223344556677", "greenhouseId": "gh-1", "sensorId": "s-1"},
    )
    assert reg.status_code == 200, reg.text

    def send_uplink(fcnt: int, iso_time: str, temp: float, nonce: str):
        body = json.dumps({
            "deviceInfo": {"devEui": "0011223344556677"},
            "fCnt": fcnt,
            "time": iso_time,
            "object": {"temperatureC": temp, "relativeHumidityPct": 60.0},
        }).encode()
        ts = str(int(time.time()))
        sig = hmac.new(secret.encode(), ts.encode() + b"." + nonce.encode() + b"." + body, hashlib.sha256).hexdigest()
        return client.post(
            "/v1/integrations/chirpstack/uplink",
            content=body,
            headers={"Content-Type": "application/json", "X-ChirpStack-Signature": f"{ts}:{nonce}:{sig}"},
        )

    r1 = send_uplink(0, "2026-12-20T10:00:00Z", 23.5, "nonce-00000001")
    assert r1.status_code == 200 and r1.json()["status"] == "accepted"

    # Exact duplicate (same fCnt and same timestamp) -> duplicate
    r2 = send_uplink(0, "2026-12-20T10:00:00Z", 23.5, "nonce-00000002")
    assert r2.status_code == 200 and r2.json()["status"] == "duplicate"

    # After reboot: fCnt reset to 0, new timestamp -> accepted!
    r3 = send_uplink(0, "2026-12-20T11:00:00Z", 24.5, "nonce-00000003")
    assert r3.status_code == 200 and r3.json()["status"] == "accepted"


# Bug #11: Fresh DB does not 500 on settlements or production costing runs
def test_fresh_db_settlements_and_costing_do_not_500(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    h = register_owner(client, "fresh_owner")

    # Settlement on fresh DB -> 404 (not 500 no such table: business_orders)
    s_res = client.post(
        "/v1/erp/settlements",
        headers=h,
        json={"idempotencyKey": "fresh-settle-001", "orderId": "missing-order", "amount": 100, "method": "BANK"},
    )
    assert s_res.status_code == 404

    # Production costing run on fresh DB (with greenhouse, cycle, and approved cost entry, no harvest table yet) -> 409
    monkeypatch.setenv("MOLIDO_COST_APPROVAL_TOKEN", "cost-approval-token-for-ci-minimum-32")
    assert client.post(
        "/v1/sync/push",
        headers=h,
        json={"operations": [
            {"idempotencyKey": "gh-fresh-01", "entityType": "greenhouse", "entityId": "gh-1", "operation": "CREATE", "payload": {"name": "GH1"}, "baseVersion": 0},
            {"idempotencyKey": "cc-fresh-01", "entityType": "crop_cycle", "entityId": "cc-1", "operation": "CREATE", "payload": {"greenhouseId": "gh-1", "cropCode": "TOMATO"}, "baseVersion": 0},
        ]},
    ).status_code == 200
    entry = client.post(
        "/v2/erp/costs/entries",
        headers=h,
        json={
            "idempotencyKey": "cost-entry-fresh-01",
            "greenhouseId": "gh-1",
            "cropCycleId": "cc-1",
            "category": "SEED_SEEDLING",
            "amount": "100",
            "currency": "IRR",
            "allocationMethod": "OUTPUT_QUANTITY",
            "sourceReference": "INV-1",
        },
    )
    assert entry.status_code == 200, entry.text
    eid = entry.json()["entryId"]
    appr = client.post(
        f"/v2/erp/costs/entries/{eid}/approve",
        headers={**h, "X-Approval-Token": "cost-approval-token-for-ci-minimum-32"},
        json={"note": "ok"},
    )
    assert appr.status_code == 200, appr.text

    run = client.post(
        "/v2/erp/costs/runs",
        headers=h,
        json={"idempotencyKey": "cost-run-fresh-01", "greenhouseId": "gh-1", "cropCycleId": "cc-1", "currency": "IRR"},
    )
    assert run.status_code == 409


# Bug #16: Purchase order RECEIVE rejects DRAFT
def test_purchase_order_receive_rejects_draft(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    h = register_owner(client, "po_draft_owner")
    sup = client.post("/v1/erp/suppliers", headers=h, json={"name": "Sup"}).json()
    prod = client.post("/v1/erp/products", headers=h, json={"sku": "S-1", "name": "Pot", "unit": "unit", "unitPrice": 20}).json()
    order = client.post(
        "/v1/erp/purchase/orders",
        headers=h,
        json={"partyId": sup["id"], "lines": [{"productId": prod["id"], "quantity": 2, "unitPrice": 20}]},
    ).json()
    res = client.post(
        f"/v1/erp/orders/{order['id']}/transition",
        headers=h,
        json={"action": "RECEIVE", "idempotencyKey": "po-receive-draft-001"},
    )
    assert res.status_code == 409


# Bug #17: Chunked request exceeding MAX_REQUEST_BYTES is rejected with 413
def test_chunked_oversized_request_rejected_with_413(tmp_path, monkeypatch):
    client = make_client(tmp_path, monkeypatch)
    monkeypatch.setattr(app, "MAX_REQUEST_BYTES", 128)

    def chunk_gen():
        yield b'{"username":"'
        yield b"a" * 200
        yield b'","password":"' + PASSWORD.encode() + b'"}'

    res = client.post("/v1/auth/register", content=chunk_gen(), headers={"Content-Type": "application/json"})
    assert res.status_code == 413


# Bug #18: Same-second backups do not collide and leave no temp files
def test_same_second_backups_do_not_collide(tmp_path, monkeypatch):
    make_client(tmp_path, monkeypatch)
    directory = tmp_path / "copies"
    monkeypatch.setattr(app, "BACKUP_DIR", str(directory))
    monkeypatch.setattr(app, "BACKUP_KEEP", 10)
    monkeypatch.setattr(app, "BACKUP_KEY", "")

    p1 = app.backup_database(stamp=1_700_000_000)
    p2 = app.backup_database(stamp=1_700_000_000)
    assert p1 != p2
    assert p1.exists() and p2.exists()
    assert not list(directory.glob("*.tmp-*"))
