-- ============================================================================
-- Molido Agro AI — Row Level Security (RECONSTRUCTED, Wave 1 / 1.2.0)
-- سیاست‌های امنیت سطح ردیف (RLS) — fail-closed
-- ----------------------------------------------------------------------------
-- Run AFTER 20261221000001_initial_schema.sql.
-- NOT yet applied to / verified against a real Supabase project.
-- هنوز روی پروژه واقعی سوپابیس اجرا و اثبات نشده است.
--
-- How the Edge Function (supabase/functions/agro-api/index.ts) accesses data:
--   * userClient  = anon key + the caller's user JWT  -> role `authenticated`,
--     auth.uid() = caller. Almost all data paths use this client and also
--     filter `.eq("user_id", auth.userId)` (team_invites: owner_user_id).
--     RLS below is therefore LOAD-BEARING for those paths, not decoration:
--     without these policies the function cannot read/write its own rows,
--     and with permissive policies any signed-in user could reach other
--     users' rows directly through PostgREST.
--   * admin client = service-role key -> BYPASSES RLS entirely. Used only
--     for: auth admin operations (create user, sign out, change password),
--     the unauthenticated invite-accept flow (team_invites lookup/update by
--     invite_code + profiles upsert for the new sub-member). RLS cannot
--     protect those paths; the service-role key must stay server-side only
--     (Edge Function secrets), never in the app. RLS here is the boundary
--     for direct PostgREST access and defense-in-depth for the function.
--   * anon client = anon key, no user JWT -> role `anon`. Used only for
--     auth sign-in. NO table below grants anon anything: no anon policies,
--     and table privileges are revoked from anon/public (fail-closed).
--
-- Policy shape: owner-scoped (`user_id = auth.uid()`, profiles `id =
-- auth.uid()`, team_invites `owner_user_id = auth.uid()`), least-privilege
-- per operation — only the operations the function actually performs via
-- the user client are granted. In particular there is NO authenticated
-- DELETE anywhere (sync uses a `deleted` flag; ledgers/logs are
-- append-only), no authenticated INSERT into finance_entries (the function
-- has no create route; rows are created via service role / SQL until a
-- route exists) and no authenticated write to
-- greenhouse_sensor_thresholds (function only reads them).
--
-- team_invites: the owner-scoped policies below are REQUIRED because
-- create/list/revoke run through the user client. They are safe: an owner
-- can only see/manage invites they created (invite codes of other owners
-- are invisible), and accept runs via service role, so no anon/authenticated
-- policy ever exposes lookup-by-code. A guard trigger additionally limits
-- authenticated updates to pending -> revoked with no other column changes.
--
-- Idempotent: policies/triggers are dropped-if-exists then recreated;
-- enable-RLS / grant / revoke are naturally repeatable.
-- ============================================================================

-- ----------------------------------------------------------------------------
-- Enable RLS on every table (no FORCE: the table owner / SQL editor keeps
-- administrative access for rebuilds and manual finance-entry creation;
-- service_role bypasses RLS regardless — see header).
-- ----------------------------------------------------------------------------
alter table public.profiles                    enable row level security;
alter table public.sync_operations             enable row level security;
alter table public.sync_records                enable row level security;
alter table public.sync_change_log             enable row level security;
alter table public.crm_leads                   enable row level security;
alter table public.crm_activities              enable row level security;
alter table public.business_products           enable row level security;
alter table public.greenhouse_harvests         enable row level security;
alter table public.inventory_movements         enable row level security;
alter table public.inventory_balances          enable row level security;
alter table public.finance_entries             enable row level security;
alter table public.greenhouse_sensor_readings  enable row level security;
alter table public.greenhouse_sensor_thresholds enable row level security;
alter table public.team_invites                enable row level security;

