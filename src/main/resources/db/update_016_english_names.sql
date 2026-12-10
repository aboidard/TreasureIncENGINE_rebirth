-- The English texts of what the administration writes (Maestro): characters, events, portals and gifts. All optional:
-- without one, the client translates the French text itself, or shows it. To run once on an existing database, before
-- the engine that reads them is deployed; create_db.sql of treasure-inc-conf already includes it. Nothing to delete in
-- Redis: the copies there have no English text until the next change.

BEGIN;

ALTER TABLE public.game_characters ADD COLUMN name_en character varying(100);

ALTER TABLE public.game_events
    ADD COLUMN name_en character varying(100),
    ADD COLUMN description_en character varying(500);

ALTER TABLE public.game_portals ADD COLUMN name_en character varying(100);

ALTER TABLE public.gifts ADD COLUMN title_en character varying(120);

COMMIT;
