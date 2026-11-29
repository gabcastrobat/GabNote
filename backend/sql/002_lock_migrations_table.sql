-- La tabla de control de migraciones no debe verse por la Data API.
alter table schema_migrations enable row level security;
revoke all on schema_migrations from public, anonymous, authenticated;
