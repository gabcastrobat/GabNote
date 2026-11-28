-- GabNote · Etapa 16 · Esquema de la nube.
-- La nube es un buzón: guarda la última versión de cada fila (por uid) y las lápidas.
-- Cada escritura recibe un número de secuencia del servidor (seq) y el id de su transacción
-- (xid). La bajada (Etapa 18) pide "seq > cursor" y solo entrega filas de transacciones ya
-- cerradas, así nunca se salta una fila escrita por una transacción lenta.
-- Todo con RLS: cada fila tiene user_id y solo su dueño la lee o escribe.

create sequence if not exists sync_seq;

-- Sella seq y xid en cada insert/update. SECURITY DEFINER: el rol de la app no necesita
-- permiso sobre la secuencia.
create or replace function stamp_sync() returns trigger
language plpgsql security definer set search_path = public, pg_catalog as $$
begin
  new.seq := nextval('public.sync_seq');
  new.xid := pg_current_xact_id();
  return new;
end $$;

create table notebook (
  uid         uuid primary key,
  user_id     text not null default auth.user_id(),
  title       text not null,
  cover_color integer not null,
  sort_order  integer not null,
  pdf_file    text,
  created_at  bigint not null,
  updated_at  bigint not null,
  seq         bigint not null default 0,
  xid         xid8
);

create table page (
  uid          uuid primary key,
  user_id      text not null default auth.user_id(),
  notebook_uid uuid not null,
  position     double precision not null,
  width_pt     real not null,
  height_pt    real not null,
  template_id  text,
  pdf_page     integer,
  updated_at   bigint not null,
  seq          bigint not null default 0,
  xid          xid8
);

-- Los elementos son inmutables: existen o fueron borrados. El detalle propio de cada tipo va
-- en data (jsonb); los puntos del trazo (proto de androidx.ink comprimido) en inputs.
create table element (
  uid          uuid primary key,
  user_id      text not null default auth.user_id(),
  notebook_uid uuid not null,
  page_uid     uuid not null,
  type         text not null,
  z_index      integer not null,
  "left"       real not null,
  top          real not null,
  "right"      real not null,
  bottom       real not null,
  created_at   bigint not null,
  data         jsonb not null default '{}'::jsonb,
  inputs       bytea,
  seq          bigint not null default 0,
  xid          xid8
);

create table tag (
  uid          uuid primary key,
  user_id      text not null default auth.user_id(),
  notebook_uid uuid not null,
  page_uid     uuid not null,
  name         text not null,
  "left"       real not null,
  top          real not null,
  "right"      real not null,
  bottom       real not null,
  thumb_file   text,
  created_at   bigint not null,
  seq          bigint not null default 0,
  xid          xid8
);

create table tombstone (
  uid        uuid primary key,
  user_id    text not null default auth.user_id(),
  kind       text not null check (kind in ('NOTEBOOK', 'PAGE', 'ELEMENT', 'TAG')),
  deleted_at bigint not null,
  seq        bigint not null default 0,
  xid        xid8
);

do $$
declare t text;
begin
  foreach t in array array['notebook', 'page', 'element', 'tag', 'tombstone'] loop
    execute format('create trigger %I before insert or update on %I for each row execute function stamp_sync()', t || '_stamp', t);
    execute format('create index %I on %I (user_id, seq)', t || '_user_seq', t);
    execute format('alter table %I enable row level security', t);
    execute format('alter table %I force row level security', t);
    execute format('create policy owner on %I for all to authenticated using (user_id = auth.user_id()) with check (user_id = auth.user_id())', t);
    execute format('revoke all on %I from public, anonymous', t);
    execute format('grant select, insert, update, delete on %I to authenticated', t);
  end loop;
end $$;

create index page_notebook on page (notebook_uid);
create index element_notebook on element (notebook_uid);
create index element_page on element (page_uid);
create index tag_notebook on tag (notebook_uid);

-- ---- Subida en lotes ----------------------------------------------------------------------
-- Un lote entero en una transacción (todo o nada) y en una sola petición, para cuidar la cuota.
-- Idempotente: repetir el mismo lote no cambia nada (ni siquiera seq: solo se actualiza una fila
-- si algo cambió). Borrar un cuaderno gana: lo que llegue para un cuaderno con lápida se ignora.
-- Formato: {"notebooks":[...], "pages":[...], "elements":[...], "tags":[...], "deletes":[...]}
-- con las columnas de cada tabla; en elements, inputs va como inputs_b64 (base64).
create or replace function sync_push(changes jsonb) returns jsonb
language plpgsql security invoker set search_path = public, pg_catalog as $$
declare
  me text := auth.user_id();
  skipped uuid[] := '{}';
  n_up integer := 0;
  c integer;
