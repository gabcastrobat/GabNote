-- GabNote · Etapa 39 · Texto de las hojas en la nube (para SyntaxStudy).
--
-- Solo agrega. La tablet ya lee cada hoja con ML Kit (Etapa 25b) y guarda el texto en la tabla
-- local page_text (escritura a mano + cuadros de texto). Aquí se guarda una copia de ese texto
-- para que otra app del mismo dueño (SyntaxStudy) arme sesiones de estudio con sus cuadernos.
--
-- - No pasa por sync_push ni sync_pull: la sincronización entre dispositivos no cambia y cada
--   tablet sigue leyendo sus propias hojas. Esta tabla es de un solo sentido: la tablet sube.
-- - Mismo RLS que el resto: cada fila es de su dueño.
-- - Si una hoja o un cuaderno se borra, su texto deja de verse (las lecturas cruzan con page) y
--   se limpia en la siguiente subida.

create table page_text (
  page_uid     uuid primary key,
  user_id      text not null default auth.user_id(),
  notebook_uid uuid not null,
  text         text not null,
  updated_at   bigint not null,
  seq          bigint not null default 0,
  xid          xid8
);

create trigger page_text_stamp before insert or update on page_text for each row execute function stamp_sync();
create index page_text_user_seq on page_text (user_id, seq);
create index page_text_notebook on page_text (notebook_uid);
alter table page_text enable row level security;
alter table page_text force row level security;
create policy owner on page_text for all to authenticated using (user_id = auth.user_id()) with check (user_id = auth.user_id());
revoke all on page_text from public, anonymous;
grant select, insert, update, delete on page_text to authenticated;

-- ---- Subida (desde la tablet) ---------------------------------------------------------------

-- Qué tiene la nube: {page_uid: updated_at}. La tablet sube solo lo que no coincide, así no hace
-- falta guardar nada nuevo en la base local.
create or replace function page_text_state() returns jsonb
language sql stable security invoker set search_path = public, pg_catalog as $$
  select coalesce(jsonb_object_agg(page_uid, updated_at), '{}'::jsonb) from page_text
$$;

-- Lote de textos: [{page_uid, notebook_uid, text, updated_at}]. Idempotente. Solo guarda el
-- texto de hojas que ya están en la nube (las que faltan llegan en una subida posterior) y gana
-- el updated_at más reciente. De paso borra el texto de hojas que ya no existen.
create or replace function page_text_push(rows jsonb) returns jsonb
language plpgsql security invoker set search_path = public, pg_catalog as $$
declare
  me text := public.app_user_id();
  n_up integer := 0;
  n_gone integer := 0;
begin
  if me is null then
    raise exception 'sin sesión' using errcode = '28000';
  end if;

  with src as (
    select * from jsonb_to_recordset(coalesce(rows, '[]')) as x(
      page_uid uuid, notebook_uid uuid, text text, updated_at bigint)
  ), ok as (
    select s.* from src s where exists (select 1 from page p where p.uid = s.page_uid)
  ), ins as (
    insert into page_text (page_uid, notebook_uid, text, updated_at)
    select page_uid, notebook_uid, coalesce(text, ''), updated_at from ok
    on conflict (page_uid) do update set
      notebook_uid = excluded.notebook_uid, text = excluded.text, updated_at = excluded.updated_at
    where page_text.updated_at < excluded.updated_at
       or (page_text.updated_at = excluded.updated_at
           and (page_text.text, page_text.notebook_uid) is distinct from (excluded.text, excluded.notebook_uid))
    returning 1
  )
  select count(*) into n_up from ins;

  delete from page_text t where not exists (select 1 from page p where p.uid = t.page_uid);
  get diagnostics n_gone = row_count;

  return jsonb_build_object('written', n_up, 'removed', n_gone);
end $$;

-- ---- Lectura (desde SyntaxStudy) ------------------------------------------------------------

-- Los cuadernos con su carpeta y cuántas hojas tienen texto ya leído.
create or replace function study_notebooks() returns jsonb
language sql stable security invoker set search_path = public, pg_catalog as $$
  select coalesce(jsonb_agg(x order by x->>'folder' nulls first, (x->>'sort_order')::int, x->>'title'), '[]'::jsonb)
  from (
    select jsonb_build_object(
      'uid', n.uid,
      'title', n.title,
      'cover_color', n.cover_color,
      'sort_order', n.sort_order,
      'folder', f.name,
      'favorite', n.favorite,
      'updated_at', n.updated_at,
      'pages', (select count(*) from page p where p.notebook_uid = n.uid),
      'pages_with_text', (
        select count(*) from page_text t join page p on p.uid = t.page_uid
        where t.notebook_uid = n.uid and length(btrim(t.text)) > 0),
      'text_updated_at', (
        select max(t.updated_at) from page_text t join page p on p.uid = t.page_uid
        where t.notebook_uid = n.uid)
    ) as x
    from notebook n left join folder f on f.uid = n.folder_uid
  ) s
$$;

-- El texto de un cuaderno, hoja por hoja, con el mismo número de hoja que muestra GabNote.
create or replace function study_notebook_text(nb uuid) returns jsonb
language sql stable security invoker set search_path = public, pg_catalog as $$
  select coalesce(jsonb_agg(jsonb_build_object(
      'page_uid', p.uid, 'number', p.rn, 'text', t.text, 'updated_at', t.updated_at) order by p.rn), '[]'::jsonb)
  from (select uid, row_number() over (order by position, uid) as rn from page where notebook_uid = nb) p
  join page_text t on t.page_uid = p.uid
  where length(btrim(t.text)) > 0
$$;

do $$
declare f text;
begin
  foreach f in array array['page_text_state()', 'page_text_push(jsonb)', 'study_notebooks()', 'study_notebook_text(uuid)'] loop
    execute format('revoke all on function %s from public, anonymous', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
end $$;
