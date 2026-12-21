# Supabase backend — Molido Agro AI

پشتیبانی ابری پیش‌فرض مولیدو آگرو: یک Edge Function (`functions/agro-api`) روی
دیتابیس Postgres سوپابیس با RLS.

> **وضعیت صادقانه / Honest status:** اسکیمای زیر در موج ۱ (نسخه ۱٫۲٫۰) از روی
> کد Edge Function **بازسازی** شده است، چون قبلاً هیچ migrationای در ریپو نبود و
> دیتابیس ابری از روی ریپو قابل بازسازی نبود. این اسکیما هنوز روی هیچ پروژه
> واقعی سوپابیس اجرا و اثبات نشده است (در زمان نوشتن، دسترسی زنده وجود نداشت).
> The schema below was **reconstructed from the Edge Function code** in Wave 1
> (1.2.0) because the repo previously contained no migrations, so the cloud
> database could not be rebuilt from source. It is **unproven on a real
> Supabase project** until someone applies it to one and runs the smoke tests
> at the bottom of this file.

## Contents / محتوا

| File | Purpose |
|---|---|
| `migrations/20261221000001_initial_schema.sql` | 14 tables reconstructed from every `.from()` / insert / upsert in `functions/agro-api/index.ts`, cross-checked against `server/business_api.py` and `server/sensor_api.py`. |
| `migrations/20261221000002_rls_policies.sql` | RLS enabled on all tables, fail-closed owner-scoped policies, grants, guard triggers. |
| `functions/agro-api/index.ts` | The single Edge Function API (auth, sync, CRM, ERP, sensors, team invites). |
| `../scripts/check-supabase-schema.py` | Static check: function tables ⇄ migrations, RLS coverage, no anon policies, upsert conflict targets backed by unique constraints. |

Tables: `profiles`, `sync_operations`, `sync_records`, `sync_change_log`,
`crm_leads`, `crm_activities`, `business_products`, `greenhouse_harvests`,
`inventory_movements`, `inventory_balances`, `finance_entries`,
`greenhouse_sensor_readings`, `greenhouse_sensor_thresholds`, `team_invites`.

## Rebuild from zero / بازسازی از صفر

