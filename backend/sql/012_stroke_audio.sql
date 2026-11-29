-- GabNote · Etapa 30b · Trazos sincronizados con el audio.
--
-- Solo agrega a element el momento de la grabación en que se hizo cada trazo: audio_uid (uid de
-- la grabación) y audio_ms (milisegundos desde que empezó). Null en todo lo de antes y en lo que
-- se escribió sin grabar. La bajada no cambia: to_jsonb(element) ya trae las columnas nuevas.

alter table element add column audio_uid uuid;
alter table element add column audio_ms bigint;

-- ---- Subida: igual que en 011, más el momento de la grabación de cada trazo -----------------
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
      "right" real, bottom real, created_at bigint, data jsonb, inputs_b64 text, layer_uid uuid,
      audio_uid uuid, audio_ms bigint)
  ), ok as (
    select * from src where uid not in (select uid from tombstone) and notebook_uid not in (select uid from tombstone)
      and page_uid not in (select uid from tombstone)
  ), ins as (
    insert into element (uid, notebook_uid, page_uid, type, z_index, "left", top, "right", bottom, created_at, data, inputs, layer_uid,
                         audio_uid, audio_ms)
    select uid, notebook_uid, page_uid, type, z_index, "left", top, "right", bottom, created_at,
           coalesce(data, '{}'::jsonb), decode(inputs_b64, 'base64'), layer_uid, audio_uid, audio_ms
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
