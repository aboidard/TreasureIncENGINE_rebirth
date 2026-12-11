-- The English texts of what the administration writes (Maestro): characters, events, portals and gifts. All optional:
-- without one, the client shows its own translation of a character (found by its number), and the French text for the
-- rest. To run once on an existing database, before the engine that reads them is deployed; create_db.sql of
-- treasure-inc-conf already includes it. Nothing to delete in
-- Redis: the copies there have no English text until the next change.

BEGIN;

ALTER TABLE public.game_characters ADD COLUMN IF NOT EXISTS name_en character varying(100);

ALTER TABLE public.game_events
    ADD COLUMN IF NOT EXISTS name_en character varying(100),
    ADD COLUMN IF NOT EXISTS description_en character varying(500);

ALTER TABLE public.game_portals ADD COLUMN IF NOT EXISTS name_en character varying(100);

ALTER TABLE public.gifts ADD COLUMN IF NOT EXISTS title_en character varying(120);

COMMIT;
