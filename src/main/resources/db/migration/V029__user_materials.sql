-- The materials of the players (ore, plants, later the ingots): counters, not one item per unit. To play before the
-- engine that writes them is deployed; the engine before does not know the table and keeps working. create_db.sql of
-- treasure-inc-conf already includes it. The players get a row once they bring materials back. Nothing to delete in
-- Redis.

-- One row per player: counts is {"ore": 12, "plant": 3}. Written by the synchronization of the engine (write-behind
-- from Redis). UTC time, like the other tables.
CREATE TABLE public.user_materials (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    counts jsonb DEFAULT '{}'::jsonb NOT NULL,
    updatedat timestamp without time zone
);

ALTER TABLE public.user_materials OWNER TO treasure_inc;
