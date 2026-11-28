// Consulta de diagnóstico: node scripts/q.mjs "SQL"
import { readFileSync } from 'node:fs';
import pg from 'pg';
const env = Object.fromEntries(readFileSync(new URL('../.env.local', import.meta.url), 'utf8')
  .split(/\r?\n/).filter(l => l.includes('=') && !l.startsWith('#'))
  .map(l => { const i = l.indexOf('='); return [l.slice(0, i).trim(), l.slice(i + 1).trim().replace(/^"|"$/g, '')]; }));
import { databaseUrl } from "./migrate.mjs";
const c = new pg.Client({ connectionString: databaseUrl() });
await c.connect();
const r = await c.query(process.argv[2]);
console.table(r.rows);
await c.end();