-- ----------------------------------------------------------------------------
-- Table privileges: revoke everything from anon/public, grant only the
-- operations the function performs to authenticated, full access to
-- service_role (it bypasses RLS but still needs privileges).
-- ----------------------------------------------------------------------------
revoke all on table public.profiles                    from anon, public;
revoke all on table public.sync_operations             from anon, public;
revoke all on table public.sync_records                from anon, public;
revoke all on table public.sync_change_log             from anon, public;
revoke all on table public.crm_leads                   from anon, public;
revoke all on table public.crm_activities              from anon, public;
revoke all on table public.business_products           from anon, public;
revoke all on table public.greenhouse_harvests         from anon, public;
revoke all on table public.inventory_movements         from anon, public;
revoke all on table public.inventory_balances          from anon, public;
revoke all on table public.finance_entries             from anon, public;
revoke all on table public.greenhouse_sensor_readings  from anon, public;
revoke all on table public.greenhouse_sensor_thresholds from anon, public;
revoke all on table public.team_invites                from anon, public;

grant select, insert, update on table public.profiles                    to authenticated;
grant select, insert         on table public.sync_operations             to authenticated;
grant select, insert, update on table public.sync_records                to authenticated;
grant select, insert         on table public.sync_change_log             to authenticated;
grant select, insert, update on table public.crm_leads                   to authenticated;
grant select, insert         on table public.crm_activities              to authenticated;
grant select, insert, update on table public.business_products           to authenticated;
grant select, insert         on table public.greenhouse_harvests         to authenticated;
grant select, insert         on table public.inventory_movements         to authenticated;
grant select, insert, update on table public.inventory_balances          to authenticated;
grant select, update         on table public.finance_entries             to authenticated;
grant select, insert         on table public.greenhouse_sensor_readings  to authenticated;
grant select                 on table public.greenhouse_sensor_thresholds to authenticated;
grant select, insert, update on table public.team_invites                to authenticated;

grant all on table public.profiles                    to service_role;
grant all on table public.sync_operations             to service_role;
grant all on table public.sync_records                to service_role;
grant all on table public.sync_change_log             to service_role;
grant all on table public.crm_leads                   to service_role;
grant all on table public.crm_activities              to service_role;
grant all on table public.business_products           to service_role;
grant all on table public.greenhouse_harvests         to service_role;
grant all on table public.inventory_movements         to service_role;
grant all on table public.inventory_balances          to service_role;
grant all on table public.finance_entries             to service_role;
grant all on table public.greenhouse_sensor_readings  to service_role;
grant all on table public.greenhouse_sensor_thresholds to service_role;
grant all on table public.team_invites                to service_role;

-- Identity sequences behind bigint PKs: inserts via PostgREST need usage.
-- (In Supabase these are usually covered by default privileges; explicit
-- grants keep a from-zero rebuild working regardless.)
grant usage, select on all sequences in schema public to authenticated;
grant usage, select on all sequences in schema public to service_role;
revoke all on all sequences in schema public from anon, public;

-- ----------------------------------------------------------------------------
-- profiles: own row only (id = auth.uid()). Column-level privilege guard
-- (role / workspace_owner_id / team_role_label) is the trigger further down:
-- RLS alone would let a team member promote their own role via PostgREST.
-- ----------------------------------------------------------------------------
drop policy if exists profiles_select_own on public.profiles;
create policy profiles_select_own on public.profiles
  for select to authenticated using (id = auth.uid());

drop policy if exists profiles_insert_own on public.profiles;
create policy profiles_insert_own on public.profiles
  for insert to authenticated with check (id = auth.uid());

drop policy if exists profiles_update_own on public.profiles;
create policy profiles_update_own on public.profiles
  for update to authenticated
  using (id = auth.uid()) with check (id = auth.uid());

-- ----------------------------------------------------------------------------
-- Owner-scoped tables (user_id = auth.uid()).
-- ----------------------------------------------------------------------------

-- sync_operations: append-only idempotency ledger.
drop policy if exists sync_operations_select_own on public.sync_operations;
create policy sync_operations_select_own on public.sync_operations
  for select to authenticated using (user_id = auth.uid());
drop policy if exists sync_operations_insert_own on public.sync_operations;
create policy sync_operations_insert_own on public.sync_operations
  for insert to authenticated with check (user_id = auth.uid());

-- sync_records: upsert needs insert + update.
drop policy if exists sync_records_select_own on public.sync_records;
create policy sync_records_select_own on public.sync_records
  for select to authenticated using (user_id = auth.uid());
