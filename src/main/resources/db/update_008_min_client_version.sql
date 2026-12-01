-- Oldest version of the Unity client allowed to log in with the 1.4.0 server. To run once on an existing database,
-- after update_006_settings.sql; create_db.sql of treasure-inc-conf already includes it. The engine reads the
-- settings from Redis first: delete the key treasure_inc.settings afterwards (or set the version from Maestro).

BEGIN;

UPDATE public.app_settings SET minclientversion = '0.24', updatedat = timezone('utc', now()) WHERE id = 1;

COMMIT;
