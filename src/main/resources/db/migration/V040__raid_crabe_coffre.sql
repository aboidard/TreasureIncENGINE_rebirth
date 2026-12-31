-- A raid of level 2, "Raid du Crabe-coffre": three characters of level 12 against the boss 'crabe_coffre' (see Boss of the
-- engine), who shuts itself in its chest. Its own chest holds two items, uncommon or, one out of ten, rare: these chances
-- are those of the boss (Boss.loot), not of the level, so rewardminrarity stays null. Its experience is 150 % of that of
-- an expedition of the same level (Boss.xpPercent). create_db.sql of treasure-inc-conf already includes it.
-- The engine before does not know this boss: it lists the raid but cannot play it, until the new engine replaces it.

INSERT INTO public.game_events (code, name, name_en, name_pt, description, description_en, description_pt, image,
                                level, biome, floors, rewardgems, rewardmoney, rewarditems, maxperday, enabled,
                                sortorder, kind, partysize, boss, rewardminrarity, updatedat)
VALUES ('raid-crabe-coffre', 'Raid du Crabe-coffre', 'Chest Crab raid', 'Raid do Caranguejo-baú',
        'Un vieux coffre, deux pinces et un sale caractère : le Crabe-coffre s''enferme dès que ça chauffe. Frappez quand il ressort, sonné ! Trois aventuriers (niveau 12 conseillé) ; à la clé, deux objets au moins peu communs.',
        'An old chest, two claws and a foul temper: the Chest Crab shuts itself in when things heat up. Hit it when it comes out, dazed! Three adventurers (level 12 advised), for two items, uncommon at least.',
        'Um baú velho, duas pinças e um péssimo humor: o Caranguejo-baú se tranca quando a coisa esquenta. Ataque quando ele sair, atordoado! Três aventureiros (nível 12 recomendado), por dois itens, no mínimo incomuns.',
        NULL, 2, 'mine', 1, 0, 0, 2, 0, true, -1, 'raid', 3, 'crabe_coffre', NULL, timezone('utc', now()))
ON CONFLICT (code) DO NOTHING;
