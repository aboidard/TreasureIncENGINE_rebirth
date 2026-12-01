-- The biome of the events: where their expedition happens, whatever their level (the background the client shows).
-- One of mine, garden, lac, the values of the enum Biome of the client in lowercase. To run once on an existing
-- database, after update_007_events.sql; create_db.sql of treasure-inc-conf already includes it. The engine mirrors
-- the events in Redis when it starts: nothing to delete there.

BEGIN;

ALTER TABLE public.game_events
    ADD COLUMN biome character varying(20) DEFAULT 'mine' NOT NULL CHECK (biome IN ('mine', 'garden', 'lac'));

COMMIT;
