-- ============================================================================
-- Molido Agro AI — Supabase initial schema (RECONSTRUCTED, Wave 1 / 1.2.0)
-- بازسازی اسکیمای اولیه سوپابیس از روی کد Edge Function
-- ----------------------------------------------------------------------------
-- Source of truth used for this reconstruction:
--   supabase/functions/agro-api/index.ts  (every .from(...) / .select(...) /
--   .insert(...) / .upsert(..., { onConflict }) / .eq(...) call)
-- Cross-checked (read-only) against the self-hosted server model:
--   server/business_api.py (business_products, inventory_*, finance_entries)
--   server/sensor_api.py   (greenhouse_sensor_readings / _thresholds)
--
-- IMPORTANT / مهم:
--   * This schema was reconstructed from code, NOT exported from the live
--     Supabase project. It has NOT been applied to, or verified against, a
--     real Supabase project yet (no live access during Wave 1).
--     این اسکیما از روی کد بازسازی شده و هنوز روی پروژه واقعی سوپابیس
--     اجرا/اثبات نشده است.
--   * Run order: this file first, then 20261221000002_rls_policies.sql.
--   * Requires a real Supabase database (schema `auth` with `auth.users`,
--     extensions `pgcrypto` for gen_random_uuid()). It will NOT run on a
--     bare PostgreSQL without the Supabase auth schema.
--   * Idempotent where reasonable: `create table if not exists`,
--     `create index if not exists`. NOTE: if a table already exists with a
--     DIFFERENT shape, `if not exists` silently keeps the old shape — this
--     migration does not reconcile drift. Compare before applying to a
--     project that already has data.
--
-- Conventions inferred from the function:
--   * Every data table is scoped by `user_id` = the authenticated user's id
--     (auth.uid()); team_invites is scoped by `owner_user_id`. The function
--     always filters `.eq("user_id", auth.userId)` (or owner_user_id).
--   * Business identifiers supplied by clients (lead_id, product_id, ...)
--     are TEXT, not uuid: the function accepts arbitrary client strings
--     (String(body.id ?? crypto.randomUUID())).
--   * `payload` columns are jsonb (function inserts/selects JS objects).
--   * Quantities / money are numeric (never float) — the function sends JS
--     numbers; numeric avoids binary-float drift for quantity/money.
--   * Upsert conflict targets used by the function, each backed below by a
--     matching PRIMARY KEY / UNIQUE constraint:
--       profiles.id                                        (onConflict "id")
--       sync_records (user_id, entity_type, entity_id)
--       business_products (user_id, product_id)
--       inventory_balances (user_id, warehouse_id, product_id)
-- ============================================================================

create extension if not exists pgcrypto;

-- ----------------------------------------------------------------------------
-- profiles — one row per auth user.
-- Function usage: select username/full_name/role/team_role_label/
-- workspace_owner_id by id; upsert onConflict "id" at register (role OWNER)
-- and at invite-accept via service role (role OPERATOR/ACCOUNTANT,
-- workspace_owner_id = inviter, team_role_label = Persian label).
-- ----------------------------------------------------------------------------
create table if not exists public.profiles (
  id                 uuid primary key references auth.users (id) on delete cascade,
  username           text not null,
  full_name          text not null default '',
  role               text not null default 'OWNER'
                       check (role in ('OWNER', 'OPERATOR', 'ACCOUNTANT')),
  team_role_label    text,
  workspace_owner_id uuid references auth.users (id) on delete set null,
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now()
);
-- username is deliberately NOT unique: the function never queries by
-- username, and two e-mail sign-ups can share a local-part. Auth e-mail
-- uniqueness is the real identity constraint. (Assumption — see README.)
create index if not exists idx_profiles_username on public.profiles (username);
create index if not exists idx_profiles_workspace_owner
  on public.profiles (workspace_owner_id);

