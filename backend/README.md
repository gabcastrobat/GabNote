# GabNote · backend (Neon)

Proyecto Neon `gabnote` (`dawn-feather-64396784`), región `aws-us-east-1`, rama `main`, plan gratis.

| Pieza | Qué es |
|---|---|
| Neon Auth (Managed Better Auth) | correo y contraseña; la app guarda la cookie de sesión y pide un JWT (15 min) a `GET /get-session` |
| Data API (PostgREST) | `POST /rpc/sync_push` para subir lotes; lectura de tablas con RLS |
| `sql/` | esquema versionado: tablas `folder` (Etapa 24), `notebook`, `page`, `element`, `tag`, `tombstone`, todas con `user_id` y RLS |
| `sql/013` (Etapa 50) | tabla `page_text` (texto leído de cada hoja) y las RPC `page_text_state`, `page_text_push`, `study_notebooks` y `study_notebook_text` que usa SyntaxStudy |
| `functions/files` | Function (Node 24) que verifica el JWT y firma URLs de subida/bajada del bucket privado `gabnote-files` |

Las llaves de S3 y la cadena de conexión nunca van en el repo ni en el APK: viven en Neon y en
`.env.local` (ignorado por git, lo crea `neon link`).

## Comandos (PowerShell, desde esta carpeta)

```powershell
neon login                       # una vez
neon link --project-id dawn-feather-64396784 --branch main
npm install
node scripts/dryrun.mjs 006_folders.sql  # prueba una migración y la deshace (ROLLBACK)
npm run migrate                  # aplica los sql/NNN_*.sql que falten
neon data-api refresh-schema     # después de cambiar el esquema
neon functions deploy files --src functions/files --runtime nodejs24
```

## Notas

- El esquema `auth` es de `cloud_admin`: no se le pueden dar permisos. Las funciones plpgsql usan
  `public.app_user_id()` (ver `sql/004`), que sí puede llamar el rol `authenticated`.
- Neon Auth pide cabecera `Origin`; la app manda el origen del propio servidor de Auth.
- `sync_push` es idempotente y borrar un cuaderno gana sobre lo que llegue después para él.
- `page_text` (Etapa 50) es de un solo sentido: la tablet sube y SyntaxStudy lee. No pasa por
  `sync_push`/`sync_pull`.

## Probar el SQL sin Neon

`test/` tiene una imitación mínima de Neon (roles `authenticated`/`anonymous` y `auth.user_id()`
desde el JWT) para probar las migraciones en un Postgres local (16 o más), sin tocar la nube:

```bash
createdb gabnote_test
cat test/000_neon_shim.sql sql/0*.sql | psql -v ON_ERROR_STOP=1 -d gabnote_test
psql -d gabnote_test -f test/013_page_text.test.sql   # la última línea debe fallar: anónimo sin permiso
```

