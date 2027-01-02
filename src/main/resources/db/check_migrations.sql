-- Lecture seule : indique quelles migrations (V001 a V044) sont deja en base.
-- Les migrations qui ne font que modifier des donnees n'ont pas de trace dans le schema : leur resultat est une
-- heuristique (« il ne reste plus de ligne a corriger »), signalee dans la colonne note. Sur une base neuve elles
-- repondent « applique » alors que rien n'a ete joue. 018 et 020 se lisent ensemble.
-- Suppose que les tables items, app_settings et game_characters existent.
--   psql -U treasure_inc -d treasure_inc -f check_migrations.sql
WITH c AS (SELECT table_name||'.'||column_name AS n FROM information_schema.columns WHERE table_schema='public'),
     s AS (SELECT minclientversion AS v FROM public.app_settings WHERE id = 1)
SELECT m, ok AS deja_applique, note FROM (VALUES
 ('001', EXISTS(SELECT 1 FROM c WHERE n='items.stats'), ''),
 ('002', EXISTS(SELECT 1 FROM c WHERE n='characters.copies'), ''),
 ('003', EXISTS(SELECT 1 FROM c WHERE n='characters.xp'), ''),
 ('004', NOT EXISTS(SELECT 1 FROM public.items WHERE graphics IN (130,132,133,134) AND stats ->> 'slot' = '2'), 'heuristique : plus d''armure avec les anciens sprites'),
 ('005', EXISTS(SELECT 1 FROM c WHERE n='users.gems'), ''),
 ('006', to_regclass('public.app_settings') IS NOT NULL, ''),
 ('007', to_regclass('public.game_events') IS NOT NULL, ''),
 ('008', COALESCE((SELECT v ~ '^[0-9]+(\.[0-9]+)*$' AND string_to_array(v,'.')::int[] >= '{0,24}'::int[] FROM s), false), 'minclientversion = ' || COALESCE((SELECT v FROM s), '?')),
 ('009', EXISTS(SELECT 1 FROM c WHERE n='game_events.biome'), ''),
 ('010', EXISTS(SELECT 1 FROM pg_constraint WHERE conname='users_private_key_hashed'), ''),
 ('011', to_regclass('public.game_portals') IS NOT NULL, ''),
 ('012', to_regclass('public.game_characters') IS NOT NULL, ''),
 ('013', NOT EXISTS(SELECT 1 FROM public.game_characters WHERE jsonb_typeof(skills) = 'array'), 'heuristique : plus de skills au format tableau'),
 ('014', to_regclass('public.user_tutorials') IS NOT NULL, ''),
 ('015', EXISTS(SELECT 1 FROM c WHERE n='items.adjective'), ''),
 ('016', EXISTS(SELECT 1 FROM c WHERE n='game_characters.name_en'), ''),
 ('017', EXISTS(SELECT 1 FROM c WHERE n='app_settings.maintenancereason_en'), ''),
 ('018', NOT EXISTS(SELECT 1 FROM public.items WHERE description IS NULL OR (description !~ '^[0-9]+$' AND description NOT LIKE 'item.desc.%' AND description NOT LIKE 'item.tutorial.%' AND description NOT LIKE 'item.treasure_map.%')), 'heuristique : toutes les descriptions ont une cle ou un index'),
 ('019', COALESCE((SELECT v ~ '^[0-9]+(\.[0-9]+)*$' AND string_to_array(v,'.')::int[] >= '{0,27}'::int[] FROM s), false), 'minclientversion = ' || COALESCE((SELECT v FROM s), '?')),
 ('020', NOT EXISTS(SELECT 1 FROM public.items WHERE description ~ '^item\.desc\.(common|uncommon|rare|epic|legendary)\.[0-9]{1,9}$'), 'heuristique : plus de cle item.desc.<rarete>.N'),
 ('021', EXISTS(SELECT 1 FROM c WHERE n='game_events.kind'), ''),
 ('022', NOT EXISTS(SELECT 1 FROM public.items WHERE stats ->> 'spe1' IN ('breakable','breakable_1') OR stats ->> 'spe2' IN ('breakable','breakable_1')), 'heuristique : plus aucun objet avec breakable'),
 ('023', NOT EXISTS(SELECT 1 FROM public.game_characters WHERE (num = 16 AND duplicates::text LIKE '%"skill": "ambush_1"%') OR (num = 17 AND duplicates::text LIKE '%"skill": "second_wind_1"%')), 'heuristique : plus d''ambush (16) ni de second_wind (17)'),
 ('024', to_regclass('public.user_story_maps') IS NOT NULL, ''),
 ('025', NOT EXISTS(SELECT 1 FROM public.game_characters WHERE num BETWEEN 1 AND 20 AND (name_en IS NULL OR name_en = '')), 'heuristique : les 20 personnages ont un nom anglais'),
 ('026', NOT EXISTS(SELECT 1 FROM public.game_events WHERE code = 'lancement' AND name_en IS NULL) AND NOT EXISTS(SELECT 1 FROM public.game_portals WHERE code IN ('masterpack1', 'portail_lancement') AND name_en IS NULL), 'heuristique : les libelles anglais du lancement sont remplis'),
 ('027', to_regclass('public.user_shops') IS NOT NULL, ''),
 ('028', EXISTS(SELECT 1 FROM c WHERE n='items.level'), ''),
 ('029', to_regclass('public.user_materials') IS NOT NULL, ''),
 ('030', EXISTS(SELECT 1 FROM c WHERE n='app_settings.testclientversion'), ''),
 ('031', EXISTS(SELECT 1 FROM public.game_events WHERE code = 'raid-poule-phoque'), 'heuristique : le raid existe (il a pu etre supprime depuis)'),
 ('032', to_regclass('public.news_articles') IS NOT NULL, ''),
 ('033', EXISTS(SELECT 1 FROM c WHERE n='users.nickname'), ''),
 ('034', to_regclass('public.arena_weeks') IS NOT NULL, ''),
 ('035', to_regclass('public.user_journals') IS NOT NULL, ''),
 ('036', to_regclass('public.user_showcases') IS NOT NULL, ''),
 ('037', to_regclass('public.user_stamps') IS NOT NULL, ''),
 ('038', EXISTS(SELECT 1 FROM c WHERE n='news_articles.body_pt'), ''),
 ('041', EXISTS(SELECT 1 FROM c WHERE n='game_portal_characters.featured'), ''),
 ('042', to_regclass('public.user_summons') IS NOT NULL, ''),
 ('043', EXISTS(SELECT 1 FROM c WHERE n='game_portals.daily_discount'), ''),
 ('044', EXISTS(SELECT 1 FROM c WHERE n='user_summons.duplicates_converted'), '')
) AS t(m, ok, note) ORDER BY m;