-- ----------------------------------------------------------------------------
-- sync_operations — idempotency ledger for sync push.
-- Function usage: select result by (user_id, idempotency_key);
-- insert (user_id, idempotency_key, request_hash, result).
-- UNIQUE(user_id, idempotency_key) makes the ledger race-safe; the function
-- ignores the insert error, so a duplicate insert failing is acceptable.
-- ----------------------------------------------------------------------------
create table if not exists public.sync_operations (
  id              bigint generated always as identity primary key,
  user_id         uuid not null references auth.users (id) on delete cascade,
  idempotency_key text not null,
  request_hash    text not null,
  result          jsonb not null default '{}'::jsonb,
  created_at      timestamptz not null default now(),
  constraint uq_sync_operations_user_key unique (user_id, idempotency_key)
);

-- ----------------------------------------------------------------------------
-- sync_records — current state per synced entity.
-- Function usage: select version by (user_id, entity_type, entity_id);
-- upsert onConflict "user_id,entity_type,entity_id" with
-- payload/version/deleted/updated_at.
-- ----------------------------------------------------------------------------
create table if not exists public.sync_records (
  user_id     uuid not null references auth.users (id) on delete cascade,
  entity_type text not null,
  entity_id   text not null,
  payload     jsonb not null default '{}'::jsonb,
  version     bigint not null default 0 check (version >= 0),
  deleted     boolean not null default false,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  constraint pk_sync_records primary key (user_id, entity_type, entity_id)
);

-- ----------------------------------------------------------------------------
-- sync_change_log — append-only change feed for sync pull.
-- Function usage: insert (user_id, entity_type, entity_id, payload,
-- version, deleted, updated_at); pull selects id/... where user_id = ?
-- and id > cursor order by id. `id` is therefore a numeric identity cursor
-- (function does Number(row.id)).
-- ----------------------------------------------------------------------------
create table if not exists public.sync_change_log (
  id          bigint generated always as identity primary key,
  user_id     uuid not null references auth.users (id) on delete cascade,
  entity_type text not null,
  entity_id   text not null,
  payload     jsonb not null default '{}'::jsonb,
  version     bigint not null check (version >= 0),
  deleted     boolean not null default false,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);
create index if not exists idx_sync_change_log_user_id
  on public.sync_change_log (user_id, id);

-- ----------------------------------------------------------------------------
-- crm_leads — function: select lead_id/stage/estimated_value/currency/
-- payload order by updated_at desc; insert (user_id, lead_id, customer_id,
-- stage, estimated_value, currency, payload, created_at, updated_at);
-- update stage/updated_at by (user_id, lead_id).
-- Stage set is the function's VALID_LEAD_STAGES.
-- ----------------------------------------------------------------------------
create table if not exists public.crm_leads (
  user_id         uuid not null references auth.users (id) on delete cascade,
  lead_id         text not null,
  customer_id     text,
  stage           text not null default 'NEW'
                    check (stage in ('NEW', 'QUALIFIED', 'PROPOSAL', 'WON', 'LOST')),
  estimated_value numeric not null default 0,
  currency        text not null default 'IRR',
  payload         jsonb not null default '{}'::jsonb,
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  constraint pk_crm_leads primary key (user_id, lead_id)
);
create index if not exists idx_crm_leads_user_updated
  on public.crm_leads (user_id, updated_at desc);

-- ----------------------------------------------------------------------------
-- crm_activities — function: select activity_id/lead_id/activity_type/
-- subject/state/payload order by created_at desc; insert (user_id,
-- activity_id, lead_id, activity_type, subject, state='OPEN', payload).
-- Activity-type set is the function's VALID_ACTIVITY_TYPES. No FK to
-- crm_leads: the function allows lead_id values with no matching lead row.
-- ----------------------------------------------------------------------------
create table if not exists public.crm_activities (
  user_id       uuid not null references auth.users (id) on delete cascade,
  activity_id   text not null,
  lead_id       text,
  activity_type text not null default 'TASK'
                  check (activity_type in ('CALL', 'EMAIL', 'MEETING', 'TASK', 'NOTE', 'VISIT')),
  subject       text not null,
  state         text not null default 'OPEN',
  payload       jsonb not null default '{}'::jsonb,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  constraint pk_crm_activities primary key (user_id, activity_id)
);
create index if not exists idx_crm_activities_user_created
  on public.crm_activities (user_id, created_at desc);

