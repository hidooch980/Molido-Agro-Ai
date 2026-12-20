from __future__ import annotations
import re
import secrets
import sqlite3
import time
from typing import Callable
from fastapi import FastAPI, Header, HTTPException, Request
from pydantic import BaseModel, Field

ALLOWED_TEAM_ROLES: dict[str, str] = {
    "کارگر": "OPERATOR",
    "کارشناس": "OPERATOR",
    "مدیر سالن": "OPERATOR",
    "حسابدار": "ACCOUNTANT",
}

INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
INVITE_CODE_RE = re.compile(r"^AGRO-[A-Z0-9]{6}$")
INVITE_TTL_SECONDS = 7 * 24 * 60 * 60


class CreateInviteBody(BaseModel):
    inviteeName: str = Field(min_length=2, max_length=100)
    inviteePhone: str = Field(default="", max_length=32)
    role: str = Field(default="کارگر", max_length=32)
    greenhouseName: str = Field(default="", max_length=120)


class AcceptInviteBody(BaseModel):
    inviteCode: str = Field(min_length=6, max_length=32)
    username: str = Field(min_length=3, max_length=64, pattern=r"^[A-Za-z0-9_.-]+$")
    password: str = Field(min_length=12, max_length=256)
    fullName: str = Field(default="", max_length=100)


def generate_invite_code() -> str:
    return "AGRO-" + "".join(secrets.choice(INVITE_ALPHABET) for _ in range(6))


def _serialize_invite(row: sqlite3.Row) -> dict:
    now = int(time.time())
    status = row["status"]
    expires_at = int(row["expires_at"])
    if status == "pending" and expires_at < now:
        status = "expired"
    return {
        "id": row["id"],
        "inviteCode": row["invite_code"],
        "inviteeName": row["invitee_name"],
        "inviteePhone": row["invitee_phone"],
        "role": row["role"],
        "serverRole": row["server_role"],
        "greenhouseName": row["greenhouse_name"],
        "status": status,
        "createdAt": row["created_at"],
        "expiresAt": expires_at,
        "acceptedBy": row["accepted_by"],
        "acceptedUsername": row["accepted_username"],
        "acceptedAt": row["accepted_at"],
    }


def init_invites_table(db_fn: Callable) -> None:
    with db_fn() as c:
        c.execute(
            """CREATE TABLE IF NOT EXISTS team_invites (
                id TEXT PRIMARY KEY,
                owner_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                invite_code TEXT NOT NULL UNIQUE,
                invitee_name TEXT NOT NULL,
                invitee_phone TEXT NOT NULL DEFAULT '',
                role TEXT NOT NULL,
                server_role TEXT NOT NULL DEFAULT 'OPERATOR',
                greenhouse_name TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'pending',
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                accepted_by TEXT,
                accepted_username TEXT,
                accepted_at INTEGER
            )"""
        )
        c.execute(
            "CREATE INDEX IF NOT EXISTS idx_team_invites_owner_created ON team_invites(owner_user_id, created_at DESC)"
        )