Prerequisites: a Supabase project (new/empty, or a local `supabase start`
stack) and the [Supabase CLI](https://supabase.com/docs/guides/cli) for
option A. The migrations require the Supabase `auth` schema
(`auth.users`, `auth.uid()`, `auth.role()`) — they do **not** run on a bare
PostgreSQL without it.

### Option A — Supabase CLI (preferred)

```bash
supabase link --project-ref <your-project-ref>
supabase db push          # applies migrations/ in filename order:
                          #   20261221000001_initial_schema.sql
                          #   20261221000002_rls_policies.sql
supabase functions deploy agro-api
```

Then set the function secrets (Dashboard → Edge Functions → agro-api →
Secrets, or `supabase secrets set`). `SUPABASE_URL`, `SUPABASE_ANON_KEY` and
`SUPABASE_SERVICE_ROLE_KEY` are normally injected automatically by the
platform; verify they exist — the function reads exactly those three names.

### Option B — SQL editor (no CLI)

1. Open Dashboard → SQL Editor.
2. Paste and run `migrations/20261221000001_initial_schema.sql` **first**.
3. Paste and run `migrations/20261221000002_rls_policies.sql` **second**.
   Order matters: policies reference the tables.
4. Deploy `functions/agro-api/index.ts` (Dashboard → Edge Functions, or CLI).

Both migrations are idempotent where reasonable (`create table/index if not
exists`, policies/triggers dropped-if-exists then recreated), so re-running
them is safe. **Caveat:** `if not exists` does not reconcile drift — if the
target project already has tables with a different shape, the old shape is
kept silently. On an existing project, diff first (Dashboard → Table Editor,
or `supabase db dump`) and take a backup before applying.

### Static check (no database needed)

```bash
python3 scripts/check-supabase-schema.py
```

Exits non-zero if a table used by the function is missing from the
migrations, RLS is not enabled somewhere, a policy is granted to
`anon`/`public`, or an upsert `onConflict` target lacks a matching
PRIMARY KEY / UNIQUE constraint. Static only — it does not prove the SQL
applies.

## Security model / مدل امنیتی

- **User client (most paths):** the function builds a client with the anon
  key + the caller's user JWT, so requests run as role `authenticated` with
  `auth.uid()` = caller, and every query also filters by `user_id` (or
  `owner_user_id` for invites). RLS policies are owner-scoped the same way
  and least-privilege per operation (only what the function performs; no
  authenticated DELETE anywhere; ledgers/logs append-only).
- **⚠️ Service role bypasses RLS completely.** The admin client
  (service-role key) is used for auth-admin operations and the
  unauthenticated invite-accept flow. RLS cannot protect those paths — the
  function's own checks are the only boundary there. The service-role key
  must exist **only** in Edge Function secrets: never in the Android app,
  never in the repo, never in client config. If it leaks, rotate it in
  Dashboard → Settings → API immediately; anyone holding it has full,
  RLS-free access to every user's data.
- **Anon gets nothing:** no anon policies, and table/sequence privileges are
  revoked from `anon`/`public`. The anon key alone (which ships in clients)
  cannot read or write any table directly through PostgREST.
- **Team invites:** create/list/revoke run through the user client, so
  owner-scoped policies (`owner_user_id = auth.uid()`) exist and are safe —
  an owner sees only their own invite codes. Lookup-by-code (accept) has no
  client policy at all and runs via service role only. A guard trigger
  limits authenticated invite changes to *create pending* and
  *pending → revoked*.
- **Guard triggers** (RLS cannot express column rules): a signed-in user
  cannot change their own `profiles.role` / `workspace_owner_id` /
  `team_role_label` (set only by invite-accept via service role, so a team
  member cannot self-promote), and only OWNER/ACCOUNTANT profiles can move a
  `finance_entries` row to `POSTED` (mirrors the function's approval check
  so direct PostgREST cannot bypass it; POSTED rows are immutable for
  authenticated users).

## Known gaps / assumptions (unproven)

- **Not applied anywhere yet.** Column types, defaults and constraints are
  inferred from code. First real apply may surface mismatches (e.g. if the
  live project already has tables, constraints there may differ — notably
  `business_products` UNIQUE(user_id, sku), taken from the self-hosted
  server model, and `profiles.username` deliberately *not* unique).
- **`finance_entries` has no insert path** in the Edge Function (list /
  approve / report only), so authenticated INSERT is not granted
  (fail-closed). Rows must be created via service role / SQL until a create
  route is added — then add the matching grant + policy in a new migration.
- **`greenhouse_sensor_thresholds` is read-only** for authenticated users
  (the function only reads thresholds); writes are service-role/SQL for now.
- **Team-member data is not shared with the workspace owner** in this
  schema: data tables scope by the caller's own `user_id`, and
  `workspace_owner_id` is only recorded on the profile. That matches the
  current function code; shared-workspace access would need new policies
  and function changes, deliberately not invented here.
- `finance_entries.direction`/`status` have no CHECK constraint: the
  function treats `OUT` as outflow (anything else = inflow) while the
  self-hosted server uses `INCOME`/`EXPENSE`. Unify the vocabulary before
  adding a constraint.

## Smoke test after first real apply / تست بعد از اولین اجرا

1. `python3 scripts/check-supabase-schema.py` → `RESULT: OK`.
2. Register a user via `POST /v1/auth/register`, log in, `GET /v1/auth/me`.
3. Sync push + pull one entity; push the same idempotency key again
   (must return the stored result, not duplicate).
4. Create a lead, a product, record a harvest twice with the same
   idempotency key (second call returns the existing harvest; balance
   increases once).
5. Post a sensor reading; read sensor status.
6. Create a team invite, accept it as a new user, confirm the sub-member
   profile has the right role/`workspace_owner_id`, and that the invite
   cannot be accepted twice.
7. Negative RLS checks with two users A/B: using B's JWT directly against
   PostgREST, selecting/updating A's rows in every table returns/affects
   zero rows; with only the anon key, every table access is denied.
