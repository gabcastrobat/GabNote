-- GabNote · Etapa 30a · Grabar audio.
--
-- Solo agrega: la tabla recording (grabaciones de un cuaderno: el archivo .m4a va al bucket con
-- el tipo "recordings") y el tipo RECORDING en las lápidas. Las grabaciones no se editan: se
-- crean y se borran. Borrar un cuaderno se lleva sus grabaciones.

create table recording (
  uid          uuid primary key,
  user_id      text not null default auth.user_id(),
  notebook_uid uuid not null,
  file         text not null,
  duration_ms  bigint not null,
  created_at   bigint not null,
  seq          bigint not null default 0,
  xid          xid8
);

create trigger recording_stamp before insert or update on recording for each row execute function stamp_sync();
create index recording_user_seq on recording (user_id, seq);
create index recording_user_xid_seq on recording (user_id, xid, seq);
create index recording_notebook on recording (notebook_uid);
alter table recording enable row level security;
alter table recording force row level security;
create policy owner on recording for all to authenticated using (user_id = auth.user_id()) with check (user_id = auth.user_id());
revoke all on recording from public, anonymous;
grant select, insert, update, delete on recording to authenticated;

alter table tombstone drop constraint tombstone_kind_check;
alter table tombstone add constraint tombstone_kind_check check (kind in ('NOTEBOOK', 'PAGE', 'ELEMENT', 'TAG', 'FOLDER', 'TEMPLATE', 'LINK', 'LAYER', 'RECORDING'));

