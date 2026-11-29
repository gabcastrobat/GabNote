-- La 003 no tuvo efecto: el esquema auth es de cloud_admin y no podemos dar USAGE sobre él.
-- Las políticas y los defaults guardan auth.user_id() ya resuelto (no necesitan USAGE), pero
-- plpgsql lo busca por nombre al correr. app_user_id() usa BEGIN ATOMIC: se resuelve al crearla,
-- así que el rol authenticated la puede llamar sin permisos extra y sin SECURITY DEFINER.
create or replace function public.app_user_id() returns text
language sql stable
begin atomic
  select auth.user_id();
end;

revoke all on function public.app_user_id() from public, anonymous;
grant execute on function public.app_user_id() to authenticated;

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