drop policy if exists sync_records_insert_own on public.sync_records;
create policy sync_records_insert_own on public.sync_records
  for insert to authenticated with check (user_id = auth.uid());
drop policy if exists sync_records_update_own on public.sync_records;
create policy sync_records_update_own on public.sync_records
  for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- sync_change_log: append-only.
drop policy if exists sync_change_log_select_own on public.sync_change_log;
create policy sync_change_log_select_own on public.sync_change_log
  for select to authenticated using (user_id = auth.uid());
drop policy if exists sync_change_log_insert_own on public.sync_change_log;
create policy sync_change_log_insert_own on public.sync_change_log
  for insert to authenticated with check (user_id = auth.uid());

-- crm_leads: list/create/move-stage.
drop policy if exists crm_leads_select_own on public.crm_leads;
create policy crm_leads_select_own on public.crm_leads
  for select to authenticated using (user_id = auth.uid());
drop policy if exists crm_leads_insert_own on public.crm_leads;
create policy crm_leads_insert_own on public.crm_leads
  for insert to authenticated with check (user_id = auth.uid());
drop policy if exists crm_leads_update_own on public.crm_leads;
create policy crm_leads_update_own on public.crm_leads
  for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- crm_activities: list/create only.
drop policy if exists crm_activities_select_own on public.crm_activities;
create policy crm_activities_select_own on public.crm_activities
  for select to authenticated using (user_id = auth.uid());
drop policy if exists crm_activities_insert_own on public.crm_activities;
create policy crm_activities_insert_own on public.crm_activities
  for insert to authenticated with check (user_id = auth.uid());

-- business_products: list + upsert.
drop policy if exists business_products_select_own on public.business_products;
create policy business_products_select_own on public.business_products
  for select to authenticated using (user_id = auth.uid());
drop policy if exists business_products_insert_own on public.business_products;
create policy business_products_insert_own on public.business_products
  for insert to authenticated with check (user_id = auth.uid());
drop policy if exists business_products_update_own on public.business_products;
create policy business_products_update_own on public.business_products
  for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- greenhouse_harvests: read (idempotency check) + insert.
drop policy if exists greenhouse_harvests_select_own on public.greenhouse_harvests;
create policy greenhouse_harvests_select_own on public.greenhouse_harvests
  for select to authenticated using (user_id = auth.uid());
drop policy if exists greenhouse_harvests_insert_own on public.greenhouse_harvests;
create policy greenhouse_harvests_insert_own on public.greenhouse_harvests
  for insert to authenticated with check (user_id = auth.uid());

-- inventory_movements: insert only in the function; select granted for
-- owner visibility/debugging of their own movements (still owner-scoped).
drop policy if exists inventory_movements_select_own on public.inventory_movements;
create policy inventory_movements_select_own on public.inventory_movements
  for select to authenticated using (user_id = auth.uid());
drop policy if exists inventory_movements_insert_own on public.inventory_movements;
create policy inventory_movements_insert_own on public.inventory_movements
  for insert to authenticated with check (user_id = auth.uid());

-- inventory_balances: read + upsert.
drop policy if exists inventory_balances_select_own on public.inventory_balances;
create policy inventory_balances_select_own on public.inventory_balances
  for select to authenticated using (user_id = auth.uid());
drop policy if exists inventory_balances_insert_own on public.inventory_balances;
create policy inventory_balances_insert_own on public.inventory_balances
  for insert to authenticated with check (user_id = auth.uid());
drop policy if exists inventory_balances_update_own on public.inventory_balances;
create policy inventory_balances_update_own on public.inventory_balances
  for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- finance_entries: read + approve (status update). NO authenticated insert
-- or delete — see header. The guard trigger below enforces that only
-- OWNER/ACCOUNTANT profiles can move an entry to POSTED, mirroring the
-- function's role check so direct PostgREST cannot bypass it.
drop policy if exists finance_entries_select_own on public.finance_entries;
create policy finance_entries_select_own on public.finance_entries
  for select to authenticated using (user_id = auth.uid());
drop policy if exists finance_entries_update_own on public.finance_entries;
create policy finance_entries_update_own on public.finance_entries
  for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- greenhouse_sensor_readings: read + insert.
