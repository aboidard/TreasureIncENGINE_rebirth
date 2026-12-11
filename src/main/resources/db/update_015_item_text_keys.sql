-- The texts of the items become keys of the strings.csv of the client (see ItemInfo in the engine): the name is the key
-- of a noun, the new column "adjective" the key of its adjective, the description the key of a description. The
-- client composes them in the language of the device. To run once on an existing database, with the engine stopped
-- and the cache flushed to the database; create_db.sql of treasure-inc-conf already includes it. Then delete the
-- keys "treasure_inc.items.*" of Redis: the items they hold have French texts. The items of before are read from their
-- French texts; those that match nothing keep their text and are counted in the notice at the end.


BEGIN;

ALTER TABLE public.items ADD COLUMN IF NOT EXISTS adjective character varying;

CREATE TEMP TABLE item_nouns (fr text, key text) ON COMMIT DROP;
CREATE TEMP TABLE item_adjectives (fr text, key text) ON COMMIT DROP;
CREATE TEMP TABLE item_descriptions (rarity text, fr text, key text) ON COMMIT DROP;
CREATE TEMP TABLE item_tutorial (fr_name text, name_key text, fr_description text, description_key text) ON COMMIT DROP;

INSERT INTO item_nouns VALUES
('babiole', 'noun.babiole'),
('breloque', 'noun.breloque'),
('bibelot', 'noun.bibelot'),
('broutille', 'noun.broutille'),
('bijou', 'noun.bijou'),
('porte-bonheur', 'noun.porte_bonheur'),
('bricole', 'noun.bricole'),
('bronze', 'noun.bronze'),
('curiosité', 'noun.curiosite'),
('étrangeté', 'noun.etrangete'),
('ornement', 'noun.ornement'),
('bizarrerie', 'noun.bizarrerie'),
('décoration', 'noun.decoration'),
('chef-d''oeuvre', 'noun.chef_d_oeuvre'),
('épée', 'noun.epee'),
('lame', 'noun.lame'),
('glaive', 'noun.glaive'),
('bouclier', 'noun.bouclier'),
('écu', 'noun.ecu'),
('targe', 'noun.targe'),
('armure', 'noun.armure'),
('cuirasse', 'noun.cuirasse'),
('plastron', 'noun.plastron'),
('casque', 'noun.casque'),
('heaume', 'noun.heaume'),
('paire de bottes', 'noun.paire_de_bottes'),
('paire de gants', 'noun.paire_de_gants'),
('gantelet', 'noun.gantelet'),
('anneau', 'noun.anneau'),
('bague', 'noun.bague'),
('amulette', 'noun.amulette'),
('pendentif', 'noun.pendentif'),
('collier', 'noun.collier'),
('talisman', 'noun.talisman'),
('gri-gri', 'noun.gri_gri'),
('couronne', 'noun.couronne'),
('diadème', 'noun.diademe'),
('hache', 'noun.hache'),
('hache de guerre', 'noun.hache_de_guerre'),
('faux', 'noun.faux'),
('lance', 'noun.lance'),
('pique', 'noun.pique'),
('masse', 'noun.masse'),
('fléau', 'noun.fleau'),
('marteau de guerre', 'noun.marteau_de_guerre'),
('arc', 'noun.arc'),
('bâton', 'noun.baton'),
('sceptre', 'noun.sceptre');

