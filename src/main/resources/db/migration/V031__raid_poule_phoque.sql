-- An easy raid (level 1), "Raid du Poule-phoque": three beginners against the boss 'poule_phoque' (see Boss of the
-- engine). Its chest holds one item, of at least the uncommon rarity; its experience is twice that of an expedition of
-- the same level (Boss.xpPercent). create_db.sql of treasure-inc-conf already includes it.
-- The engine before does not know this boss: it lists the raid but cannot play it, until the new engine replaces it.

INSERT INTO public.game_events (code, name, name_en, description, description_en, image, level, biome, floors,
                                rewardgems, rewardmoney, rewarditems, maxperday, enabled, sortorder, kind, partysize,
                                boss, rewardminrarity, updatedat)
VALUES ('raid-poule-phoque', 'Raid du Poule-phoque', 'Chicken-seal raid',
        'Moitié poule, moitié phoque, entièrement de mauvaise humeur : le Poule-phoque barre la galerie. Envoie trois aventuriers équipés (niveau 5 conseillé) le déloger !',
        'Half chicken, half seal, all bad temper: the Chicken-seal blocks the gallery. Send three equipped adventurers (level 5 advised) to drive it out!',
        NULL, 1, 'mine', 1, 0, 0, 0, 0, true, -2, 'raid', 3, 'poule_phoque', 'uncommon', timezone('utc', now()))
ON CONFLICT (code) DO NOTHING;