drop policy if exists greenhouse_sensor_readings_select_own on public.greenhouse_sensor_readings;
create policy greenhouse_sensor_readings_select_own on public.greenhouse_sensor_readings
  for select to authenticated using (user_id = auth.uid());
drop policy if exists greenhouse_sensor_readings_insert_own on public.greenhouse_sensor_readings;
create policy greenhouse_sensor_readings_insert_own on public.greenhouse_sensor_readings
  for insert to authenticated with check (user_id = auth.uid());

-- greenhouse_sensor_thresholds: read-only for authenticated (function only
-- reads; writes happen via service role / SQL until a route exists).
drop policy if exists greenhouse_sensor_thresholds_select_own on public.greenhouse_sensor_thresholds;
create policy greenhouse_sensor_thresholds_select_own on public.greenhouse_sensor_thresholds
  for select to authenticated using (user_id = auth.uid());

-- ----------------------------------------------------------------------------
-- team_invites: owner-only (owner_user_id = auth.uid()). No policy exposes
-- lookup by invite_code; accept is service-role only. Guard trigger below
-- limits authenticated changes to creating a pending invite and revoking it.
-- ----------------------------------------------------------------------------
drop policy if exists team_invites_select_own on public.team_invites;
create policy team_invites_select_own on public.team_invites
  for select to authenticated using (owner_user_id = auth.uid());
drop policy if exists team_invites_insert_own on public.team_invites;
create policy team_invites_insert_own on public.team_invites
  for insert to authenticated with check (owner_user_id = auth.uid());
drop policy if exists team_invites_update_own on public.team_invites;
create policy team_invites_update_own on public.team_invites
  for update to authenticated
  using (owner_user_id = auth.uid()) with check (owner_user_id = auth.uid());

-- ============================================================================
-- Guard triggers (defense-in-depth; RLS cannot express column rules).
-- They only restrict the `authenticated` role: service_role (invite accept,
-- admin paths) and direct SQL (postgres, auth.role() is null) pass through.
-- ============================================================================

-- profiles: a signed-in user may create their own OWNER profile at register
-- (role OWNER, no workspace owner, no team label — exactly what the
-- function inserts) and may edit username/full_name, but may NOT change
-- role / workspace_owner_id / team_role_label afterwards. Those are set
-- only by the service-role invite-accept path. Without this, a team member
-- (OPERATOR) could self-promote to ACCOUNTANT/OWNER via PostgREST.
create or replace function public.agro_guard_profile_privileges()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if coalesce(auth.role(), '') = 'authenticated' then
    if tg_op = 'INSERT' then
      if new.role <> 'OWNER'
         or new.workspace_owner_id is not null
         or coalesce(new.team_role_label, '') <> '' then
        raise exception 'profiles: privileged fields are set by the server only';
      end if;
    elsif tg_op = 'UPDATE' then
      if new.role is distinct from old.role
         or new.workspace_owner_id is distinct from old.workspace_owner_id
         or new.team_role_label is distinct from old.team_role_label then
        raise exception 'profiles: privileged fields are set by the server only';
      end if;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists trg_profiles_guard_privileges on public.profiles;
create trigger trg_profiles_guard_privileges
  before insert or update on public.profiles
  for each row execute function public.agro_guard_profile_privileges();

-- finance_entries: mirror the function's approval rule at the database:
-- an authenticated user may only move their entry to POSTED when their
-- profile role is OWNER or ACCOUNTANT; POSTED entries are immutable for
-- authenticated users, and amount/direction/entry identity cannot be
-- edited through the update policy (the function only updates status).
create or replace function public.agro_guard_finance_entries()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  v_role text;
begin
  if coalesce(auth.role(), '') = 'authenticated' then
    if tg_op = 'UPDATE' then
      if old.status = 'POSTED' then
        raise exception 'finance_entries: POSTED entries are immutable';
      end if;
      if new.entry_id is distinct from old.entry_id
         or new.direction is distinct from old.direction
         or new.amount is distinct from old.amount
         or new.currency is distinct from old.currency
         or new.payload is distinct from old.payload
         or new.created_at is distinct from old.created_at then
        raise exception 'finance_entries: only status may change';
      end if;
    end if;
    if new.status = 'POSTED'
       and (tg_op = 'INSERT' or old.status is distinct from 'POSTED') then
      select role into v_role from public.profiles where id = auth.uid();
      if coalesce(v_role, '') not in ('OWNER', 'ACCOUNTANT') then
        raise exception 'finance_entries: only OWNER or ACCOUNTANT may post';
      end if;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists trg_finance_entries_guard on public.finance_entries;
