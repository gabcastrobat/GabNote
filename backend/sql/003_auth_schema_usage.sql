-- La app (rol authenticated) necesita llamar a auth.user_id() en las políticas RLS y en los defaults.
grant usage on schema auth to authenticated;
grant execute on function auth.user_id() to authenticated;