INSERT INTO item_adjectives VALUES
('insignifiant', 'adj.insignifiant'),
('insignifiante', 'adj.insignifiant.f'),
('inintéressant', 'adj.ininteressant'),
('inintéressante', 'adj.ininteressant.f'),
('terne', 'adj.terne'),
('fade', 'adj.fade'),
('livide', 'adj.livide'),
('quelconque', 'adj.quelconque'),
('usé', 'adj.use'),
('usée', 'adj.use.f'),
('grisâtre', 'adj.grisatre'),
('délavé', 'adj.delave'),
('délavée', 'adj.delave.f'),
('banal', 'adj.banal'),
('banale', 'adj.banal.f'),
('ordinaire', 'adj.ordinaire'),
('courant', 'adj.courant'),
('courante', 'adj.courant.f'),
('habituel', 'adj.habituel'),
('habituelle', 'adj.habituel.f'),
('original', 'adj.original'),
('originale', 'adj.original.f'),
('étonnant', 'adj.etonnant'),
('étonnante', 'adj.etonnant.f'),
('étrange', 'adj.etrange'),
('atypique', 'adj.atypique'),
('inhabituel', 'adj.inhabituel'),
('inhabituelle', 'adj.inhabituel.f'),
('singulier', 'adj.singulier'),
('singulière', 'adj.singulier.f'),
('anormal', 'adj.anormal'),
('anormale', 'adj.anormal.f'),
('inusuel', 'adj.inusuel'),
('inusuelle', 'adj.inusuel.f'),
('insolite', 'adj.insolite'),
('intéressant', 'adj.interessant'),
('intéressante', 'adj.interessant.f'),
('brillant', 'adj.brillant'),
('brillante', 'adj.brillant.f'),
('admirable', 'adj.admirable'),
('précieux', 'adj.precieux'),
('précieuse', 'adj.precieux.f'),
('remarquable', 'adj.remarquable'),
('surprenant', 'adj.surprenant'),
('surprenante', 'adj.surprenant.f'),
('rare', 'adj.rare'),
('rarissime', 'adj.rarissime'),
('incroyable', 'adj.incroyable'),
('étincelant', 'adj.etincelant'),
('étincelante', 'adj.etincelant.f'),
('exceptionnel', 'adj.exceptionnel'),
('exceptionnelle', 'adj.exceptionnel.f'),
('spectaculaire', 'adj.spectaculaire'),
('d''exception', 'adj.d_exception'),
('sans pareil', 'adj.sans_pareil'),
('sans pareille', 'adj.sans_pareil.f'),
('parfait', 'adj.parfait'),
('parfaite', 'adj.parfait.f'),
('sensationnel', 'adj.sensationnel'),
('sensationnelle', 'adj.sensationnel.f'),
('prodigieux', 'adj.prodigieux'),
('prodigieuse', 'adj.prodigieux.f'),
('légendaire', 'adj.legendaire'),
('fabuleux', 'adj.fabuleux'),
('fabuleuse', 'adj.fabuleux.f'),
('mithique', 'adj.mithique'),
('fantastique', 'adj.fantastique'),
('transcendant', 'adj.transcendant'),
('transcendante', 'adj.transcendant.f');

