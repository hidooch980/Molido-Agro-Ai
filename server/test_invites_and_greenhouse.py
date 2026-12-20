from __future__ import annotations
import importlib
import os
import sys
from pathlib import Path
from fastapi.testclient import TestClient


def _load_app(tmp_path: Path):
    os.environ["MOLIDO_DB_PATH"] = str(tmp_path / "invites-test.sqlite3")
    os.environ["MOLIDO_JWT_SECRET"] = "test-secret-with-more-than-thirty-two-characters"
    os.environ["MOLIDO_DATA_KEY"] = "eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHg"
    os.environ["MOLIDO_ALLOW_REGISTRATION"] = "1"
    server_dir = str(Path(__file__).resolve().parent)
    if server_dir not in sys.path:
        sys.path.insert(0, server_dir)
    for mod in ("app", "invites_api"):
        if mod in sys.modules:
            del sys.modules[mod]
    import app as server_app
    importlib.reload(server_app)
    return server_app


def test_invites_lifecycle_and_greenhouse_cultivation_sync(tmp_path: Path):
    server_app = _load_app(tmp_path)
    client = TestClient(server_app.app)

    # 1. Register owner
    reg = client.post("/v1/auth/register", json={"username": "farm_owner", "password": "OwnerPassword1234!"})
    assert reg.status_code == 200, reg.text
    owner_token = reg.json()["accessToken"]
    owner_id = reg.json()["userId"]
    owner_headers = {"Authorization": f"Bearer {owner_token}"}

    # 2. Push greenhouse with cultivationMethod & primaryCrop and pull it back
    push = client.post(
        "/v1/sync/push",
        headers=owner_headers,
        json={
            "operations": [
                {
                    "idempotencyKey": "gh-create-1",
                    "entityType": "greenhouse",
                    "entityId": "gh-hidooch-1",
                    "operation": "CREATE",
                    "baseVersion": 0,
                    "payload": {
                        "id": "gh-hidooch-1",
                        "name": "گلخانه هیدوچ ۱",
                        "areaSquareMeters": 2400.0,
                        "location": "هیدوچ",
                        "cultivationMethod": "هیدروپونیک",
                        "primaryCrop": "گوجه‌فرنگی",
                    },
                }
            ]
        },
    )
    assert push.status_code == 200, push.text
    pull = client.post("/v1/sync/pull", headers=owner_headers, json={"cursor": 0, "limit": 50})
    assert pull.status_code == 200, pull.text
    changes = pull.json()["changes"]
    assert len(changes) == 1
    assert changes[0]["payload"]["cultivationMethod"] == "هیدروپونیک"
    assert changes[0]["payload"]["primaryCrop"] == "گوجه‌فرنگی"

    # 3. Create two invites
    inv1 = client.post(
        "/v1/invites",
        headers=owner_headers,
        json={
            "inviteeName": "احمد کارگر",
            "inviteePhone": "09151234567",
            "role": "کارگر",
            "greenhouseName": "گلخانه هیدوچ ۱",
        },
    )
    assert inv1.status_code == 201, inv1.text
    code1 = inv1.json()["inviteCode"]
    assert code1.startswith("AGRO-")
    assert inv1.json()["status"] == "pending"

    inv2 = client.post(
        "/invites",
        headers=owner_headers,
        json={"inviteeName": "سارا حسابدار", "role": "حسابدار"},
    )
    assert inv2.status_code == 201, inv2.text
    code2 = inv2.json()["inviteCode"]

    # 4. List invites
    listed = client.get("/v1/invites", headers=owner_headers)
    assert listed.status_code == 200
    assert len(listed.json()["invites"]) == 2

    # 5. Revoke second invite
    revoked = client.post(f"/v1/invites/{code2}/revoke", headers=owner_headers)
    assert revoked.status_code == 200
    assert revoked.json()["status"] == "revoked"

    # Accepting revoked invite fails
    acc_revoked = client.post(
        "/v1/invites/accept",
        json={"inviteCode": code2, "username": "sara_acc", "password": "MemberPassword1234!"},
    )
    assert acc_revoked.status_code == 409

    # 6. Accept first invite as sub-member
    acc = client.post(
        "/v1/invites/accept",
        json={
            "inviteCode": code1,
            "username": "ahmad_worker",
            "password": "MemberPassword1234!",
            "fullName": "احمد کارگر",
        },
    )
    assert acc.status_code == 201, acc.text
    acc_data = acc.json()
    assert acc_data["role"] == "OPERATOR"
    assert acc_data["teamRole"] == "کارگر"
    assert acc_data["workspaceOwnerId"] == owner_id
    member_headers = {"Authorization": f"Bearer {acc_data['accessToken']}"}

    # 7. Sub-member /v1/auth/me returns teamRole & workspaceOwnerId
    me = client.get("/v1/auth/me", headers=member_headers)
    assert me.status_code == 200
    assert me.json()["teamRole"] == "کارگر"
    assert me.json()["workspaceOwnerId"] == owner_id

    # 8. Reusing accepted invite is rejected
    reuse = client.post(
        "/v1/invites/accept",
        json={"inviteCode": code1, "username": "other_user", "password": "MemberPassword1234!"},
    )
    assert reuse.status_code == 409