-- ----------------------------------------------------------------------------
-- business_products — function: select product_id/sku/payload order by
-- updated_at desc; upsert onConflict "user_id,product_id" with sku/payload/
-- updated_at. UNIQUE(user_id, sku) mirrors the self-hosted server model
-- (server/business_api.py). NOTE: upserting a second product_id with an
-- already-used sku will fail on that constraint — same as the server.
-- ----------------------------------------------------------------------------
create table if not exists public.business_products (
  user_id    uuid not null references auth.users (id) on delete cascade,
  product_id text not null,
  sku        text not null,
  payload    jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint pk_business_products primary key (user_id, product_id),
  constraint uq_business_products_user_sku unique (user_id, sku)
);
create index if not exists idx_business_products_user_updated
  on public.business_products (user_id, updated_at desc);

-- ----------------------------------------------------------------------------
-- greenhouse_harvests — function: idempotency via harvest_id = client
-- idempotency key; select by (user_id, harvest_id); insert (user_id,
-- harvest_id, greenhouse_id, crop_cycle_id, product_id, warehouse_id,
-- quantity, unit_price, payload). greenhouse/crop/product ids are client
-- text ids (synced entities), so no FKs.
-- ----------------------------------------------------------------------------
create table if not exists public.greenhouse_harvests (
  user_id       uuid not null references auth.users (id) on delete cascade,
  harvest_id    text not null,
  greenhouse_id text not null,
  crop_cycle_id text,
  product_id    text not null,
  warehouse_id  text not null default 'MAIN',
  quantity      numeric not null check (quantity > 0),
  unit_price    numeric not null default 0 check (unit_price >= 0),
  payload       jsonb not null default '{}'::jsonb,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  constraint pk_greenhouse_harvests primary key (user_id, harvest_id)
);
create index if not exists idx_greenhouse_harvests_user_greenhouse
  on public.greenhouse_harvests (user_id, greenhouse_id, created_at desc);

-- ----------------------------------------------------------------------------
-- inventory_movements — function: insert only (user_id, idempotency_key
-- 'harvest:<key>', warehouse_id, product_id, movement_type, quantity,
-- payload); insert error is ignored by the function, so the UNIQUE below
-- turns a retried harvest into a no-op instead of a double movement.
-- Mirrors server/business_api.py (unique user_id+idempotency_key).
-- ----------------------------------------------------------------------------
create table if not exists public.inventory_movements (
  id              bigint generated always as identity primary key,
  user_id         uuid not null references auth.users (id) on delete cascade,
  idempotency_key text not null,
  warehouse_id    text not null,
  product_id      text not null,
  movement_type   text not null,
  quantity        numeric not null,
  payload         jsonb not null default '{}'::jsonb,
  created_at      timestamptz not null default now(),
  constraint uq_inventory_movements_user_key unique (user_id, idempotency_key)
);
create index if not exists idx_inventory_movements_lookup
  on public.inventory_movements (user_id, warehouse_id, product_id, created_at desc);

-- ----------------------------------------------------------------------------
-- inventory_balances — function: select quantity by (user_id, warehouse_id,
-- product_id); upsert onConflict "user_id,warehouse_id,product_id".
-- quantity >= 0 mirrors the server model.
-- ----------------------------------------------------------------------------
create table if not exists public.inventory_balances (
  user_id      uuid not null references auth.users (id) on delete cascade,
  warehouse_id text not null,
  product_id   text not null,
  quantity     numeric not null default 0 check (quantity >= 0),
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now(),
  constraint pk_inventory_balances primary key (user_id, warehouse_id, product_id)
);

-- ----------------------------------------------------------------------------
-- finance_entries — function: select entry_id/direction/amount/currency/
-- status/payload (optional status filter) order by created_at desc;
-- update status='POSTED' by (user_id, entry_id) after a role check;
-- report sums amount by direction for status='POSTED'.
-- NOTE: the Edge Function has NO insert path for finance entries — rows
-- must currently be created outside it (service role / SQL / future route).
-- direction/status have no CHECK: the function treats 'OUT' as outflow and
-- anything else as inflow, while the self-hosted server uses
-- 'INCOME'/'EXPENSE'; a strict check here could reject existing rows.
-- Defaults follow the server: status 'PENDING_APPROVAL', currency 'IRR'.
-- ----------------------------------------------------------------------------
create table if not exists public.finance_entries (
  user_id    uuid not null references auth.users (id) on delete cascade,
  entry_id   text not null,
  direction  text not null default 'IN',
  amount     numeric not null default 0,
  currency   text not null default 'IRR',
  status     text not null default 'PENDING_APPROVAL',
  payload    jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint pk_finance_entries primary key (user_id, entry_id)
);
create index if not exists idx_finance_entries_user_status_created
  on public.finance_entries (user_id, status, created_at desc);