INSERT INTO item_descriptions VALUES
('common', 'Objet bien mais pas top, il aurait été inventé il y a longtemps avant JC.', 'item.desc.common.0'),
('common', 'Mais qu''est ce que c''est que cette matière ? mais c''est... c''est...', 'item.desc.common.1'),
('common', 'De fabrication artisanale, il a été réalisé grace à un mouvement manuel rotatif en s''aidant de la région axillaire.', 'item.desc.common.2'),
('common', 'Mais commençons par le début, qu''est-ce qu''un pont suspendu ?', 'item.desc.common.3'),
('common', 'C''est un objet qui a été fabriqué par un artisan, et qui a été utilisé par un artisan.', 'item.desc.common.4'),
('common', 'Bon sang mais c''est bien sûr !', 'item.desc.common.5'),
('common', '2,21 gigawatts !', 'item.desc.common.6'),
('common', 'Il y a une etiquette : ''Made in Mordak''', 'item.desc.common.7'),
('common', 'Il y a une inscription : ''frottez moi''', 'item.desc.common.8'),
('common', 'Il y a une inscription : ''mangez moi''', 'item.desc.common.9'),
('common', 'Il y a une inscription : ''Lavage à la main uniquement''', 'item.desc.common.10'),
('common', 'Il y a une inscription : ''ne pas mettre au micro-ondes''', 'item.desc.common.11'),
('common', 'Il y a une inscription : ''ne pas mettre au four''', 'item.desc.common.12'),
('common', 'Il y a une inscription : ''ne pas mettre au lave-vaisselle''', 'item.desc.common.13'),
('common', 'Il y a une inscription : ''lavage 40 degrés maximum''', 'item.desc.common.14'),
('common', 'J''ai trouvé ça dans un grenier, je ne sais pas ce que c''est...', 'item.desc.common.15'),
('common', 'J''ai dépensé 1000 euros pour ça, c''est une arnaque !', 'item.desc.common.16'),
('common', 'J''ai dépensé sans compter !', 'item.desc.common.17'),
('common', 'On en aprend pas plus sur le lore avec cette description, on est pas dans dans Dark Souls !', 'item.desc.common.18'),
('common', 'Semble onereux, mais en réalité très bon marché.', 'item.desc.common.19'),
('common', 'Il y a une inscription : ''ne pas mettre au congélateur''', 'item.desc.common.20'),
('common', 'Il y a une inscription : ''ne pas mettre au réfrigérateur''', 'item.desc.common.21'),
('common', 'Ma grand-mère m''a donné ça, elle l''a trouvé dans un grenier.', 'item.desc.common.22'),
('common', 'Mon grand-père en utilisait pour faire des crêpes.', 'item.desc.common.23'),
('common', 'Utilisé par les plus grands chefs.', 'item.desc.common.24'),
('common', 'Utile dans certaines situations.', 'item.desc.common.25'),
('common', 'Parfaitement incassable regardez ! *crush* *crush* *crush*', 'item.desc.common.26'),
('common', 'D''une solidité à toute épreuve.', 'item.desc.common.27'),
('common', 'Incroyable, mais vrai !', 'item.desc.common.28'),
('common', 'Incroyablement léger.', 'item.desc.common.29'),
('common', 'Incroyablement lourd.', 'item.desc.common.30'),
('common', 'Il y une étiquette sur laquelle on trouve un lien vers un site de vente en ligne.', 'item.desc.common.31'),
('common', 'Avez-vous projeté de mettre du gameplay dans ce jeu ?', 'item.desc.common.32'),
('common', 'Je vais vous faire une offre que vous ne pourrez refuser.', 'item.desc.common.33'),
('common', 'Vous avez de la chance, c''est la dernière pièce de ce type.', 'item.desc.common.34'),
('common', 'Un objet de collection.', 'item.desc.common.35'),
('common', 'Elle se hâte trop, Burrhus, de triompher : J''embrasse mon rival, mais c''est pour l''étouffer.', 'item.desc.common.36'),
('common', 'Il faut cultiver son jardin.', 'item.desc.common.37'),
('common', 'Mais qu''est-ce que c''est que ça ?', 'item.desc.common.38'),
('common', 'Ceci est absolument inutile.', 'item.desc.common.39'),
('common', 'Je ne sais pas pourquoi j''ai acheté ça.', 'item.desc.common.40'),
('common', 'Est-ce que quelqu''un peut m''expliquer à quoi ça sert ?', 'item.desc.common.41'),
('common', 'Je parie que ça ne sert à rien.', 'item.desc.common.42'),
('common', 'C''est juste pour le style.', 'item.desc.common.43'),
('common', 'Ça pourrait être utile un jour, peut-être.', 'item.desc.common.44'),
('common', 'Il y a une inscription : ''ne pas donner à manger après minuit''', 'item.desc.common.45'),
('common', 'Il y a une inscription : ''garder hors de portée des enfants et des huissiers''', 'item.desc.common.46'),
('common', 'Ça sent le fond de tiroir et la nostalgie.', 'item.desc.common.47'),
('common', 'Mon chat l''a renversé de la table trois fois, donc il est solide.', 'item.desc.common.48'),
('common', 'Il y a un post-it : ''à jeter, mais pas tout de suite''.', 'item.desc.common.49'),
('common', 'Garanti 2 ans, mais le magasin a fermé il y a 10 ans.', 'item.desc.common.50'),
('common', 'Il manque la notice. Et le reste, aussi.', 'item.desc.common.51'),
('uncommon', 'C''est un objet qui sort de l''ordinaire.', 'item.desc.uncommon.0'),
('uncommon', 'Il attire l''attention par sa singularité.', 'item.desc.uncommon.1'),
('uncommon', 'On ne voit pas souvent ce genre d''objet.', 'item.desc.uncommon.2'),
('uncommon', 'Il a quelque chose de spécial.', 'item.desc.uncommon.3'),
('uncommon', 'Pas commun, mais pas extraordinaire non plus.', 'item.desc.uncommon.4'),
('uncommon', 'Mon beau-frère jure qu''il en a vu un pareil, mais il dit ça de tout.', 'item.desc.uncommon.5'),
('uncommon', 'Il fait un petit bruit de hamster quand on le secoue.', 'item.desc.uncommon.6'),
('uncommon', 'Ni bon, ni mauvais : juste suspect.', 'item.desc.uncommon.7'),
('rare', 'Un objet rare et précieux.', 'item.desc.rare.0'),
('rare', 'Il se distingue par sa qualité exceptionnelle.', 'item.desc.rare.1'),
('rare', 'Peu d''exemplaires existent dans le monde.', 'item.desc.rare.2'),
('rare', 'Il est recherché par les collectionneurs.', 'item.desc.rare.3'),
('rare', 'Sa rareté en fait un objet de valeur.', 'item.desc.rare.4'),
('rare', 'Un expert l''a regardé longuement avant de dire « hmm ».', 'item.desc.rare.5'),
('rare', 'Il brille tellement que les pies font la queue devant ma fenêtre.', 'item.desc.rare.6'),
('rare', 'Certifié authentique par un monsieur très sûr de lui.', 'item.desc.rare.7'),
('epic', 'Un objet épique digne des légendes.', 'item.desc.epic.0'),
('epic', 'Il possède des caractéristiques hors du commun.', 'item.desc.epic.1'),
('epic', 'Sa puissance est reconnue par tous.', 'item.desc.epic.2'),
('epic', 'Il est au centre de nombreuses histoires.', 'item.desc.epic.3'),
('epic', 'C''est une de mes plus belle pièce...', 'item.desc.epic.4'),
('epic', 'Incroyable, mais vrai !', 'item.desc.epic.5'),
('epic', 'J''ai dépeché un de mes meilleurs hommes pour aller chercher ça !', 'item.desc.epic.6'),
('epic', 'Un véritable chef-d''œuvre.', 'item.desc.epic.7'),
('epic', 'Les dragons eux-mêmes demandent à le voir en vitrine.', 'item.desc.epic.8'),
('epic', 'Il a survécu à trois déménagements et une belle-mère.', 'item.desc.epic.9'),
('epic', 'Si vous l''astiquez, une petite musique d''ascenseur épique se déclenche.', 'item.desc.epic.10'),
('legendary', 'Un objet légendaire, unique en son genre.', 'item.desc.legendary.0'),
('legendary', 'Il est entouré de mystère et de fascination.', 'item.desc.legendary.1'),
('legendary', 'Sa renommée dépasse les frontières.', 'item.desc.legendary.2'),
('legendary', 'Il est convoité par les plus grands aventuriers.', 'item.desc.legendary.3'),
('legendary', 'Sa place est dans un musée !', 'item.desc.legendary.4'),
('legendary', 'Un certain professeur Johanes l''a cherché toute sa vie.', 'item.desc.legendary.5'),
('legendary', 'Nulle part dans le monde on ne trouve de tel objet.', 'item.desc.legendary.6'),
('legendary', 'Un trésor inestimable.', 'item.desc.legendary.7'),
('legendary', 'Les bardes ont renoncé à rimer avec son nom.', 'item.desc.legendary.8'),
('legendary', 'Il a été signé par Dieu, enfin je crois, l''écriture est illisible.', 'item.desc.legendary.9'),
('legendary', 'On raconte qu''il fait automatiquement gagner aux jeux de société. On raconte.', 'item.desc.legendary.10');

