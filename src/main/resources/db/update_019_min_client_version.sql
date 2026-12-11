-- Oldest version of the Unity client allowed to log in with the 1.4.3 server: 0.27. The server now sends the texts of
-- the items as keys, which a 0.26 client would show as they are, and its tutorial would be stuck.
-- RUN IT ONLY ONCE THE 0.27 CLIENT IS PUBLISHED ON THE STORE, otherwise nobody can play: publish the client, then
-- deploy the server (update_015 to update_018) and run this script. To run once on an existing database; create_db.sql
-- of treasure-inc-conf already includes it. The engine reads the settings from Redis first: delete the key
-- treasure_inc.settings afterwards (or set the version from Maestro).

BEGIN;

UPDATE public.app_settings SET minclientversion = '0.27', updatedat = timezone('utc', now()) WHERE id = 1;

COMMIT;