-- ----------------------------------------------------------------------------
-- greenhouse_sensor_readings — function: duplicate check by
-- (user_id, idempotency_key) selecting id; insert (user_id, greenhouse_id,
-- sensor_id, idempotency_key, measured_at, received_at, payload) returning
-- id; status/list select measured_at/payload (and sensor_id) by
-- (user_id, greenhouse_id) order by measured_at desc.
-- measured_at/received_at are timestamptz (function sends ISO strings).
-- ----------------------------------------------------------------------------
create table if not exists public.greenhouse_sensor_readings (
  id              bigint generated always as identity primary key,
  user_id         uuid not null references auth.users (id) on delete cascade,
  greenhouse_id   text not null,
  sensor_id       text not null default 'manual',
  idempotency_key text not null,
  measured_at     timestamptz not null default now(),
  received_at     timestamptz not null default now(),
  payload         jsonb not null default '{}'::jsonb,
  created_at      timestamptz not null default now(),
  constraint uq_sensor_readings_user_key unique (user_id, idempotency_key)
);
create index if not exists idx_sensor_readings_lookup
  on public.greenhouse_sensor_readings (user_id, greenhouse_id, measured_at desc);

-- ----------------------------------------------------------------------------
-- greenhouse_sensor_thresholds — function: select payload by
-- (user_id, greenhouse_id) with maybeSingle(), so the pair must be unique.
-- No write path in the Edge Function (thresholds payload keys read:
-- minTempC/maxTempC/minHumidityPct/maxHumidityPct).
-- ----------------------------------------------------------------------------
create table if not exists public.greenhouse_sensor_thresholds (
  user_id       uuid not null references auth.users (id) on delete cascade,
  greenhouse_id text not null,
  payload       jsonb not null default '{}'::jsonb,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  constraint pk_sensor_thresholds primary key (user_id, greenhouse_id)
);

-- ----------------------------------------------------------------------------
-- team_invites — function: owner creates/lists/revokes via the user client
-- (insert owner_user_id/invite_code/invitee_name/invitee_phone/role/
-- server_role/greenhouse_name/status='pending'/expires_at, select * by
-- owner_user_id order by created_at desc, update status='revoked' by id);
-- invite ACCEPT is unauthenticated and runs via the service-role admin
-- client: select * by invite_code, update status/accepted_by/
-- accepted_username/accepted_at (or status='expired') by id.
-- invite_code is globally UNIQUE: accept looks it up without an owner, and
-- create retries when the insert error mentions "duplicate".
-- role = Persian team label (function's ALLOWED_TEAM_ROLES keys);
-- server_role = OPERATOR/ACCOUNTANT only (never OWNER via invite).
-- id is uuid: the function only stringifies it / matches it back.
-- ----------------------------------------------------------------------------
create table if not exists public.team_invites (
  id                uuid primary key default gen_random_uuid(),
  owner_user_id     uuid not null references auth.users (id) on delete cascade,
  invite_code       text not null,
  invitee_name      text not null,
  invitee_phone     text not null default '',
  role              text not null default 'کارگر'
                      check (role in ('کارگر', 'کارشناس', 'مدیر سالن', 'حسابدار')),
  server_role       text not null default 'OPERATOR'
                      check (server_role in ('OPERATOR', 'ACCOUNTANT')),
  greenhouse_name   text not null default '',
  status            text not null default 'pending'
                      check (status in ('pending', 'accepted', 'revoked', 'expired')),
  expires_at        timestamptz not null,
  accepted_by       uuid references auth.users (id) on delete set null,
  accepted_username text,
  accepted_at       timestamptz,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  constraint uq_team_invites_code unique (invite_code)
);
create index if not exists idx_team_invites_owner_created
  on public.team_invites (owner_user_id, created_at desc);