def register_invite_routes(
    app: FastAPI,
    db_fn: Callable,
    current_user_fn: Callable,
    password_hash_fn: Callable,
    token_for_fn: Callable,
    token_ttl: int,
    ensure_auth_configured_fn: Callable,
) -> None:
    init_invites_table(db_fn)

    def _create_invite(body: CreateInviteBody, authorization: str | None) -> dict:
        uid = current_user_fn(authorization)
        role = body.role.strip()
        if role not in ALLOWED_TEAM_ROLES:
            raise HTTPException(400, "نقش انتخاب‌شده معتبر نیست.")
        server_role = ALLOWED_TEAM_ROLES[role]
        now = int(time.time())
        expires_at = now + INVITE_TTL_SECONDS
        invite_id = secrets.token_hex(16)
        for _ in range(5):
            code = generate_invite_code()
            try:
                with db_fn() as c:
                    c.execute(
                        """INSERT INTO team_invites(
                            id, owner_user_id, invite_code, invitee_name, invitee_phone,
                            role, server_role, greenhouse_name, status, created_at, expires_at
                        ) VALUES(?,?,?,?,?,?,?,?,?,?,?)""",
                        (
                            invite_id,
                            uid,
                            code,
                            body.inviteeName.strip(),
                            body.inviteePhone.strip(),
                            role,
                            server_role,
                            body.greenhouseName.strip(),
                            "pending",
                            now,
                            expires_at,
                        ),
                    )
                    row = c.execute("SELECT * FROM team_invites WHERE id=?", (invite_id,)).fetchone()
                return _serialize_invite(row)
            except sqlite3.IntegrityError:
                continue
        raise HTTPException(500, "تولید کد دعوت یکتا ناموفق بود.")

    def _list_invites(authorization: str | None) -> dict:
        uid = current_user_fn(authorization)
        with db_fn() as c:
            rows = c.execute(
                "SELECT * FROM team_invites WHERE owner_user_id=? ORDER BY created_at DESC LIMIT 100",
                (uid,),
            ).fetchall()
        return {"invites": [_serialize_invite(r) for r in rows]}

    def _revoke_invite(code: str, authorization: str | None) -> dict:
        uid = current_user_fn(authorization)
        normalized = code.strip().upper()
        with db_fn() as c:
            row = c.execute(
                "SELECT * FROM team_invites WHERE owner_user_id=? AND invite_code=?",
                (uid, normalized),
            ).fetchone()
            if row is None:
                raise HTTPException(404, "دعوت‌نامه یافت نشد.")
            if row["status"] != "pending":
                raise HTTPException(409, "فقط دعوت‌نامه‌های در انتظار قابل لغو هستند.")
            c.execute("UPDATE team_invites SET status='revoked' WHERE id=?", (row["id"],))
            updated = c.execute("SELECT * FROM team_invites WHERE id=?", (row["id"],)).fetchone()
        return _serialize_invite(updated)

    def _accept_invite(body: AcceptInviteBody) -> dict:
        ensure_auth_configured_fn()
        code = body.inviteCode.strip().upper()
        if not INVITE_CODE_RE.match(code):
            raise HTTPException(400, "فرمت کد دعوت نادرست است.")
        now = int(time.time())
        salt = secrets.token_bytes(16)
        new_uid = secrets.token_hex(16)
        with db_fn() as c:
            invite = c.execute("SELECT * FROM team_invites WHERE invite_code=?", (code,)).fetchone()
            if invite is None:
                raise HTTPException(404, "کد دعوت یافت نشد.")
            if invite["status"] != "pending":
                raise HTTPException(409, "این کد دعوت قبلاً استفاده یا لغو شده است.")
            if int(invite["expires_at"]) < now:
                c.execute("UPDATE team_invites SET status='expired' WHERE id=?", (invite["id"],))
                raise HTTPException(410, "مهلت استفاده از این کد دعوت به پایان رسیده است.")
            try:
                c.execute(
                    """INSERT INTO users(
                        id, username, salt, password_hash, created_at, role,
                        workspace_owner_id, team_role_label
                    ) VALUES(?,?,?,?,?,?,?,?)""",
                    (
                        new_uid,
                        body.username,
                        salt,
                        password_hash_fn(body.password, salt),
                        now,
                        invite["server_role"],
                        invite["owner_user_id"],
                        invite["role"],
                    ),
                )
            except sqlite3.IntegrityError:
                raise HTTPException(409, "این نام کاربری قبلاً ثبت شده است.")
            c.execute(
                """UPDATE team_invites
                   SET status='accepted', accepted_by=?, accepted_username=?, accepted_at=?
                   WHERE id=?""",
                (new_uid, body.username, now, invite["id"]),
            )
        return {
            "accessToken": token_for_fn(new_uid),
            "tokenType": "Bearer",
            "expiresIn": token_ttl,
            "userId": new_uid,
            "username": body.username,
            "role": invite["server_role"],
            "teamRole": invite["role"],
            "workspaceOwnerId": invite["owner_user_id"],
            "inviteCode": code,
        }

    @app.post("/v1/invites", status_code=201)
    @app.post("/invites", status_code=201)
    def create_invite(body: CreateInviteBody, authorization: str | None = Header(default=None)):
        return _create_invite(body, authorization)

    @app.get("/v1/invites")
    @app.get("/invites")
    def list_invites(authorization: str | None = Header(default=None)):
        return _list_invites(authorization)

    @app.post("/v1/invites/{code}/revoke")
    @app.post("/invites/{code}/revoke")
    def revoke_invite(code: str, authorization: str | None = Header(default=None)):
        return _revoke_invite(code, authorization)

    @app.post("/v1/invites/accept", status_code=201)
    @app.post("/invites/accept", status_code=201)
    def accept_invite(body: AcceptInviteBody, request: Request):
        return _accept_invite(body)
