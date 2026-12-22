-- The level of an item: a statistic hidden from the client, kept in the engine. Every item is of level 1 for now;
-- a higher level lets a later source of items (a raid, say) give stronger items (see item-stats.csv, which sets the
-- stats an item gets by kind, rarity and level). It only tells what an item was drawn with: the stats already written
-- in "stats" are not recomputed. To play before the engine that reads it is deployed; create_db.sql of treasure-inc-conf
-- already includes it. Nothing to delete in Redis (an item cached without a level counts as level 1).
-- The default makes the old engine, which does not write the column, keep working.
ALTER TABLE public.items ADD COLUMN level integer NOT NULL DEFAULT 1 CHECK (level >= 1);
