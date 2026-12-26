-- Imitación mínima de Neon: roles de la Data API y auth.user_id() desde el JWT.
do $$ begin if not exists (select 1 from pg_roles where rolname = 'authenticated') then create role authenticated nologin; end if; end $$;
do $$ begin if not exists (select 1 from pg_roles where rolname = 'anonymous') then create role anonymous nologin; end if; end $$;
create schema auth;
create function auth.user_id() returns text language sql stable
  as $$ select nullif(current_setting('request.jwt.claims', true), '')::jsonb->>'sub' $$;
grant usage on schema auth to authenticated;
grant usage on schema public to authenticated;
create table schema_migrations (name text primary key, applied_at timestamptz not null default now());
