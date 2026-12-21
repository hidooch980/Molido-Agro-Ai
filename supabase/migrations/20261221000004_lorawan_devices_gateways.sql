-- Panther X2 / ChirpStack EU868 wave: LoRaWAN device registry + gateway
-- last-seen, mirroring server/sensor_api.py tables. Fail-closed RLS:
-- authenticated users only ever see their own rows; anon/public get nothing.
-- ChirpStack uplink ingestion itself runs on the self-hosted server
-- (default cloud stays limited and is labelled as such in the app).

create table if not exists public.greenhouse_sensor_devices (
  dev_eui       text primary key check (dev_eui ~ '^[0-9A-F]{16}$'),
  user_id       uuid not null references auth.users (id) on delete cascade,
  greenhouse_id text not null,
  sensor_id     text not null,
  decoder       text not null default 'AUTO'
                check (decoder in ('AUTO','DRAGINO_LHT65','CAYENNE_LPP','CHIRPSTACK_OBJECT')),
  name          text not null default '',
  created_at    timestamptz not null default now(),
  last_seen_at  timestamptz
);
create index if not exists idx_sensor_devices_user
  on public.greenhouse_sensor_devices (user_id, greenhouse_id);

create table if not exists public.greenhouse_gateways (
  gateway_eui  text not null check (gateway_eui ~ '^[0-9A-F]{16}$'),
  user_id      uuid not null references auth.users (id) on delete cascade,
  last_seen_at timestamptz not null default now(),
  rssi         double precision,
  snr          double precision,
  primary key (gateway_eui, user_id)
);

alter table public.greenhouse_sensor_devices enable row level security;
alter table public.greenhouse_gateways       enable row level security;

revoke all on table public.greenhouse_sensor_devices from anon, public;
revoke all on table public.greenhouse_gateways       from anon, public;

grant select, insert, update, delete on table public.greenhouse_sensor_devices to authenticated;
grant select                          on table public.greenhouse_gateways       to authenticated;
grant all on table public.greenhouse_sensor_devices to service_role;
grant all on table public.greenhouse_gateways       to service_role;

drop policy if exists greenhouse_sensor_devices_own on public.greenhouse_sensor_devices;
create policy greenhouse_sensor_devices_own on public.greenhouse_sensor_devices
  for all to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid());

drop policy if exists greenhouse_gateways_select_own on public.greenhouse_gateways;
create policy greenhouse_gateways_select_own on public.greenhouse_gateways
  for select to authenticated
  using (user_id = auth.uid());
