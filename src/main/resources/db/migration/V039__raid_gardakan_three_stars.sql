-- "Raid à Gardakan" goes from two stars to three (level 3). The level of a raid also sets the strength of its boss, its
-- experience and the rarities of its chest: the engine of the same version lowers the percentages of Fulbubulg (see
-- Boss), who stays as strong as he was at level 2; the experience and the chest become those of level 3.
-- Only when the raid still has its first level: a level chosen from Maestro is kept. create_db.sql of
-- treasure-inc-conf already includes it.

UPDATE public.game_events
SET level = 3, updatedat = timezone('utc', now())
WHERE code = 'raid-gardakan' AND level = 2;
