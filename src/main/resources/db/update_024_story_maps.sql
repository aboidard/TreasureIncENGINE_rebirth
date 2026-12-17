-- The story mode: the map of each region of the story that a player discovered (fog of war, cases done). To run once
-- on an existing database, before the engine that writes it is deployed; create_db.sql of treasure-inc-conf already
-- includes it. The players who exist already get no row: every player starts the map from its village. Nothing to
-- delete in Redis.

BEGIN;

-- One row per player and region it went to (region: a key of engine.story.regions, e.g. 'mine'). state is
-- {"revealed": [8, 2, 14, 7, 9], "passes": {"8": 1}}: the revealed cases (row * columns + column, from 0 at the top
-- left), and how many expeditions were done to their end on each case. Written by the synchronization of the engine
-- (write-behind from Redis). UTC time, like the other tables.
CREATE TABLE public.user_story_maps (
    id serial PRIMARY KEY,
    user_id integer NOT NULL REFERENCES public.users (id) ON DELETE CASCADE,
    region character varying(32) NOT NULL,
    state jsonb DEFAULT '{"revealed": [], "passes": {}}'::jsonb NOT NULL,
    updatedat timestamp without time zone,
    CONSTRAINT user_story_maps_user_region UNIQUE (user_id, region)
);

ALTER TABLE public.user_story_maps OWNER TO treasure_inc;

COMMIT;
