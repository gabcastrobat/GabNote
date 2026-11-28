// Aplica en orden los archivos backend/sql/NNN_*.sql que falten, cada uno en su transacción.
// Lleva la cuenta en la tabla schema_migrations. Uso: npm run migrate
import { readFileSync, readdirSync } from 'node:fs';
import pg from 'pg';

export function databaseUrl() {
  const env = Object.fromEntries(readFileSync(new URL('../.env.local', import.meta.url), 'utf8')
    .split(/\r?\n/).filter(l => l.includes('=') && !l.startsWith('#'))
    .map(l => { const i = l.indexOf('='); return [l.slice(0, i).trim(), l.slice(i + 1).trim().replace(/^"|"$/g, '')]; }));
  const url = new URL(env.DATABASE_URL_UNPOOLED || env.DATABASE_URL);
  url.searchParams.set('sslmode', 'verify-full');
  return url.toString();
}

if (import.meta.url === `file:///${process.argv[1].replace(/\\/g, '/')}`) {
  const client = new pg.Client({ connectionString: databaseUrl() });
  await client.connect();
  await client.query('create table if not exists schema_migrations (name text primary key, applied_at timestamptz not null default now())');
  const done = new Set((await client.query('select name from schema_migrations')).rows.map(r => r.name));
  const dir = new URL('../sql/', import.meta.url);
  const files = readdirSync(dir).filter(f => /^\d{3}_.*\.sql$/.test(f)).sort();
  for (const f of files) {
    if (done.has(f)) continue;
    const sql = readFileSync(new URL(f, dir), 'utf8');
    try {
      await client.query('begin');
      await client.query(sql);
      await client.query('insert into schema_migrations(name) values ($1)', [f]);
      await client.query('commit');
      console.log('aplicada', f);
    } catch (e) {
      await client.query('rollback');
      console.error('FALLÓ', f, e.message);
      process.exitCode = 1;
      break;
    }
  }
  await client.end();
}
