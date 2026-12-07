-- The tutorial of the new players (Marius, in the Unity client): the step each player reached. To run once on an
-- existing database, before the engine that writes it is deployed; create_db.sql of treasure-inc-conf already
-- includes it. The players who exist already get no row: a player without a row has finished the tutorial, so only
-- the players created afterwards see it. Nothing to delete in Redis.

BEGIN;

-- step: 0 welcome, 1 expedition, 2 chest (set by the engine when the expedition of the tutorial is sent), 3 equip,
-- 4 sell, 5 summon, 6 farewell (set by the engine when the summon of the tutorial is made), 7 done. It only goes
-- forward. UTC time, like the other tables.
CREATE TABLE public.user_tutorials (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    step smallint DEFAULT 0 NOT NULL CHECK (step BETWEEN 0 AND 7),
    updatedat timestamp without time zone
);

ALTER TABLE public.user_tutorials OWNER TO treasure_inc;

COMMIT;
