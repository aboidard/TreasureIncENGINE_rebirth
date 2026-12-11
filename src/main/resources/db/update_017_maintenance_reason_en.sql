-- The English text of the reason of the maintenance, written from Maestro. Optional: without one, the client shows the
-- French reason. To run once on an existing database, before the engine that reads it is deployed; create_db.sql of
-- treasure-inc-conf already includes it.

BEGIN;

ALTER TABLE public.app_settings ADD COLUMN IF NOT EXISTS maintenancereason_en character varying(500);

COMMIT;