INSERT INTO item_tutorial VALUES
('Pièces de monnaie très anciennes', 'item.tutorial.coins.name', 'Au moins 2003. Un numismate a pleuré en les voyant ; personne ne sait si c''était de joie.', 'item.tutorial.coins.desc'),
('Carte au trésor du parking', 'item.tutorial.map.name', 'La croix rouge indique l''emplacement exact d''un trésor. Ou d''une Twingo, les avis divergent.', 'item.tutorial.map.desc'),
('Machette émoussée de Kentucky', 'item.tutorial.machete.name', 'Elle coupe surtout le beurre, mais avec une conviction rare. Kentucky la cherchait depuis 1987.', 'item.tutorial.machete.desc'),
('Gérard, ver de terre sacré', 'item.tutorial.worm.name', 'Vénéré par une civilisation disparue. Lui, en revanche, est toujours là, et il a faim.', 'item.tutorial.worm.desc'),
('Parchemin maudit', 'item.tutorial.scroll.name', 'Malédiction ancestrale ou conditions générales de vente : les experts hésitent encore.', 'item.tutorial.scroll.desc');

UPDATE public.items i
   SET name = m.noun_key, adjective = m.adjective_key
  FROM (SELECT DISTINCT ON (i2.id) i2.id, n.key AS noun_key, a.key AS adjective_key
          FROM public.items i2
          JOIN item_nouns n ON i2.name LIKE n.fr || ' %'
          JOIN item_adjectives a ON i2.name = n.fr || ' ' || a.fr
         ORDER BY i2.id, length(n.fr) DESC) m
 WHERE i.id = m.id;

UPDATE public.items i SET name = t.name_key FROM item_tutorial t WHERE i.name = t.fr_name;

UPDATE public.items i SET description = d.key
  FROM item_descriptions d WHERE i.description = d.fr AND lower(i.rarity) = d.rarity;  -- some old rows say "Common"

UPDATE public.items i SET description = t.description_key FROM item_tutorial t WHERE i.description = t.fr_description;

DO $$
DECLARE
    unknown_names integer;
    unknown_descriptions integer;
BEGIN
    SELECT count(*) INTO unknown_names FROM public.items WHERE name NOT LIKE 'noun.%' AND name NOT LIKE 'item.tutorial.%';
    SELECT count(*) INTO unknown_descriptions FROM public.items
     WHERE description IS NOT NULL AND description NOT LIKE 'item.desc.%' AND description NOT LIKE 'item.tutorial.%';
    RAISE NOTICE 'items whose name is not recognized: %, whose description is not recognized: %',
        unknown_names, unknown_descriptions;
END $$;

COMMIT;
