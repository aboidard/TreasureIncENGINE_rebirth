-- The shop: the equipments drawn for each player for the day, and the treasure maps it bought that day. To play before
-- the engine that writes it is deployed; create_db.sql of treasure-inc-conf already includes it. The players get a
-- row after they open the shop for the first time. Nothing to delete in Redis.


-- One row per player, its last shop: state is {"day": "2026-12-18", "offers": [{"item": {...}, "price": 150000,
-- "currency": "MONEY", "sold": false}], "maps": {"rare": 1}}. Written by the synchronization of the engine
-- (write-behind from Redis). UTC time, like the other tables.
CREATE TABLE public.user_shops (
    user_id integer PRIMARY KEY REFERENCES public.users (id) ON DELETE CASCADE,
    state jsonb NOT NULL,
    updatedat timestamp without time zone
);

ALTER TABLE public.user_shops OWNER TO treasure_inc;
