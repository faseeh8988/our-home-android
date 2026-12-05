-- Our Home shared-family database. Run once in Supabase Dashboard > SQL Editor.
-- Only use a publishable/anon key in the APK. NEVER use service_role.

create table if not exists public.households (
 id uuid primary key default gen_random_uuid(),
 name text not null check (char_length(name) between 1 and 80),
 owner_id uuid not null references auth.users(id) on delete restrict,
 created_at timestamptz not null default now()
);
create table if not exists public.household_members (
 household_id uuid not null references public.households(id) on delete cascade,
 user_id uuid not null references auth.users(id) on delete cascade,
 display_name text not null check (char_length(display_name) between 1 and 60),
 role text not null default 'member' check (role in ('owner','admin','member','viewer')),
 joined_at timestamptz not null default now(),
 primary key (household_id,user_id)
);
create unique index if not exists household_members_one_household_per_user on public.household_members(user_id);

create table if not exists public.household_invites (
 id uuid primary key default gen_random_uuid(),
 household_id uuid not null references public.households(id) on delete cascade,
 invite_code text not null unique,
 role text not null default 'member' check (role in ('admin','member','viewer')),
 created_by uuid not null references auth.users(id),
 created_at timestamptz not null default now(),
 expires_at timestamptz not null default (now()+interval '7 days'),
 used_by uuid references auth.users(id), used_at timestamptz
);
create table if not exists public.household_entries (
 id uuid primary key default gen_random_uuid(),
 household_id uuid not null references public.households(id) on delete cascade,
 entry_id text not null,
 category text not null check (category in ('grocery','milk','fuel','shopping','other')),
 title text not null,
 amount numeric(14,2) not null default 0 check (amount>=0),
 items jsonb not null default '[]'::jsonb,
 entry_date date not null,
 member_name text not null,
 meta jsonb not null default '{}'::jsonb,
 created_by uuid not null references auth.users(id),
 created_at timestamptz not null default now(),
 updated_at timestamptz not null default now(),
 deleted boolean not null default false,
 unique(household_id,entry_id)
);
create table if not exists public.household_audit (
 id uuid primary key default gen_random_uuid(),
 household_id uuid not null references public.households(id) on delete cascade,
 audit_id text not null,
 action text not null check (action in ('added','edited','deleted')),
 entry_title text not null, category text not null, by_name text not null,
 actor_id uuid not null references auth.users(id), at timestamptz not null default now(),
 unique(household_id,audit_id)
);
create table if not exists public.household_settings (
 household_id uuid primary key references public.households(id) on delete cascade,
 settings jsonb not null default '{}'::jsonb,
 updated_by uuid not null references auth.users(id), updated_at timestamptz not null default now()
);
create index if not exists household_entries_by_date on public.household_entries(household_id,entry_date desc) where deleted=false;
create index if not exists household_audit_by_date on public.household_audit(household_id,at desc);

-- Derive visible actor names from authenticated membership records instead of trusting client text.
create or replace function public.set_entry_member_name_from_membership()
returns trigger language plpgsql security definer set search_path=public
as $$ declare v_name text; begin
 select display_name into v_name from public.household_members
 where household_id=new.household_id and user_id=new.created_by;
 if v_name is null then raise exception 'Entry creator is not a member of this household'; end if;
 new.member_name:=v_name;
 return new;
end $$;
drop trigger if exists household_entries_set_member_name on public.household_entries;
create trigger household_entries_set_member_name
before insert or update of household_id,created_by on public.household_entries
for each row execute function public.set_entry_member_name_from_membership();

create or replace function public.set_audit_name_from_membership()
returns trigger language plpgsql security definer set search_path=public
as $$ declare v_name text; begin
 select display_name into v_name from public.household_members
 where household_id=new.household_id and user_id=new.actor_id;
 if v_name is null then raise exception 'Audit actor is not a member of this household'; end if;
 new.by_name:=v_name;
 return new;
end $$;
drop trigger if exists household_audit_set_actor_name on public.household_audit;
create trigger household_audit_set_actor_name
before insert or update of household_id,actor_id on public.household_audit
for each row execute function public.set_audit_name_from_membership();

create or replace function public.is_household_member(p_household_id uuid)
returns boolean language sql stable security definer set search_path=public
as $$ select exists(select 1 from public.household_members m where m.household_id=p_household_id and m.user_id=auth.uid()); $$;
create or replace function public.household_role(p_household_id uuid)
returns text language sql stable security definer set search_path=public
as $$ select m.role from public.household_members m where m.household_id=p_household_id and m.user_id=auth.uid() limit 1; $$;

create or replace function public.create_household(p_household_name text,p_display_name text)
returns uuid language plpgsql security definer set search_path=public
as $$ declare v_id uuid; begin
 if auth.uid() is null then raise exception 'Sign in first'; end if;
 if exists(select 1 from public.household_members where user_id=auth.uid()) then raise exception 'Account already belongs to a household'; end if;
 insert into public.households(name,owner_id) values(left(coalesce(nullif(trim(p_household_name),''),'Our Home'),80),auth.uid()) returning id into v_id;
 insert into public.household_members(household_id,user_id,display_name,role) values(v_id,auth.uid(),left(coalesce(nullif(trim(p_display_name),''),'Owner'),60),'owner');
 insert into public.household_settings(household_id,settings,updated_by) values(v_id,jsonb_build_object('household',coalesce(nullif(trim(p_household_name),''),'Our Home'),'budget',0,'milkRate',250,'fuelRate',280,'easyMode',true),auth.uid());
 return v_id; end $$;