-- ---- Subida: igual que en 010, más las grabaciones ------------------------------------------
create or replace function sync_push(changes jsonb) returns jsonb
language plpgsql security invoker set search_path = public, pg_catalog as $$
declare
  me text := public.app_user_id();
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
  delete from recording rc using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'RECORDING' and rc.uid = d.uid) or (d.kind = 'NOTEBOOK' and rc.notebook_uid = d.uid);
  delete from layer ly using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'LAYER' and ly.uid = d.uid) or (d.kind = 'NOTEBOOK' and ly.notebook_uid = d.uid)
       or (d.kind = 'PAGE' and ly.page_uid = d.uid);
  delete from link l using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'LINK' and l.uid = d.uid) or (d.kind = 'NOTEBOOK' and l.notebook_uid = d.uid)
       or (d.kind = 'PAGE' and l.page_uid = d.uid);
  delete from tag t using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'TAG' and t.uid = d.uid) or (d.kind = 'NOTEBOOK' and t.notebook_uid = d.uid)
       or (d.kind = 'PAGE' and t.page_uid = d.uid);
  delete from page p using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where (d.kind = 'PAGE' and p.uid = d.uid) or (d.kind = 'NOTEBOOK' and p.notebook_uid = d.uid);
  delete from notebook nb using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where d.kind = 'NOTEBOOK' and nb.uid = d.uid;
  delete from folder f using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where d.kind = 'FOLDER' and f.uid = d.uid;
  delete from template tp using jsonb_to_recordset(coalesce(changes->'deletes', '[]')) as d(uid uuid, kind text)
    where d.kind = 'TEMPLATE' and tp.uid = d.uid;

  -- 1b) Plantillas propias (Etapa 26): nombre y archivo; gana el updated_at más reciente.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'templates', '[]')) as x(
      uid uuid, name text, file text, width integer, height integer, created_at bigint, updated_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone)
  ), ins as (
    insert into template (uid, name, file, width, height, created_at, updated_at)
    select uid, name, file, width, height, created_at, updated_at from ok
    on conflict (uid) do update set
      name = excluded.name, file = excluded.file, width = excluded.width, height = excluded.height,
      created_at = excluded.created_at, updated_at = excluded.updated_at
    where template.updated_at < excluded.updated_at
       or (template.updated_at = excluded.updated_at
           and (template.name, template.file) is distinct from (excluded.name, excluded.file))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'templates', '[]')) as x(uid uuid)
                               where uid in (select uid from tombstone));

  -- 2) Carpetas (nombre y color: gana el updated_at más reciente).
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'folders', '[]')) as x(
      uid uuid, name text, color integer, sort_order integer, created_at bigint, updated_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone)
  ), ins as (
    insert into folder (uid, name, color, sort_order, created_at, updated_at)
    select uid, name, color, sort_order, created_at, updated_at from ok
    on conflict (uid) do update set
      name = excluded.name, color = excluded.color, sort_order = excluded.sort_order,
      created_at = excluded.created_at, updated_at = excluded.updated_at
    where folder.updated_at < excluded.updated_at
       or (folder.updated_at = excluded.updated_at
           and (folder.name, folder.color, folder.sort_order)
               is distinct from (excluded.name, excluded.color, excluded.sort_order))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'folders', '[]')) as x(uid uuid)
                               where uid in (select uid from tombstone));

  -- 3) Cuadernos (título, color, carpeta, favorito: gana el updated_at más reciente).
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'notebooks', '[]')) as x(
      uid uuid, title text, cover_color integer, sort_order integer, pdf_file text,
      created_at bigint, updated_at bigint, folder_uid uuid, favorite boolean, continuous boolean)
  ), ok as (
    select * from src where uid not in (select uid from tombstone)
  ), ins as (
    insert into notebook (uid, title, cover_color, sort_order, pdf_file, created_at, updated_at, folder_uid, favorite, continuous)
    select uid, title, cover_color, sort_order, pdf_file, created_at, updated_at, folder_uid, coalesce(favorite, false),
           coalesce(continuous, false) from ok
    on conflict (uid) do update set
      title = excluded.title, cover_color = excluded.cover_color, sort_order = excluded.sort_order,
      pdf_file = excluded.pdf_file, created_at = excluded.created_at, updated_at = excluded.updated_at,
      folder_uid = excluded.folder_uid, favorite = excluded.favorite, continuous = excluded.continuous
    where notebook.updated_at < excluded.updated_at
       or (notebook.updated_at = excluded.updated_at
           and (notebook.title, notebook.cover_color, notebook.sort_order, notebook.pdf_file, notebook.folder_uid, notebook.favorite, notebook.continuous)
               is distinct from (excluded.title, excluded.cover_color, excluded.sort_order, excluded.pdf_file, excluded.folder_uid, excluded.favorite, excluded.continuous))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'notebooks', '[]')) as x(uid uuid)
                               where uid in (select uid from tombstone));

  -- 4) Hojas.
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
           and (page.position, page.template_id, page.pdf_page, page.height_pt)
               is distinct from (excluded.position, excluded.template_id, excluded.pdf_page, excluded.height_pt))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'pages', '[]')) as x(uid uuid, notebook_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone));

  -- 5) Elementos: inmutables, así que si ya existe no se toca.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'elements', '[]')) as x(
      uid uuid, notebook_uid uuid, page_uid uuid, type text, z_index integer, "left" real, top real,
      "right" real, bottom real, created_at bigint, data jsonb, inputs_b64 text, layer_uid uuid)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
      and page_uid not in (select uid from tombstone)
  ), ins as (
    insert into element (uid, notebook_uid, page_uid, type, z_index, "left", top, "right", bottom, created_at, data, inputs, layer_uid)
    select uid, notebook_uid, page_uid, type, z_index, "left", top, "right", bottom, created_at,
           coalesce(data, '{}'::jsonb), decode(inputs_b64, 'base64'), layer_uid
    from ok
    on conflict (uid) do nothing
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'elements', '[]')) as x(uid uuid, notebook_uid uuid, page_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone)
                                  or page_uid in (select uid from tombstone));

  -- 6) Etiquetas: también se crean y se borran, nunca se editan.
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

  -- 6b) Capas (Etapa 29a): nombre, orden, visible y bloqueada; gana el updated_at más reciente.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'layers', '[]')) as x(
      uid uuid, notebook_uid uuid, page_uid uuid, name text, sort_order integer, visible boolean, locked boolean,
      created_at bigint, updated_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
      and page_uid not in (select uid from tombstone)
  ), ins as (
    insert into layer (uid, notebook_uid, page_uid, name, sort_order, visible, locked, created_at, updated_at)
    select uid, notebook_uid, page_uid, name, sort_order, coalesce(visible, true), coalesce(locked, false), created_at, updated_at from ok
    on conflict (uid) do update set
      name = excluded.name, sort_order = excluded.sort_order, visible = excluded.visible, locked = excluded.locked,
      updated_at = excluded.updated_at
    where layer.updated_at < excluded.updated_at
       or (layer.updated_at = excluded.updated_at
           and (layer.name, layer.sort_order, layer.visible, layer.locked)
               is distinct from (excluded.name, excluded.sort_order, excluded.visible, excluded.locked))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'layers', '[]')) as x(uid uuid, notebook_uid uuid, page_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone)
                                  or page_uid in (select uid from tombstone));

  -- 7) Enlaces (Etapa 28): una zona de la hoja que lleva a otra hoja, a otro cuaderno o a una web.
  -- Se pueden editar: gana el updated_at más reciente.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'links', '[]')) as x(
      uid uuid, notebook_uid uuid, page_uid uuid, "left" real, top real, "right" real, bottom real,
      type text, target text, created_at bigint, updated_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
      and page_uid not in (select uid from tombstone)
  ), ins as (
    insert into link (uid, notebook_uid, page_uid, "left", top, "right", bottom, type, target, created_at, updated_at)
    select uid, notebook_uid, page_uid, "left", top, "right", bottom, type, target, created_at, updated_at from ok
    on conflict (uid) do update set
      "left" = excluded."left", top = excluded.top, "right" = excluded."right", bottom = excluded.bottom,
      type = excluded.type, target = excluded.target, updated_at = excluded.updated_at
    where link.updated_at < excluded.updated_at
       or (link.updated_at = excluded.updated_at
           and (link.type, link.target, link."left", link.top) is distinct from (excluded.type, excluded.target, excluded."left", excluded.top))
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'links', '[]')) as x(uid uuid, notebook_uid uuid, page_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone)
                                  or page_uid in (select uid from tombstone));

  -- 8) Grabaciones (Etapa 30a): se crean y se borran, nunca se editan. El audio va al bucket.
  with src as (
    select * from jsonb_to_recordset(coalesce(changes->'recordings', '[]')) as x(
      uid uuid, notebook_uid uuid, file text, duration_ms bigint, created_at bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
  ), ins as (
    insert into recording (uid, notebook_uid, file, duration_ms, created_at)
    select uid, notebook_uid, file, duration_ms, created_at from ok
    on conflict (uid) do nothing
    returning 1
  )
  select count(*) into c from ins;
  n_up := n_up + c;
  skipped := skipped || array(select uid from jsonb_to_recordset(coalesce(changes->'recordings', '[]')) as x(uid uuid, notebook_uid uuid)
                               where uid in (select uid from tombstone) or notebook_uid in (select uid from tombstone));

  return jsonb_build_object('written', n_up, 'skipped', to_jsonb(skipped));
end $$;

revoke all on function sync_push(jsonb) from public, anonymous;
grant execute on function sync_push(jsonb) to authenticated;

-- ---- Bajada: igual que en 010, más las grabaciones -------------------------------------------
create or replace function sync_pull(cursor_xid text, cursor_seq bigint, lim integer default 500)
returns jsonb
language plpgsql stable security invoker set search_path = public, pg_catalog as $$
declare
  me text := public.app_user_id();
  mark xid8 := pg_snapshot_xmin(pg_current_snapshot());
  cx xid8 := coalesce(nullif(cursor_xid, ''), '0')::xid8;
  cs bigint := coalesce(cursor_seq, 0);
  n integer := least(greatest(coalesce(lim, 500), 1), 1000);
  result jsonb;
begin
  if me is null then
    raise exception 'sin sesión' using errcode = '28000';
  end if;

  with changes as (
    select 'TEMPLATE' as k, x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq' as b
      from template x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'FOLDER', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from folder x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'NOTEBOOK', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from notebook x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'PAGE', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from page x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'ELEMENT', x.xid, x.seq,
           (to_jsonb(x) - 'user_id' - 'xid' - 'seq' - 'inputs')
             || jsonb_build_object('inputs_b64', translate(encode(x.inputs, 'base64'), E'\n', ''))
      from element x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'TAG', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from tag x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'LINK', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from link x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'LAYER', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from layer x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'RECORDING', x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq'
      from recording x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
    union all
    select 'DELETE', x.xid, x.seq, jsonb_build_object('uid', x.uid, 'kind', x.kind, 'deleted_at', x.deleted_at)
      from tombstone x where (x.xid, x.seq) > (cx, cs) and x.xid < mark
  ), chunk as (
    select * from changes order by xid, seq limit n + 1
  ), shown as (
    select * from chunk order by xid, seq limit n
  ), last as (
    select xid, seq from shown order by xid desc, seq desc limit 1
  )
  select jsonb_build_object(
    'items', coalesce((select jsonb_agg(jsonb_build_object('k', k, 'b', b) order by xid, seq) from shown), '[]'::jsonb),
    'cursor_xid', coalesce((select xid::text from last), cx::text),
    'cursor_seq', coalesce((select seq from last), cs),
    'has_more', (select count(*) from chunk) > n
  ) into result;
  return result;
end $$;

revoke all on function sync_pull(text, bigint, integer) from public, anonymous;
grant execute on function sync_pull(text, bigint, integer) to authenticated;
