-- The journals of the players: lists of steps done once, with their rewards (see the README, « Journal »). To play before
-- the engine that writes them is deployed; the engine before does not know the table and keeps working. create_db.sql of
-- treasure-inc-conf already includes it. A player gets its rows when it plays: an account past the tutorial starts with
-- the first two steps of its journal done. Nothing to delete in Redis.

-- One row per player and journal: state is {"progress": {"explore": 2}, "claimed": ["chest"], "presented": true}.
-- Written by the synchronization of the engine (write-behind from Redis). UTC time, like the other tables.
CREATE TABLE public.user_journals (
    id serial PRIMARY KEY,
    user_id integer NOT NULL REFERENCES public.users (id) ON DELETE CASCADE,
    journal character varying(64) NOT NULL,
    state jsonb DEFAULT '{}'::jsonb NOT NULL,
    updatedat timestamp without time zone,
    UNIQUE (user_id, journal)
);

ALTER TABLE public.user_journals OWNER TO treasure_inc;