create or replace function public.create_join_code(p_role text default 'member')
returns text language plpgsql security definer set search_path=public
as $$ declare v_hid uuid; v_code text; begin
 select household_id into v_hid from public.household_members where user_id=auth.uid() and role in ('owner','admin') limit 1;
 if v_hid is null then raise exception 'Only an owner or admin can create invites'; end if;
 if p_role not in ('admin','member','viewer') then raise exception 'Invalid role'; end if;
 if p_role='admin' and not exists(select 1 from public.household_members where household_id=v_hid and user_id=auth.uid() and role='owner') then raise exception 'Only the household owner can invite an admin'; end if;
 v_code:=upper(substr(replace(gen_random_uuid()::text,'-',''),1,10));
 insert into public.household_invites(household_id,invite_code,role,created_by) values(v_hid,v_code,p_role,auth.uid());
 return v_code; end $$;

create or replace function public.join_household(p_code text,p_display_name text)
returns uuid language plpgsql security definer set search_path=public
as $$ declare v_inv public.household_invites%rowtype; begin
 if auth.uid() is null then raise exception 'Sign in first'; end if;
 if exists(select 1 from public.household_members where user_id=auth.uid()) then raise exception 'Account already belongs to a household'; end if;
 select * into v_inv from public.household_invites where invite_code=upper(trim(p_code)) and used_at is null and expires_at>now() for update;
 if not found then raise exception 'Invite code invalid, expired, or already used'; end if;
 insert into public.household_members(household_id,user_id,display_name,role) values(v_inv.household_id,auth.uid(),left(coalesce(nullif(trim(p_display_name),''),'Family member'),60),v_inv.role);
 update public.household_invites set used_by=auth.uid(),used_at=now() where id=v_inv.id;
 return v_inv.household_id; end $$;

alter table public.households enable row level security;
alter table public.household_members enable row level security;
alter table public.household_invites enable row level security;
alter table public.household_entries enable row level security;
alter table public.household_audit enable row level security;
alter table public.household_settings enable row level security;

drop policy if exists household_read on public.households;
create policy household_read on public.households for select to authenticated using(public.is_household_member(id));
drop policy if exists members_read on public.household_members;
create policy members_read on public.household_members for select to authenticated using(public.is_household_member(household_id));
drop policy if exists invites_read on public.household_invites;
create policy invites_read on public.household_invites for select to authenticated using(public.household_role(household_id) in ('owner','admin'));
drop policy if exists entries_read on public.household_entries;
create policy entries_read on public.household_entries for select to authenticated using(public.is_household_member(household_id));
drop policy if exists entries_insert on public.household_entries;
create policy entries_insert on public.household_entries for insert to authenticated with check(public.household_role(household_id) in ('owner','admin','member') and created_by=auth.uid());
drop policy if exists entries_update on public.household_entries;
create policy entries_update on public.household_entries for update to authenticated using(public.household_role(household_id) in ('owner','admin') or (public.household_role(household_id)='member' and created_by=auth.uid())) with check(public.household_role(household_id) in ('owner','admin') or (public.household_role(household_id)='member' and created_by=auth.uid()));
drop policy if exists audit_read on public.household_audit;
create policy audit_read on public.household_audit for select to authenticated using(public.is_household_member(household_id));
drop policy if exists audit_insert on public.household_audit;
create policy audit_insert on public.household_audit for insert to authenticated with check(public.household_role(household_id) in ('owner','admin','member') and actor_id=auth.uid());
drop policy if exists settings_read on public.household_settings;
create policy settings_read on public.household_settings for select to authenticated using(public.is_household_member(household_id));
drop policy if exists settings_insert on public.household_settings;
create policy settings_insert on public.household_settings for insert to authenticated with check(public.household_role(household_id) in ('owner','admin','member') and updated_by=auth.uid());
drop policy if exists settings_update on public.household_settings;
create policy settings_update on public.household_settings for update to authenticated using(public.household_role(household_id) in ('owner','admin','member')) with check(public.household_role(household_id) in ('owner','admin','member') and updated_by=auth.uid());

grant usage on schema public to authenticated;
grant select on public.households,public.household_members,public.household_invites,public.household_entries,public.household_audit,public.household_settings to authenticated;
grant insert,update on public.household_entries to authenticated;
grant insert on public.household_audit to authenticated;
grant insert,update on public.household_settings to authenticated;
revoke all on function public.set_entry_member_name_from_membership(),public.set_audit_name_from_membership() from public, anon, authenticated;
revoke all on function public.create_household(text,text),public.create_join_code(text),public.join_household(text,text),public.is_household_member(uuid),public.household_role(uuid) from public, anon;
grant execute on function public.create_household(text,text),public.create_join_code(text),public.join_household(text,text),public.is_household_member(uuid),public.household_role(uuid) to authenticated;

do $$ begin
 if not exists(select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='household_entries') then alter publication supabase_realtime add table public.household_entries; end if;
 if not exists(select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='household_audit') then alter publication supabase_realtime add table public.household_audit; end if;
 if not exists(select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='household_settings') then alter publication supabase_realtime add table public.household_settings; end if;
 if not exists(select 1 from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='household_members') then alter publication supabase_realtime add table public.household_members; end if;
end $$;
