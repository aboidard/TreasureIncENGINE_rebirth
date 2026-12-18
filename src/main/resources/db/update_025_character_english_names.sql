-- The English names of the characters of the game, until now only in the translations of the Unity client
-- (Assets/Localization/strings.csv, keys character.<num>.name): written in game_characters.name_en, so that the
-- administration shows them and the configuration exports of Maestro carry them. A name already written by the
-- administration is kept. To run once on an existing database; it changes nothing on a new one (the engine fills the
-- table when it starts). Afterwards, delete the Redis key treasure_inc.game_characters, or open the Characters tab of
-- the administration, which reads the table again.

BEGIN;

UPDATE public.game_characters g
SET name_en = v.name_en
FROM (VALUES
    (1, 'Kentucky Johanes'),
    (2, 'Brok the quartermaster'),
    (3, 'Vax the corporal'),
    (4, 'Gnik the goblin'),
    (5, 'Maëlle the squire'),
    (6, 'Durgan the dwarf porter'),
    (7, 'Samir the desert explorer'),
    (8, 'Grokk the orc'),
    (9, 'Velvet-Paws the feline'),
    (10, 'Brann Copperbeard'),
    (11, 'Dame Aurore the knight'),
    (12, 'Cog the clockwork knight'),
    (13, 'Tariq the turquoise guardian'),
    (14, 'Brunhilde the Northerner'),
    (15, 'Sylvaëlle the crimson elf'),
    (16, 'Elwyn the silver elf'),
    (17, 'Rakham the old paladin'),
    (18, 'Aurélio the golden warrior'),
    (19, 'Baron Midnight the purple knight'),
    (20, 'Malphas the Horned')
) AS v(num, name_en)
WHERE g.num = v.num AND (g.name_en IS NULL OR g.name_en = '');

COMMIT;
