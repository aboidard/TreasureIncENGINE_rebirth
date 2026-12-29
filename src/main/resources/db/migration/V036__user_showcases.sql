-- The showcase of the players: the items they show in their hideout (see the README, « Vitrine »). To play before the
-- engine that writes it is deployed; the engine before does not know the table and keeps working (an item shown is then
-- in the inventory again: one sold meanwhile leaves its place empty). create_db.sql of treasure-inc-conf already
-- includes it. A player without a row shows nothing. Nothing to delete in Redis.

-- One row per player: places is {"1": 4521}, the item id by place (1 to 10). Written by the synchronization of the
-- engine (write-behind from Redis), after the items. UTC time, like the other tables.
CREATE TABLE public.user_showcases (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    places jsonb DEFAULT '{}'::jsonb NOT NULL,
    updatedat timestamp without time zone
);

ALTER TABLE public.user_showcases OWNER TO treasure_inc;
