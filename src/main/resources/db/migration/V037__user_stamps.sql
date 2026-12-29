-- The daily reward: a path of 7 stamps, one a day, the last one turning the big wheel (see the README, « Tampons »). To
-- play before the engine that writes it is deployed; the engine before does not know the table and keeps working.
-- create_db.sql of treasure-inc-conf already includes it. A player without a row, whatever the age of its account,
-- starts at the first stamp. Nothing to delete in Redis.

-- One row per player: map is how many paths were finished before this one, stamps those of this path (0 to 7),
-- stampedon the day of the last one (in engine.quests.zone), won the part of the wheel won last (from 0). Written by the
-- synchronization of the engine (write-behind from Redis). UTC time for updatedat, like the other tables.
CREATE TABLE public.user_stamps (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    map integer DEFAULT 0 NOT NULL CHECK (map >= 0),
    stamps integer DEFAULT 0 NOT NULL CHECK (stamps BETWEEN 0 AND 7),
    stampedon date,
    won integer,
    updatedat timestamp without time zone
);

ALTER TABLE public.user_stamps OWNER TO treasure_inc;
