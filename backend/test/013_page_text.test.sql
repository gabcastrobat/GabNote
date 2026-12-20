-- Etapa 39: prueba de page_text con dos usuarios (ana y beto). Ver backend/README.md.
\set ON_ERROR_STOP on
-- helper: actuar como un usuario
create or replace function pg_temp.as_user(u text) returns void language plpgsql as $$
begin perform set_config('request.jwt.claims', json_build_object('sub', u, 'role', 'authenticated')::text, false); end $$;

select pg_temp.as_user('ana');
set role authenticated;

-- Ana sube un cuaderno con 3 hojas (la 3 aún no llega a la nube cuando sube su texto)
select sync_push('{"notebooks":[{"uid":"11111111-1111-4111-8111-111111111111","title":"Sistemas Operativos","cover_color":1,"sort_order":0,"pdf_file":null,"created_at":1,"updated_at":1}],
  "pages":[{"uid":"a0000000-0000-4000-8000-000000000002","notebook_uid":"11111111-1111-4111-8111-111111111111","position":2,"width_pt":595,"height_pt":842,"template_id":null,"pdf_page":null,"updated_at":10},
           {"uid":"a0000000-0000-4000-8000-000000000001","notebook_uid":"11111111-1111-4111-8111-111111111111","position":1,"width_pt":595,"height_pt":842,"template_id":null,"pdf_page":null,"updated_at":10}]}'::jsonb) as push_ana;

select page_text_push('[
 {"page_uid":"a0000000-0000-4000-8000-000000000001","notebook_uid":"11111111-1111-4111-8111-111111111111","text":"Deadlock: bloqueo mutuo entre procesos","updated_at":10},
 {"page_uid":"a0000000-0000-4000-8000-000000000002","notebook_uid":"11111111-1111-4111-8111-111111111111","text":"Semáforo = contador para sincronizar","updated_at":10},
 {"page_uid":"a0000000-0000-4000-8000-000000000003","notebook_uid":"11111111-1111-4111-8111-111111111111","text":"hoja que no existe aún","updated_at":10}]'::jsonb) as first_push;
select page_text_push('[{"page_uid":"a0000000-0000-4000-8000-000000000001","notebook_uid":"11111111-1111-4111-8111-111111111111","text":"Deadlock: bloqueo mutuo entre procesos","updated_at":10}]'::jsonb) as repeat_is_noop;
select page_text_push('[{"page_uid":"a0000000-0000-4000-8000-000000000001","notebook_uid":"11111111-1111-4111-8111-111111111111","text":"viejo","updated_at":5}]'::jsonb) as older_loses;
select page_text_state() as state;
select jsonb_pretty(study_notebooks()) as notebooks;
select jsonb_pretty(study_notebook_text('11111111-1111-4111-8111-111111111111')) as text_in_page_order;

-- Beto no ve nada de Ana
select pg_temp.as_user('beto');
select study_notebooks() as beto_notebooks, page_text_state() as beto_state,
       study_notebook_text('11111111-1111-4111-8111-111111111111') as beto_text,
       (select count(*) from page_text) as beto_rows;
-- y no puede escribir texto en la hoja de Ana
select page_text_push('[{"page_uid":"a0000000-0000-4000-8000-000000000001","notebook_uid":"11111111-1111-4111-8111-111111111111","text":"hackeo","updated_at":99}]'::jsonb) as beto_push;

-- Ana borra la hoja 2: su texto deja de verse y se limpia en la siguiente subida
select pg_temp.as_user('ana');
select sync_push('{"deletes":[{"uid":"a0000000-0000-4000-8000-000000000002","kind":"PAGE","deleted_at":20}]}'::jsonb) as delete_page;
select study_notebook_text('11111111-1111-4111-8111-111111111111') as after_delete;
select page_text_push('[]'::jsonb) as cleanup;
select page_text_state() as state_after_cleanup;

-- sync_pull no cambia: no trae page_text
select count(*) filter (where i->>'k' not in ('NOTEBOOK','PAGE','ELEMENT','TAG','DELETE','FOLDER','TEMPLATE','LINK','LAYER','RECORDING')) as unknown_kinds_in_pull
from jsonb_array_elements((sync_pull('', 0, 500))->'items') i;

-- anónimo no puede llamar nada
reset role;
set role anonymous;
\set ON_ERROR_STOP off
select study_notebooks();
