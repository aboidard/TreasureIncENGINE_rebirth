-- The skill "breakable" (Fragile) is gone: nothing ever broke an item. An item that still names it in its stats loses it
-- (only items.stats holds skills of items; the skills of the characters are in game_characters and never had it).
-- The skills of the items are numbered now ("thorns_1"); the engine still reads the old ids ("thorns") as the first
-- level, and ignores a skill it does not know, so nothing else has to change in the database.
-- To run once on an existing database, in production too: one transaction, and harmless to run again (it touches only
-- the items that still name "breakable" or "breakable_1"). A new database does not need it. Back up items first:
--   pg_dump -U treasure_inc -d treasure_inc -t public.items > backup_before_update_022.sql

BEGIN;

UPDATE public.items
   SET stats = CASE
                   -- "breakable" first, another skill second: the other one moves to spe1
                   WHEN stats ->> 'spe1' IN ('breakable', 'breakable_1') AND stats ? 'spe2'
                       THEN (stats - 'spe1' - 'spe2') || jsonb_build_object('spe1', stats -> 'spe2')
                   WHEN stats ->> 'spe1' IN ('breakable', 'breakable_1') THEN stats - 'spe1'
                   ELSE stats - 'spe2'
               END
 WHERE stats ->> 'spe1' IN ('breakable', 'breakable_1') OR stats ->> 'spe2' IN ('breakable', 'breakable_1');

COMMIT;