create trigger trg_finance_entries_guard
  before insert or update on public.finance_entries
  for each row execute function public.agro_guard_finance_entries();

-- team_invites: authenticated owners may create a fresh pending invite and
-- revoke a pending one; everything else (accept fields, expiry, code,
-- server_role changes after creation) is service-role/SQL only.
create or replace function public.agro_guard_team_invites()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if coalesce(auth.role(), '') = 'authenticated' then
    if tg_op = 'INSERT' then
      if new.status <> 'pending'
         or new.accepted_by is not null
         or new.accepted_username is not null
         or new.accepted_at is not null then
        raise exception 'team_invites: new invites must be pending and unaccepted';
      end if;
    elsif tg_op = 'UPDATE' then
      if old.status <> 'pending' or new.status <> 'revoked'
         or new.owner_user_id is distinct from old.owner_user_id
         or new.invite_code is distinct from old.invite_code
         or new.invitee_name is distinct from old.invitee_name
         or new.invitee_phone is distinct from old.invitee_phone
         or new.role is distinct from old.role
         or new.server_role is distinct from old.server_role
         or new.greenhouse_name is distinct from old.greenhouse_name
         or new.expires_at is distinct from old.expires_at
         or new.accepted_by is distinct from old.accepted_by
         or new.accepted_username is distinct from old.accepted_username
         or new.accepted_at is distinct from old.accepted_at
         or new.created_at is distinct from old.created_at then
        raise exception 'team_invites: owners may only revoke a pending invite';
      end if;
    end if;
  end if;
  return new;
end;
$$;

drop trigger if exists trg_team_invites_guard on public.team_invites;
create trigger trg_team_invites_guard
  before insert or update on public.team_invites
  for each row execute function public.agro_guard_team_invites();

-- ============================================================================
-- updated_at maintenance. The function sets updated_at explicitly on most
-- writes; this trigger covers the paths that do not (crm_activities insert
-- default, finance approve, invite revoke, ...) and keeps it monotonic.
-- ============================================================================
create or replace function public.agro_set_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at := now();
  return new;
end;
$$;

drop trigger if exists trg_profiles_updated_at on public.profiles;
create trigger trg_profiles_updated_at before update on public.profiles
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_sync_records_updated_at on public.sync_records;
create trigger trg_sync_records_updated_at before update on public.sync_records
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_sync_change_log_updated_at on public.sync_change_log;
create trigger trg_sync_change_log_updated_at before update on public.sync_change_log
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_crm_leads_updated_at on public.crm_leads;
create trigger trg_crm_leads_updated_at before update on public.crm_leads
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_crm_activities_updated_at on public.crm_activities;
create trigger trg_crm_activities_updated_at before update on public.crm_activities
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_business_products_updated_at on public.business_products;
create trigger trg_business_products_updated_at before update on public.business_products
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_greenhouse_harvests_updated_at on public.greenhouse_harvests;
create trigger trg_greenhouse_harvests_updated_at before update on public.greenhouse_harvests
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_inventory_balances_updated_at on public.inventory_balances;
create trigger trg_inventory_balances_updated_at before update on public.inventory_balances
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_finance_entries_updated_at on public.finance_entries;
create trigger trg_finance_entries_updated_at before update on public.finance_entries
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_sensor_thresholds_updated_at on public.greenhouse_sensor_thresholds;
create trigger trg_sensor_thresholds_updated_at before update on public.greenhouse_sensor_thresholds
  for each row execute function public.agro_set_updated_at();

drop trigger if exists trg_team_invites_updated_at on public.team_invites;
create trigger trg_team_invites_updated_at before update on public.team_invites
  for each row execute function public.agro_set_updated_at();
