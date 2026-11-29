// Prueba una migración sin guardarla: la aplica en una transacción, sube y baja una carpeta
// como el usuario dueño de los datos, y al final hace ROLLBACK. Uso: node scripts/dryrun.mjs 006_folders.sql
import { readFileSync } from 'node:fs';
import pg from 'pg';
import { databaseUrl } from './migrate.mjs';

const file = process.argv[2];
const sql = readFileSync(new URL(`../sql/${file}`, import.meta.url), 'utf8');
const c = new pg.Client({ connectionString: databaseUrl() });
await c.connect();
try {
  await c.query('begin');
  await c.query(sql);
  console.log('migración aplicada (dentro de la transacción)');
  const user = (await c.query('select user_id from notebook limit 1')).rows[0]?.user_id;
  await c.query(`select set_config('request.jwt.claims', $1, true)`, [JSON.stringify({ sub: user, role: 'authenticated' })]);
  await c.query('set local role authenticated');
  const f = '00000000-0000-4000-8000-000000000024';
  const push = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({
    folders: [{ uid: f, name: 'Prueba', color: 1, sort_order: 0, created_at: 1, updated_at: 1 }],
  })]);
  console.log('push carpeta:', JSON.stringify(push.rows[0].r));
  const nb = (await c.query('select uid, title, updated_at, folder_uid, favorite from notebook limit 1')).rows[0];
  console.log('cuaderno antes:', nb);
  const push2 = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({
    notebooks: [{ ...(await c.query('select uid, title, cover_color, sort_order, pdf_file, created_at from notebook where uid=$1', [nb.uid])).rows[0],
      updated_at: Number(nb.updated_at) + 1, folder_uid: f, favorite: true }],
  })]);
  console.log('push cuaderno en carpeta:', JSON.stringify(push2.rows[0].r));
  console.log('cuaderno después:', (await c.query('select title, folder_uid, favorite from notebook where uid=$1', [nb.uid])).rows[0]);
  const pull = await c.query(`select sync_pull('0', 0, 1000) r`);
  const items = pull.rows[0].r.items;
  console.log('pull:', items.length, 'filas;', 'FOLDER:', items.filter(i => i.k === 'FOLDER').length,
    '; cuaderno con folder_uid:', items.some(i => i.k === 'NOTEBOOK' && i.b.folder_uid === f));
  if ((await c.query(`select to_regclass('public.template') t`)).rows[0].t) {
    const t = '00000000-0000-4000-8000-000000000026';
    const pt = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({
      templates: [{ uid: t, name: 'Plantilla', file: t + '.webp', width: 1200, height: 1697, created_at: 1, updated_at: 1 }],
    })]);
    console.log('push plantilla:', JSON.stringify(pt.rows[0].r), '; filas:', (await c.query('select count(*) from template')).rows[0].count);
    const dt = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ deletes: [{ uid: t, kind: 'TEMPLATE', deleted_at: 2 }] })]);
    console.log('borrar plantilla:', JSON.stringify(dt.rows[0].r), '; quedan:', (await c.query('select count(*) from template')).rows[0].count);
  }
  if ((await c.query(`select to_regclass('public.link') t`)).rows[0].t) {
    const pg = (await c.query('select uid, notebook_uid from page limit 1')).rows[0];
    const l = '00000000-0000-4000-8000-000000000028';
    const pl = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ links: [{
      uid: l, notebook_uid: pg.notebook_uid, page_uid: pg.uid, left: 1, top: 2, right: 3, bottom: 4,
      type: 'URL', target: 'https://example.com', created_at: 1, updated_at: 1 }] })]);
    console.log('push enlace:', JSON.stringify(pl.rows[0].r), '; filas:', (await c.query('select count(*) from link')).rows[0].count);
    const dl = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ deletes: [{ uid: l, kind: 'LINK', deleted_at: 2 }] })]);
    console.log('borrar enlace:', JSON.stringify(dl.rows[0].r), '; quedan:', (await c.query('select count(*) from link')).rows[0].count);
  }
  if ((await c.query(`select to_regclass('public.layer') t`)).rows[0].t) {
    const pg = (await c.query('select uid, notebook_uid from page limit 1')).rows[0];
    const ly = '00000000-0000-4000-8000-000000000029';
    const pl = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ layers: [{
      uid: ly, notebook_uid: pg.notebook_uid, page_uid: pg.uid, name: 'Capa 2', sort_order: 1, visible: true, locked: false,
      created_at: 1, updated_at: 1 }] })]);
    console.log('push capa:', JSON.stringify(pl.rows[0].r), '; filas:', (await c.query('select count(*) from layer')).rows[0].count);
    const dl = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ deletes: [{ uid: ly, kind: 'LAYER', deleted_at: 2 }] })]);
    console.log('borrar capa:', JSON.stringify(dl.rows[0].r), '; quedan:', (await c.query('select count(*) from layer')).rows[0].count);
  }
  if ((await c.query(`select to_regclass('public.recording') t`)).rows[0].t) {
    const nbu = (await c.query('select uid from notebook limit 1')).rows[0].uid;
    const r = '00000000-0000-4000-8000-000000000030';
    const pr = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ recordings: [{
      uid: r, notebook_uid: nbu, file: r + '.m4a', duration_ms: 61000, created_at: 1 }] })]);
    console.log('push grabación:', JSON.stringify(pr.rows[0].r), '; filas:', (await c.query('select count(*) from recording')).rows[0].count);
    const pull2 = await c.query(`select sync_pull('0', 0, 1000) r`);
    console.log('pull trae RECORDING:', pull2.rows[0].r.items.some(i => i.k === 'RECORDING' && i.b.uid === r));
    const dr = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ deletes: [{ uid: r, kind: 'RECORDING', deleted_at: 2 }] })]);
    console.log('borrar grabación:', JSON.stringify(dr.rows[0].r), '; quedan:', (await c.query('select count(*) from recording')).rows[0].count);
  }
  if ((await c.query(`select 1 from information_schema.columns where table_name = 'element' and column_name = 'audio_ms'`)).rowCount) {
    const pg = (await c.query('select uid, notebook_uid from page limit 1')).rows[0];
    const e = '00000000-0000-4000-8000-000000000031';
    const r = '00000000-0000-4000-8000-000000000032';
    const pe = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ elements: [{
      uid: e, notebook_uid: pg.notebook_uid, page_uid: pg.uid, type: 'STROKE', z_index: 0, left: 1, top: 2, right: 3, bottom: 4,
      created_at: 1, data: {}, inputs_b64: '', layer_uid: null, audio_uid: r, audio_ms: 12345 }] })]);
    console.log('push trazo con audio:', JSON.stringify(pe.rows[0].r), '; guardado:',
      (await c.query('select audio_uid, audio_ms from element where uid = $1', [e])).rows[0]);
  }
  const del = await c.query(`select sync_push($1::jsonb) r`, [JSON.stringify({ deletes: [{ uid: f, kind: 'FOLDER', deleted_at: 2 }] })]);
  console.log('borrar carpeta:', JSON.stringify(del.rows[0].r), '; quedan carpetas:', (await c.query('select count(*) from folder')).rows[0].count);
} finally {
  await c.query('rollback');
  await c.end();
  console.log('ROLLBACK: nada quedó guardado');
}
