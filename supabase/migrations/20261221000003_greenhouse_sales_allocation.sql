-- Molido Agro AI 1.3.0 — per-greenhouse sales + shared purchase allocation
-- فروش محصول هر گلخانه جداست؛ فقط خرید سم و لوازم مشترک است و هزینه‌اش
-- خودکار (مصرف، وگرنه مساحت) بین گلخانه‌ها تقسیم می‌شود.
-- NOT yet applied to / verified against a real Supabase project.

alter table public.finance_entries
  add column if not exists greenhouse_id text,
  add column if not exists allocation_of text,
  add column if not exists allocation_basis text;

create index if not exists idx_finance_entries_user_greenhouse
  on public.finance_entries (user_id, greenhouse_id, created_at desc);

-- New sale/income rows must belong to exactly one greenhouse. NOT VALID so
-- existing unassigned rows («بدون گلخانه») stay readable until assigned;
-- they are never fake-assigned.
alter table public.finance_entries
  drop constraint if exists finance_income_requires_greenhouse;
alter table public.finance_entries
  add constraint finance_income_requires_greenhouse
  check (direction not in ('IN', 'INCOME') or greenhouse_id is not null)
  not valid;

-- Audit trail of automatic shared-cost allocation. Amounts are integer
-- rials; allocated parts of one purchase sum exactly to its total.
create table if not exists public.shared_purchase_allocations (
  user_id       uuid not null references auth.users (id) on delete cascade,
  allocation_id text not null,
  purchase_id   text not null,
  greenhouse_id text not null,
  amount_rials  bigint not null check (amount_rials >= 0),
  basis         text not null check (basis in ('USAGE', 'AREA')),
  share_basis_points integer not null default 0,
  created_at    timestamptz not null default now(),
  constraint pk_shared_purchase_allocations primary key (user_id, allocation_id),
  constraint uq_shared_purchase_allocations_once unique (user_id, purchase_id, greenhouse_id)
);
create index if not exists idx_shared_alloc_user_purchase
  on public.shared_purchase_allocations (user_id, purchase_id);
create index if not exists idx_shared_alloc_user_greenhouse
  on public.shared_purchase_allocations (user_id, greenhouse_id);

alter table public.shared_purchase_allocations enable row level security;
revoke all on public.shared_purchase_allocations from anon, public;
drop policy if exists shared_alloc_owner_select on public.shared_purchase_allocations;
create policy shared_alloc_owner_select on public.shared_purchase_allocations
  for select to authenticated using (user_id = auth.uid());
drop policy if exists shared_alloc_owner_insert on public.shared_purchase_allocations;
create policy shared_alloc_owner_insert on public.shared_purchase_allocations
  for insert to authenticated with check (user_id = auth.uid());
drop policy if exists shared_alloc_owner_delete on public.shared_purchase_allocations;
create policy shared_alloc_owner_delete on public.shared_purchase_allocations
  for delete to authenticated using (user_id = auth.uid());
