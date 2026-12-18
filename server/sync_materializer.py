"""Bridge offline sync records into the CRM/ERP read models.

The Android client queues generic encrypted records through ``/v1/sync/push``,
while CRM/ERP screens and reports read ``business_parties`` and
``business_products``. Without a bridge, a customer or product captured on a
phone would never appear in the CRM. This module keeps that bridge narrow and
explicit: customers, suppliers, products, opportunities and support tickets are mirrored;
other entity types stay in the generic record store.
"""
from __future__ import annotations

import sqlite3
import math
from typing import Any

from business_api import ensure_business_tables, OrderInput
from business_workflows import TicketInput, OpportunityInput
from pydantic import ValidationError

PARTY_TYPES = {'customer': 'CUSTOMER', 'supplier': 'SUPPLIER'}


def materialize_record(connection, user_id: str, entity_type: str, entity_id: str,
                       encrypted_payload: str, plaintext_payload: dict[str, Any],
                       created_at_millis: int, deleted: bool) -> str:
    """Mirror one applied sync record and return a short status for logging."""
    if entity_type not in PARTY_TYPES and entity_type not in {"product", "support_ticket", "opportunity", "sales_order", "purchase_order"}:
        return "ignored"
    ensure_business_tables(connection)

    if entity_type in {"sales_order", "purchase_order"}:
        # Domain order transitions control reservations and accounting. Never
        # overwrite or delete an existing order from a generic sync payload.
        existing = connection.execute("SELECT 1 FROM business_orders WHERE user_id=? AND order_id=?", (user_id, entity_id)).fetchone()
        if existing or deleted:
            return "skipped_order_requires_domain_workflow"
        try:
            order = OrderInput.model_validate(plaintext_payload)
        except ValidationError:
            return "skipped_invalid_order"
        order_type, party_type = ("SALES", "CUSTOMER") if entity_type == "sales_order" else ("PURCHASE", "SUPPLIER")
        if not connection.execute("SELECT 1 FROM business_parties WHERE user_id=? AND party_type=? AND party_id=?", (user_id, party_type, order.partyId)).fetchone():
            return "skipped_missing_party"
        product_ids = [line.productId for line in order.lines]
        if len(product_ids) != len(set(product_ids)):
            return "skipped_duplicate_order_product"
        total = 0.0
        for line in order.lines:
            if not connection.execute("SELECT 1 FROM business_products WHERE user_id=? AND product_id=?", (user_id, line.productId)).fetchone():
                return "skipped_missing_product"
            amount = line.quantity * line.unitPrice
            if not math.isfinite(amount) or not math.isfinite(total + amount):
                return "skipped_invalid_order_total"
            total += amount
        connection.execute("INSERT INTO business_orders VALUES(?,?,?,?,?,?,?,?)",
            (user_id, entity_id, order_type, order.partyId, "DRAFT", total, encrypted_payload, created_at_millis))
        return "applied"

    if entity_type == "opportunity":
        connection.execute("""CREATE TABLE IF NOT EXISTS crm_opportunities (
            user_id TEXT NOT NULL, opportunity_id TEXT NOT NULL, customer_id TEXT NOT NULL,
            title TEXT NOT NULL, stage TEXT NOT NULL, expected_value REAL NOT NULL,
            payload TEXT NOT NULL, created_at INTEGER NOT NULL,
            PRIMARY KEY(user_id,opportunity_id))""")
        if deleted:
            connection.execute("DELETE FROM crm_opportunities WHERE user_id=? AND opportunity_id=?", (user_id, entity_id))
            return "deleted"
        try:
            opportunity = OpportunityInput.model_validate(plaintext_payload)
        except ValidationError:
            return "skipped_invalid_opportunity"
        customer = connection.execute("SELECT 1 FROM business_parties WHERE user_id=? AND party_type='CUSTOMER' AND party_id=?", (user_id, opportunity.customerId)).fetchone()
        if not customer:
            return "skipped_missing_customer"
        connection.execute("""INSERT INTO crm_opportunities VALUES(?,?,?,?,?,?,?,?)
            ON CONFLICT(user_id,opportunity_id) DO UPDATE SET customer_id=excluded.customer_id,
            title=excluded.title, stage=excluded.stage, expected_value=excluded.expected_value,
            payload=excluded.payload""", (user_id, entity_id, opportunity.customerId,
            opportunity.title, opportunity.stage, opportunity.expectedValue, encrypted_payload, created_at_millis))
        return "applied"

    if entity_type == "support_ticket":
        connection.execute("""CREATE TABLE IF NOT EXISTS crm_tickets (
            user_id TEXT NOT NULL, ticket_id TEXT NOT NULL, customer_id TEXT NOT NULL,
            subject TEXT NOT NULL, priority TEXT NOT NULL, status TEXT NOT NULL,
            payload TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
            PRIMARY KEY(user_id,ticket_id))""")
        if deleted:
            connection.execute("DELETE FROM crm_tickets WHERE user_id=? AND ticket_id=?", (user_id, entity_id))
            return "deleted"
        try:
            ticket = TicketInput.model_validate(plaintext_payload)
        except ValidationError:
            return "skipped_invalid_ticket"
        customer = connection.execute("SELECT 1 FROM business_parties WHERE user_id=? AND party_type='CUSTOMER' AND party_id=?", (user_id, ticket.customerId)).fetchone()
        if not customer:
            return "skipped_missing_customer"
        # Preserve a status changed through the domain API; generic sync carries no
        # version for that separate workflow and must not silently roll it back.
        connection.execute("""INSERT INTO crm_tickets VALUES(?,?,?,?,?,?,?,?,?)
            ON CONFLICT(user_id,ticket_id) DO UPDATE SET customer_id=excluded.customer_id,
            subject=excluded.subject, priority=excluded.priority, payload=excluded.payload,
            updated_at=excluded.updated_at""",
            (user_id, entity_id, ticket.customerId, ticket.subject, ticket.priority, "OPEN",
             encrypted_payload, created_at_millis, created_at_millis))
        return "applied"

    if entity_type in PARTY_TYPES:
        party_type = PARTY_TYPES[entity_type]
        if deleted:
            connection.execute(
                "DELETE FROM business_parties WHERE user_id=? AND party_type=? AND party_id=?",
                (user_id, party_type, entity_id),
            )
            return "deleted"
        connection.execute(
            """INSERT INTO business_parties(user_id,party_type,party_id,payload,created_at)
               VALUES(?,?,?,?,?)
               ON CONFLICT(user_id,party_type,party_id)
               DO UPDATE SET payload=excluded.payload, created_at=excluded.created_at""",
            (user_id, party_type, entity_id, encrypted_payload, created_at_millis),
        )
        return "applied"

    if deleted:
        connection.execute(
            "DELETE FROM business_products WHERE user_id=? AND product_id=?",
            (user_id, entity_id),
        )
        return "deleted"

    raw_sku = plaintext_payload.get("sku") if isinstance(plaintext_payload, dict) else None
    sku = str(raw_sku).strip() if raw_sku not in (None, "") else str(entity_id)
    sku = sku[:80] or str(entity_id)[:80]
    try:
        connection.execute(
            """INSERT INTO business_products(user_id,product_id,sku,payload,created_at)
               VALUES(?,?,?,?,?)
               ON CONFLICT(user_id,product_id)
               DO UPDATE SET sku=excluded.sku, payload=excluded.payload, created_at=excluded.created_at""",
            (user_id, entity_id, sku, encrypted_payload, created_at_millis),
        )
    except sqlite3.IntegrityError:
        # Another product already owns this SKU. The sync record is still stored;
        # only the CRM mirror is skipped so the push contract never fails.
        return "skipped_duplicate_sku"
    return "applied"
