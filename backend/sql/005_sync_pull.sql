-- GabNote · Etapa 18 · Bajada por cursor del servidor.
--
-- Cada fila lleva xid (id de la transacción que la escribió) y seq (número creciente). La bajada
-- entrega, en orden (xid, seq), solo filas de transacciones ya terminadas: xid menor que el xmin
-- de la foto actual (pg_snapshot_xmin), que garantiza que ninguna transacción anterior sigue
-- abierta. Así una transacción lenta nunca queda saltada: si todavía no termina, su xid queda
-- por encima de la marca y llega en una bajada posterior. Nada depende del reloj del dispositivo.
--
-- Una fila editada recibe xid y seq nuevos: vuelve a llegar con su último estado.
-- Lo borrado llega como lápida (DELETE).

do $$
declare t text;
begin
  foreach t in array array['notebook', 'page', 'element', 'tag', 'tombstone'] loop
    execute format('create index if not exists %I on %I (user_id, xid, seq)', t || '_user_xid_seq', t);
  end loop;
end $$;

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
    select 'NOTEBOOK' as k, x.xid, x.seq, to_jsonb(x) - 'user_id' - 'xid' - 'seq' as b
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
