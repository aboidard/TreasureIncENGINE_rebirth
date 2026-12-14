-- The skill "breakable" (Fragile) is gone: nothing ever broke an item. An item that still names it in its stats loses it.
-- The skills of the items are numbered now ("thorns_1"); the engine still reads the old ids ("thorns") as the first
-- level, and ignores a skill it does not know, so nothing else has to change in the database.
-- To run once on an existing database; it is harmless to run it again. A new database does not need it.

BEGIN;

UPDATE public.items
   SET stats = CASE
                   -- "breakable" first, another skill second: the other one moves to spe1
                   WHEN stats ->> 'spe1' = 'breakable' AND stats ? 'spe2'
                       THEN (stats - 'spe1' - 'spe2') || jsonb_build_object('spe1', stats -> 'spe2')
                   WHEN stats ->> 'spe1' = 'breakable' THEN stats - 'spe1'
                   ELSE stats - 'spe2'
               END
 WHERE stats ->> 'spe1' = 'breakable' OR stats ->> 'spe2' = 'breakable';

COMMIT;