begin
  if me is null then
    raise exception 'sin sesión' using errcode = '28000';
  end if;

  -- 1) Borrados: lápida (una sola vez) y fuera la fila. Un cuaderno se lleva todo su contenido.
  insert into tombstone (uid, kind, deleted_at)
  select d.uid, d.kind, d.deleted_at
  from jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text, deleted_at bigint)
  on conflict (uid) do nothing;

  delete from element e using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'ELEMENT' and e.uid = d.uid) or (d.kind = 'NOTEBOOK' and e.notebook_uid = d.uid)
       or (d.kind = 'PAGE' and e.page_uid = d.uid);
  delete from tag t using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'TAG' and t.uid = d.uid) or (d.kind = 'NOTEBOOK' and t.notebook_uid = d.uid)
       or (d.kind = 'PAGE' and t.page_uid = d.uid);
  delete from page p using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'PAGE' and p.uid = d.uid) or (d.kind = 'NOTEBOOK' and p.notebook_uid = d.uid);
  delete from notebook nb using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where d.kind = 'NOTEBOOK' and nb.uid = d.uid;

  -- Lo que pertenece a algo con lápida no se guarda (se informa en "skipped").

  -- 2) Cuadernos (título, color, etc.: gana el updated_at más reciente).
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'notebooks', '[]')) as x(
      uid uuid, title text, cover_color integer, sort_order integer, pdf_file text,
      created_at bigint, updated_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone)
  ), ins as (
    insert into notebook (uid, title, cover_color, sort_order, pdf_file, created_at, updated_at)
    select uid, title, cover_color, sort_order, pdf_file, created_at, updated_at from ok
    on conflict (uid) do update set
      title = excluded.title, cover_color = excluded.cover_color, sort_order = excluded.sort_order,
      pdf_file = excluded.pdf_file, created_at = excluded.created_at, updated_at = excluded.updated_at
    where notebook.updated_at < excluded.updated_at
       or (notebook.updated_at = excluded.updated_at
           and (notebook.title, notebook.cover_color, notebook.sort_order, notebook.pdf_file)
               is distinct from (excluded.title, excluded.cover_color, excluded.sort_order, excluded.pdf_file))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'notebooks', '[]')) as x(uid uuid)
                               where uid in (select uid from tombstone));

  -- 3) Hojas.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'pages', '[]')) as x(
      uid uuid, notebook_uid uuid, position double precision, width_pt real, height_pt real,
      template_id text, pdf_page integer, updated_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
  ), ins as (
    insert into page (uid, notebook_uid, position, width_pt, height_pt, template_id, pdf_page, updated_at)
    select uid, notebook_uid, position, width_pt, height_pt, template_id, pdf_page, updated_at from ok
    on conflict (uid) do update set
      notebook_uid = excluded.notebook_uid, position = excluded.position, width_pt = excluded.width_pt,
      height_pt = excluded.height_pt, template_id = excluded.template_id, pdf_page = excluded.pdf_page,
      updated_at = excluded.updated_at
    where page.updated_at < excluded.updated_at
       or (page.updated_at = excluded.updated_at
           and (page.position, page.template_id, page.pdf_page)
               is distinct from (excluded.position, excluded.template_id, excluded.pdf_page))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'pages', '[]')) as x(uid uuid, notebook_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone));

  -- 4) Elementos: inmutables, así que si ya existe no se toca.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'elements', '[]')) as x(
      uid uuid, notebook_uid uuid, page_uid uuid, type text, z_index integer, "left" real, top real,
      "right" real, bottom real, created_at bigint, data jsonb, inputs_b64 text)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
      and page_uid not in (select uid from tombstone)
  ), ins as (
    insert into element (uid, notebook_uid, page_uid, type, z_index, "left", top, "right", bottom, created_at, data, inputs)
    select uid, notebook_uid, page_uid, type, z_index, "left", top, "right", bottom, created_at,
           coalesce(data, '{}'::jsonb), decode(inputs_b64, 'base64')
    from ok
    on conflict (uid) do nothing
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'elements', '[]')) as x(uid uuid, notebook_uid uuid, page_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone)
                                  or page_uid in (select uid from tombstone));

  -- 5) Etiquetas: también se crean y se borran, nunca se editan.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'tags', '[]')) as x(
      uid uuid, notebook_uid uuid, page_uid uuid, name text, "left" real, top real, "right" real,
      bottom real, thumb_file text, created_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
      and page_uid not in (select uid from tombstone)
  ), ins as (
    insert into tag (uid, notebook_uid, page_uid, name, "left", top, "right", bottom, thumb_file, created_at)
    select uid, notebook_uid, page_uid, name, "left", top, "right", bottom, thumb_file, created_at from ok
    on conflict (uid) do nothing
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'tags', '[]')) as x(uid uuid, notebook_uid uuid, page_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone)
                                  or page_uid in (select uid from tombstone));

  return jsonb_build_object('written', n_up, 'skipped', to_jsonb(skipped));
end $$;

revoke all on function sync_push(jsonb) from public, anonymous;
grant execute on function sync_push(jsonb) to authenticated;
