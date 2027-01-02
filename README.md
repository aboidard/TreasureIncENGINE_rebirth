# Treasure Inc. — Engine

Moteur de jeu côté serveur de **Treasure Inc.**, un jeu mobile (Android, Unity) de chasse au trésor et de gestion d'inventaire.
Ce dépôt est la réécriture (« rebirth ») du moteur d'origine en **Java 21 / Quarkus**, avec une architecture réactive orientée messages.

> Le moteur n'est pas exposé publiquement : il ne reçoit des requêtes qu'à travers un bus de messages interne, alimenté par l'API du jeu.

---

## Vue d'ensemble du projet

Treasure Inc. est découpé en plusieurs dépôts :

| Composant | Rôle | Stack |
|---|---|---|
| Client mobile | Le jeu | Unity (C#), Android |
| Landing page | Site vitrine | Next.js |
| API | Point d'entrée des clients, authentification, relais vers le moteur | Node.js / Express |
| **Engine** (ce dépôt) | Logique métier : joueurs, objets, économie | Java 21, Quarkus |
| Maestro | Outillage d'administration et d'exploitation | Java, Quarkus |

```mermaid
flowchart LR
    C[Client Unity] -->|HTTPS| A[API Express]
    A -->|requête| B[(Bus de messages<br/>Redis Pub/Sub)]
    B --> E[Engine Quarkus]
    E -->|réponse| B
    B --> A
    E <-->|état chaud| R[(Redis)]
    E -->|persistance différée| P[(PostgreSQL)]
```

## Architecture du moteur

### Communication par messages
L'API et le moteur ne se parlent pas en HTTP mais via un **canal de requêtes / réponses asynchrone** (pattern *request-reply* avec identifiant de corrélation).
Cela découple les deux services, permet de redémarrer ou de multiplier les instances du moteur sans impacter l'API, et garde le moteur hors de toute surface réseau publique.

Côté moteur, la chaîne de traitement est :

1. **Adaptateur de transport** — s'abonne au canal, gère la reconnexion automatique et isole les trames inattendues.
2. **Dispatcher** — indépendant du transport : il valide l'enveloppe, route vers le bon handler et construit la réponse.
3. **Handlers** — un bean CDI par type de requête. Ajouter une fonctionnalité revient à ajouter un handler, sans toucher au reste.

Types de requête (`payload.type`) et paramètres (`payload.params`) :

| Type | Paramètres | Réponse (`payload`) |
|---|---|---|
| `createUser` | — | 201 `{user}` (clé privée renvoyée une seule fois ; `user.money` et `user.gems`) |
| `login` | `user`, `private_key` | 200 `{user, xpBoost}`, avec `user.expeditions` : les expéditions en cours (voir plus bas) et `user.materials` : `{ore_1: 12, plant_3: 0...}` (voir « Matières ») ; `xpBoost` : bonus d'expérience en cours, `null` sans bonus (voir « Bonus d'expérience ») · 401 |
| `getItems` | `user`, `page` (dès 1), `limit` (≤ 100) | 200 `{items, page, limit, total}` · 404 |
| `getPrivateItems` | idem + `private_key` | idem · 401 |
| `sellItems` | `user`, `private_key`, `items: [{id}]` | 200 `{totalPrice, money}` · 401 · 404 |
| `useItem` | `user`, `private_key`, `item` (id) | 200 `{item, xpBoost}` (id de l'objet consommé et bonus d'expérience ensuite ; voir « Bonus d'expérience ») · 401 · 404 (objet absent de l'inventaire) · 422 (objet non utilisable) |
| `digCase` | `user`, `private_key`, `location`, `case_id`, `cost` (ignoré) | 200 `{rarity, money, cost}` (l’éclaireur du mode histoire) · 401 · 402 `{money}` · 403 `{reason: "case_hidden"}` ou `{reason: "location_closed"}` (case sous le brouillard) · 409 (plus aucun personnage disponible, ou `{reason: "case_busy"}` : une expédition explore la case) |
| `startExpedition` | `user`, `private_key`, `location`, `difficulty`, `character`, `case_id` (obligatoire : voir « Mode histoire »), `treasure_map` (id d’une carte au trésor de l’inventaire, optionnel) | 200 `{expeditionId, character, money, itemCount, xp, run, region, case, treasureMap}` (voir « Obstacles et combats ») · 400 (`{reason: "case_required"}` sans case) · 401 · 402 `{money}` · 403 `{reason: "case_hidden"}` · 404 (personnage non recruté, ou `{reason: "map_not_found"}`) · 409 (personnage déjà en expédition, ou `{reason: "case_busy"}`) |
| `generateItemsForUser` | `user`, `private_key`, `expedition_id` | 200 `{items, xp, floors, floorsCompleted, map}` (voir « Niveaux et expérience » et « Mode histoire » ; un objet dû à un bonus porte `origin`) · 401 · 404 |
| `getMap` | `user`, `private_key`, `location` | 200 `{region, columns, rows, village, unlocked, unlockAfter, unlockProgress, unlockCompleted, cases}` (voir « Mode histoire ») · 400 · 401 |
| `getEvents` | `user`, `private_key`, `raids` (booléen, faux par défaut) | 200 `{events}` (évènements ouverts ; les raids seulement si `raids`, voir « Raids ») · 401 |
| `startEventExpedition` | `user`, `private_key`, `event`, `character` | 200 comme `startExpedition`, plus `floors` · 400 (l'évènement est un raid) · 401 · 404 · 409 · 429 (déjà fait aujourd'hui) |
| `startRaid` | `user`, `private_key`, `event`, `characters: [numéros]` | 200 `{expeditionId, characters, money, itemCount, xp, raid, readyAt, fastestAt, timing: {introMs, endMs}}` (voir « Raids ») · 400 (groupe incorrect ou pas un raid) · 401 · 404 · 409 (un personnage en expédition) · 429 |
| `getCharacters` | `user`, `private_key` | 200 `{characters}` · 401 |
| `equipItem` | `user`, `private_key`, `character`, `slot`, `item` | 200 `{characters}` · 400 (mauvais slot) · 401 · 404 (objet absent ou déjà porté par ce personnage, ou personnage non recruté) · 409 (personnage, ou porteur de l'objet, en expédition) |
| `unequipItem` | `user`, `private_key`, `character`, `slot` | 200 `{characters}` · 401 · 404 · 409 |
| `getForgeCosts` | — | 200 `{costs: {common, uncommon, rare, epic, legendary}, sprites, kinds: {<sprite>: "helmet"}, recipes: {helmet: {common: {ingot_1: 2}}}, refining}` (voir « Forge ») |
| `forgeItem` | `user`, `private_key`, `item` (id) | 200 `{item, money, cost, materials}` (`materials` : ce qui a été pris) · 401 · 402 `{money, cost}` · 412 `{missing: {ingot_4: 1}}` (matières manquantes) · 404 (objet absent ou d'un autre joueur) · 409 (objet déjà équipable) |
| `refineMaterial` | `user`, `private_key`, `material` (`ore_N` ou `plant_N`), `count` (unités à fabriquer, 1 par défaut) | 200 `{made, count, materials}` · 400 · 401 · 402 `{materials, needed}` (pas assez de matière) · 422 (matière qui ne se transforme pas) |
| `getShop` | `user`, `private_key` | 200 `{day, resetIn, money, gems, mystery, daily, maps}` (voir « Boutique ») · 401 |
| `buyShopItem` | `user`, `private_key`, `shelf` (`potion` ; `mystery` ou `map`, avec `rarity` ; `daily`, avec `slot` et `day`) | 200 `{price, currency, item, money, gems, shop}` · 401 · 402 `{price, currency, balance}` · 404 (pas en vente) · 409 (les objets de ce jour ne sont plus là) · 410 (épuisé pour aujourd'hui) |
| `getArena` | `user`, `private_key` | 200 `{open, weekEndsIn, dayEndsIn, team, locked, attacksLeft, attacksPerDay, points, chests, rank, ranked, attacksToRank, unseen, opponents}`, ou `{open: false}` (voir « Arène ») · 401 |
| `enrolArenaTeam` | `user`, `private_key`, `heroes: [{num, skills: [ids]}]` (cinq, les deux de devant d'abord) | 200 comme `getArena` · 400 (équipe incorrecte) · 401 · 403 (arène fermée) · 409 (équipe déjà inscrite pour la semaine) |
| `getArenaOpponent` | `user`, `private_key`, `token` | 200 `{token, level, points, nickname, marius, heroes}` avec les compétences · 401 · 403 · 409 (adversaire plus proposé) |
| `attackArena` | `user`, `private_key`, `token` | 200 `{level, won, attacksLeft, points, chests, rank, ranked, attacksToRank, rankBefore, fight}` · 401 · 403 · 409 · 410 (plus d'attaque aujourd'hui) |
| `trainArena` | `user`, `private_key`, `heroes`, `level` (`easy`, `balanced`, `hard`) | 200 `{level, fight}` · 400 · 401 · 403 · 429 (trop d'essais en une minute) |
| `openArenaChest` | `user`, `private_key`, `chest` (0 pour le premier) | 200 `{items, chests}` · 400 · 401 · 403 · 404 (pas gagné, ou déjà ouvert) |
| `getArenaJournal` | `user`, `private_key` | 200 `{unseen, fights: [{nickname, at, held, points, heroes}]}` · 401 · 403 |
| `getArenaRanking` | `user`, `private_key` | 200 `{weekEndsIn, points, chests, rank, ranked, attacksToRank, players, prizes}` · 401 · 403 |
| `startMine` | `user`, `private_key`, `character` | 200 `{mine, character, depths, cargo: {itemLoad, boats: [{name, maxLoad, rate}]}}` (voir « La mine ») · 400 · 401 · 404 (personnage non recruté) · 409 (personnage en expédition) |
| `finishMine` | `user`, `private_key`, `mine`, `plants`, `ore`, `monsters`, `chests`, `chestDepths` (facultatif) | 200 `{items, ore, plant, loot, monsters, chests, bill, fullPrice, left, money, materials}` (`ore` et `plant` : totaux, `loot` : le détail par matière) · 400 · 401 · 404 (pas la dernière partie du joueur) |
| `getPortals` | — | 200 `{portals: [{id, name, image, cost, currency, multi, pity, tokens, discountCost, rates, characters}]}` (portails activés ; `cost` en `currency` : `gems` ou `money` ; `discountCost` : prix du tirage de la promo du jour, `null` sans promo) |
| `recruit` | `user`, `private_key`, `portal`, `count` (1 ou `multi`, 1 par défaut), `discount` (facultatif, `true` : le tirage de la promo du jour, avec `count` 1) | 200 `{draws, currency, gems ou money, tokens, tokensEarned, pity, characters}` · 401 · 402 `{currency, gems ou money}` (solde insuffisant) · 404 (portail inconnu ou désactivé) · 409 (pas de promo, ou déjà prise aujourd'hui ; rien n'est débité) |
| `getSummons` | `user`, `private_key` | 200 `{tokens, pity: {"<portail>": tirages}, discounts: [portails dont la promo du jour reste à prendre], characters: [{num, name, nameEn, namePt, rank, price, copies, maxCopies, stars, starsAt, nextStarIn}], convertedTokens}` (voir « Jetons et échange » et « Doublons en trop ») · 401 |
| `conversionSeen` | `user`, `private_key` | 200 (le joueur a lu le message de conversion : `convertedTokens` repasse à 0) · 401 |
| `exchangeCharacter` | `user`, `private_key`, `num`, `copies` (les exemplaires que le joueur croit avoir) | 200 `{draw, price, tokens, summons, characters}` · 400 · 401 · 402 (pas assez de jetons) · 404 (pas échangeable) · 409 (`copies` a changé) · 410 (au maximum) ; ces quatre refus avec `{price, tokens, summons}`, sans rien débiter |
| `getQuests` | `user`, `private_key` | 200 `{claimable, daily, weekly}` (voir « Quêtes ») · 401 |
| `claimQuest` | `user`, `private_key`, `quest` (ou `daily_bonus`) | 200 `{quest, money, gems, reward: {money, gems, items, xpBoostMinutes}, quests, xpBoost}` · 401 · 404 (quête absente des tableaux du joueur) · 409 (quête non terminée ou déjà récupérée) |
| `getGifts` | `user`, `private_key` | 200 `{count, gifts}` (voir « Boîte à cadeaux ») · 401 |
| `claimGift` | `user`, `private_key`, `gift` (id) | 200 `{gift, title, titleEn, titlePt, money, gems, reward: {money, gems, items}, gifts}` · 401 · 404 (pas un cadeau du joueur) · 409 (déjà récupéré) · 410 (expiré) |
| `getTutorial` | `user`, `private_key` | 200 `{step, done, character, floors, recruitCost}` (voir « Tutoriel ») · 401 |
| `setTutorialStep` | `user`, `private_key`, `step` (0 à 7) | 200 comme `getTutorial` (une étape déjà dépassée ne change rien) · 400 · 401 |
| `startTutorialExpedition` | `user`, `private_key` | 200 comme `startExpedition`, plus `location` · 401 · 409 (tutoriel au-delà de l'expédition, ou Kentucky déjà parti) |
| `tutorialRecruit` | `user`, `private_key`, `portal` | 200 comme `recruit`, payé en or · 401 · 402 `{currency, money}` · 404 (portail) · 409 (tutoriel au-delà de l'invocation) |
| `getShowcase` | `user`, `private_key` | 200 `{places: 10, items: {"<place>": objet}}` (voir « Vitrine ») · 401 |
| `exposeItem` | `user`, `private_key`, `place` (1 à 10), `item` (id) | 200 comme `getShowcase` · 400 · 401 · 404 (objet absent de l'inventaire, équipé ou déjà exposé ailleurs) · 422 (ni équipement ni trésor) |
| `removeExposedItem` | `user`, `private_key`, `place` | 200 comme `getShowcase` (place vide : rien ne change) · 400 · 401 |
| `getStamps` | `user`, `private_key` | 200 `{map, location, stamps, available, resetIn, won, lots, wheel}` (voir « Tampons ») · 401 |
| `claimStamp` | `user`, `private_key`, `map`, `stamp` (1 à 7) | 200 comme `getStamps`, plus `{stamp, reward: {money, gems, materials, items}, money, gems, materials}` · 400 · 401 · 409 avec le chemin à jour, comme `getStamps` (déjà tamponné aujourd'hui, ou le chemin a changé) |
| `healthcheck` | — | `{name, status, data, checks: [{name, status}]}` (checks de readiness : base, Redis) |
| `forceSync` | — | 200 `{startedAt, durationMs, syncedUsers, errors}` (administration, voir « Synchronisation forcée ») |
| `sendGift` | `title`, `titleEn` et `titlePt` (optionnels), `reward`, `players` (optionnel), `expiresInDays` (optionnel) | 200 `{batch, sent}` · 400 avec la raison (administration, voir « Boîte à cadeaux ») |
| `getSettings` | — | 200 `{maintenance: {enabled, active, reason, reasonEn, reasonPt, start, end}, minClientVersion, testClientVersion, updatedAt}` (administration, voir « Maintenance et version du client ») |
| `setMaintenance` | `enabled`, `reason` (obligatoire pour activer), `reasonEn` et `reasonPt` (anglais et portugais, facultatifs), `start`, `end` (ISO-8601, optionnels) | 200 les réglages · 400 avec la raison (administration) |
| `setMinClientVersion` | `version` (ex. `0.22`) | 200 les réglages · 400 (administration) |
| `setTestClientVersion` | `version` (ex. `0.32` ; vide : aucune) | 200 les réglages · 400 si elle n'est pas plus récente que `minClientVersion` (administration) |
| `listPortals` | — | 200 `{portals, characters, rankRates, multi}` (administration, voir « Recrutement ») |
| `savePortal` | `code`, `name`, `image`, `cost`, `currency`, `enabled`, `sortOrder`, `pityRank`, `pityDraws`, `tokens`, `dailyDiscount`, `characters: [{num, rate, featured, exchangeFrom}]` | 200 le portail · 400 avec la raison (administration) |
| `deletePortal` | `code` | 200 `{code}` · 404 (administration) |
| `getNews` | — | 200 `{news: [{code, category, title, titleEn, titlePt, summary, summaryEn, summaryPt, image, body, bodyEn, bodyPt, publishedAt}]}` : les articles publiés, dans l'ordre (voir « Nouveautés ») |
| `getNewsImage` | `id` | 200 `{id, mime, data}` (`data` en base64) · 400 · 404 (servie aussi pendant une maintenance : Maestro s'en sert) |
| `listNews` | — | 200 `{news}` : tous les articles, publiés d'abord, avec `published`, `sortOrder` et `updatedAt` (administration) |
| `saveNews` | `code`, `category`, `title`, `titleEn`, `titlePt`, `summary`, `summaryEn`, `summaryPt`, `image`, `body`, `bodyEn`, `bodyPt` | 200 l'article · 400 avec la raison (administration) : crée un article non publié, ou remplace le contenu sans toucher à la publication |
| `deleteNews` | `code` | 200 `{code}` · 404 (administration) |
| `publishNews` | `code`, `position` (dès 1, 1 par défaut) | 200 comme `listNews` · 400 (pas de contenu) · 404 (administration) : publie, republie ou déplace |
| `unpublishNews` | `code` | 200 comme `listNews` · 404 (administration) : l'article est gardé en archive |
| `saveNewsImage` | `mime`, `data` (base64) | 200 `{id, image: "upload:<id>", mime, bytes}` · 400 avec la raison (administration) |

Pendant une maintenance, toute requête du jeu reçoit **503** `{status: 503, message: <raison>, payload: {maintenance, retryAfter}}`
sans atteindre son handler (`retryAfter` : secondes jusqu'à la fin prévue, `null` sans fin prévue).

Un paramètre manquant ou invalide renvoie 400.

### Mode histoire
Chaque lieu de l'histoire est sur la carte d'une **région** (`engine.story.regions`) : pour l'instant une région par lieu (`mordak`, la mine ; `gardakan` ; `ondrakar` ; `vulkarak`, le volcan), chacune avec son propre brouillard de guerre. Les régions se **déverrouillent** l’une après l’autre : une région avec `unlock-after` (`gardakan` après `mordak`, `ondrakar` après `gardakan`, `vulkarak` après `ondrakar`) reste verrouillée tant que le joueur n’a pas terminé `engine.story.unlock-completed` cases (24, toute la carte) de la région d’avant. Une case est terminée (coche verte dans le jeu) quand elle est réussie et que son butin de base est tombé à `min-loot-percent` : 4 passages avec la configuration actuelle. Sa carte se lit, mais `digCase` et `startExpedition` y répondent 403 `{reason: "location_closed"}` (« The location is not available yet ») ; `getMap` renvoie `unlocked`, `unlockAfter`, `unlockProgress` (cases terminées de la région d’avant) et `unlockCompleted`. Les évènements et raids ne sont pas concernés. La carte est une grille de 6 colonnes × 4 lignes ; une case vaut `ligne × colonnes + colonne` (0 en haut à gauche). Le **village** (colonne 2, ligne 1 : case 8) est la seule case dévoilée au départ ; les joueurs existants partent aussi du village.

- **Brouillard de guerre** : une case n'est **terminée** que si son expédition va au bout (tous les étages, personnage debout). Elle dévoile alors ses 4 voisines haut, bas, gauche, droite (pas de diagonale). La carte se met à jour à l'ouverture du coffre (`generateItemsForUser` → `map: {region, case, completed, revealed, passes}`, `revealed` : les cases nouvellement dévoilées).
- **Choix de case obligatoire** : `startExpedition` exige `case_id`, une case dévoilée (403 sinon) qu'aucune expédition en cours n'explore (409 `case_busy`, jusqu'à l'ouverture du coffre). Les cases en cours se déduisent des expéditions de Redis.
- **Éclaireur** : c'est `digCase` (même prix, même rareté exacte qu'avant), refusé de même sur une case cachée ou en cours. Au plus un éclaireur par case et par expédition : la rareté est gardée jusqu'à l'envoi.
- **Dégression** : une case se refait indéfiniment, mais ses objets **de base** baissent de `loot-step-percent` (20 %) par passage déjà réussi, jusqu'à `min-loot-percent` (20 %) : 100, 80, 60, 40 puis 20 % (arrondi, au moins 1). Elle ne remonte jamais. Les objets des bonus ne baissent pas : ceux que la rareté de l'éclaireur ajoute (`itemCount(rareté) − itemCount(0)`), ceux des compétences et porte-bonheur du personnage, et celui de la carte au trésor ; ils se cumulent.
- **Cartes au trésor** (`TreasureMaps`) : peu commune, rare, épique, légendaire (`graphics` 325 à 328, après les sprites et les skins ; ni équipables, ni forgeables, jamais tirées au hasard). Une expédition de l'histoire allée au bout en rapporte une avec les chances `engine.story.treasure-map-chances` (60, 25, 8, 2 ‰ : environ 1 sur 10). Donnée à l'envoi (`treasure_map`), sur toute case dévoilée, même déjà faite, elle est consommée tout de suite (supprimée de Redis, et de la base si elle y est) et ajoute au coffre du dernier étage atteint un objet **de sa rareté**. Une seule par expédition ; perdue si le personnage tombe au premier étage.
- **Origine des objets** : dans `generateItemsForUser`, un objet dû à un bonus porte `origin` : `scout` (éclaireur), `character` (compétences, porte-bonheur) ou `treasure_map` ; l'expédition garde ces origines (`origins`) depuis l'envoi.
- **`getMap`** : `{region, columns, rows, village, cases: [{case, revealed, completed, passes, lootPercent, exploring, rarity}]}` ; une case cachée ne donne que `{case, revealed: false}`, `rarity` est celle de l'éclaireur sur ce lieu (null : pas d'éclaireur).
- **Tutoriel** : l'expédition du tutoriel explore le village ; à son retour, les 4 cases autour se dévoilent.
- **Persistance** : la carte de chaque région vit dans la session Redis (`treasure_inc.story.<publicKey>`), écrite dans la table `user_story_maps` (`state` jsonb `{revealed, passes}`, une ligne par joueur et région) par la synchronisation (`sync`), comme l'équipement. Migration : `V024__story_maps.sql`.

### Cache « write-behind »
L'état chaud des sessions de jeu (solde d'or et de gemmes, inventaire, équipement des personnages, vitrine, tampons) vit dans **Redis** pour des temps de réponse très faibles.
Un **job planifié** (Quarkus Scheduler) écrit périodiquement en base les sessions modifiées, puis évince les sessions inactives.
Le compromis est assumé : peu d'écritures en base pendant le jeu, et une fenêtre de resynchronisation bornée et configurable.

Un objet généré reçoit tout de suite son **id définitif**, pris dans la séquence PostgreSQL `items_id_seq` : il ne change pas quand l'objet est écrit en base, et le client peut le vendre avant comme après la synchronisation.
Pour ne pas solliciter la base à chaque génération, les ids sont réservés **par blocs** (`engine.items.id-block-size`, 100 par défaut) en un seul appel (`nextval` sur un `generate_series`) ; ceux qui ne servent pas tout de suite attendent dans une liste Redis partagée par toutes les instances.

Une synchronisation interrompue (panne entre l'insertion en base et la mise à jour de Redis) est simplement rejouée : les objets déjà écrits sont ignorés. Avant d'écrire, les ids concernés sont notés dans la liste Redis (`insertingIds`) : si le joueur en vend un entre-temps, sa ligne est aussi supprimée de la base.

**Textes d'un objet : des clés, jamais du texte.** Le moteur ne stocke ni ne renvoie de français : `name` est la clé d'un
nom (`noun.babiole`) ou d'un nom entier (`item.tutorial.map.name`), `adjective` celle de son adjectif (`adj.terne`,
`adj.insignifiant.f` quand le nom est féminin et que l'adjectif a une forme féminine) ou `null`, `description` celle de
sa description (`item.desc.common.3` : le 4ᵉ texte de la rareté). Ce sont des clés du `strings.csv` du client, qui compose
le texte dans la langue de l'appareil (`L.ItemName`, `L.ItemDescription`). Les listes de `ItemCatalog` gardent le français
du catalogue, dont `tools/i18n-names.js` du client tire les clés et le texte français de `strings.csv` : y ajouter à la fin
seulement, l'indice d'une description est stocké. Un mot ajouté demande son anglais dans cet outil (`--check` échoue sinon).
Colonnes `items.name`, `items.adjective`, `items.description` ; bases existantes : `V015__item_text_keys.sql`.

En base, `items.description` ne garde que l'indice (`3`) : le moteur recompose `item.desc.<rareté en minuscules>.3` à la
lecture. Une clé qui ne suit pas ce modèle (tutoriel, ou rareté différente de celle de l'objet) est gardée entière.
Changer la rareté d'un objet à la main en base lui donne donc la description de même indice dans la nouvelle rareté
(modulo la taille de sa liste). Bases existantes : `V020__item_description_index.sql`, après le déploiement du moteur.

Un objet **modifié** dans Redis (forgé, voir « Forge ») est noté dans `modifiedIds` : après les insertions, la
synchronisation réécrit sa ligne en base (nom, adjectif, description, sprite, prix, rareté, `stats` : `Repository.updateAll`). Un
objet encore en attente d'insertion est inséré tel qu'il est devenu, et la mise à jour qui suit ne change rien. Un id ne
quitte `modifiedIds` que si l'objet n'a pas encore changé pendant l'écriture ; un objet vendu en sort aussitôt. Tant que
la liste a des insertions ou des modifications en attente, elle est gardée dans Redis sans expiration.

#### Synchronisation forcée
La requête `forceSync` écrit **tout de suite** en base chaque session qui a des changements en attente (`dirty`), sans attendre `engine.sync.max-age`, et n'évince rien.
Chaque joueur est traité sous son verrou, sur une copie fraîche de la session, exactement comme par le job planifié ;
un joueur en erreur est compté dans `errors` et repris par les passages suivants du job.
Elle est envoyée par **Maestro** (`POST /admin/sync`) directement sur le canal Redis des requêtes : l'API ne relaie que les requêtes du jeu, un joueur ne peut donc pas la déclencher.

#### Compteur de charge
Chaque requête reçue est comptée dans Redis, par tranche de 10 secondes (`treasure_inc.stats.requests.<epochSeconde / 10>`, expiration 2 minutes), par toutes les instances du moteur.
Maestro additionne les six dernières tranches complètes pour donner le nombre de requêtes par minute (`GET /admin/status`).
Le comptage est « au mieux » : une erreur Redis est journalisée et ne retarde jamais la requête.

### Cohérence et concurrence
- **Verrou distribué par joueur** sur Redis (acquisition atomique, libération réservée au propriétaire, expiration de sécurité) : les actions d'un même joueur sont sérialisées, même avec plusieurs instances du moteur.
- La synchronisation travaille toujours sur une copie fraîche de la session, sous verrou, et sait réconcilier les objets créés ou vendus pendant l'écriture.
- Parcours incrémental du cache (jamais tout chargé en mémoire).

### Clés des joueurs
Un joueur est identifié par une **clé publique** (11 chiffres) et s'authentifie avec une **clé privée** (30 caractères
alphanumériques tirés par `SecureRandom`). La clé privée n'est renvoyée qu'une fois, en clair, par `createUser` ; le
moteur ne la stocke jamais en clair (`PrivateKeyHash`) :

- **En base**, `users.private_key` contient `sha256$<sel>$<hash>` : un sel de 16 octets aléatoires propre à chaque
  joueur, et `SHA-256(sel || clé)`, tous deux en hexadécimal (104 caractères). Pour authentifier, le moteur lit le
  joueur par sa clé publique puis compare le hash en temps constant (`MessageDigest.isEqual`).
- **Pourquoi un SHA-256 salé et pas PBKDF2 ou bcrypt** : un hachage lent sert à freiner la recherche exhaustive d'un
  secret faible (un mot de passe). Ici la clé est un aléa d'environ 178 bits (30 caractères parmi 62) : aucune
  recherche exhaustive n'est envisageable, lente ou non, et un hachage lent ne ferait que coûter du CPU à chaque
  authentification (chaque requête hors cache). Le sel rend chaque valeur stockée unique : pas de table précalculée,
  pas de lien entre deux joueurs ni entre la base et Redis.
- **Dans Redis**, la session (`treasure_inc.users.logged`, champ `keyHash`) garde le même format, avec son propre sel.
  Le `keyHash` était jusqu'ici un SHA-256 non salé : vu l'entropie de la clé ce n'était pas une faiblesse exploitable,
  mais saler coûte un hachage par session et donne un seul format à tout le moteur. Une session écrite par un moteur
  plus ancien (hash non salé) est encore acceptée et resalée à sa prochaine utilisation ; connaître ce hash ne suffit
  pas à se connecter (seul le hash de la clé donnée lui est comparé). Une session dure au plus 1 h d'inactivité.
- **Transition** : le moteur accepte encore une clé en clair en base (compte antérieur au script) et la remplace par
  son hash à la connexion suivante. `src/main/resources/db/migration/V010__private_key_hash.sql` hache toutes les clés
  restantes (pgcrypto pour le sel), élargit la colonne et interdit ensuite toute valeur en clair (contrainte
  `users_private_key_hashed`). Ordre de déploiement : moteur (et Maestro) d'abord, puis le script ; un moteur plus
  ancien ne saurait plus authentifier personne après le script.

### Pseudos

Chaque joueur a un pseudo, tiré au sort par le moteur : un titre et un mot de `src/main/resources/pseudos.csv`
(`type,cle,fr,en,pt`). Le moteur ne connaît que les clés : le pseudo est `comtesse.radis`, que le client traduit. Une clé
déjà attribuée doit rester dans le fichier. Colonnes de `users` (`V033__nicknames.sql`) : `nickname` (unique),
`nickname_changes` et `nickname_proposal` (le tirage en attente d'un choix). Elles ne sont ni dans l'entité `User` ni
dans la session Redis : la synchronisation ne doit pas les réécrire.

- `login` et `createUser` ajoutent à `user` : `nickname`, `nicknameChangesLeft` et `nicknameProposal` (`null` si
  aucun tirage n'attend). Un compte sans pseudo en reçoit un à ce moment, gratuitement.
- `drawNickname` (`user`, `private_key`) tire un autre pseudo et répond ces trois champs. Le tirage compte même si le
  joueur garde l'ancien : `engine.nicknames.max-changes` (3) pour toute la vie du compte, puis `410`. Tant que le
  joueur n'a pas choisi, la même proposition est rendue, sans nouveau décompte.
- `chooseNickname` (`take` : `true` pour prendre la proposition, `false` pour garder l'ancien) répond ces trois champs.
- Deux joueurs n'ont jamais le même pseudo : la base le refuse et le moteur retire. Après 8 tirages déjà pris, il ajoute
  un numéro (`comtesse.radis.2`) ; de même si un autre joueur a reçu la proposition entre le tirage et le choix.

### Stack réactive
Tout le moteur est **non bloquant** : Mutiny, Vert.x, Hibernate Reactive Panache et client PostgreSQL réactif.
Les accès aux données sont derrière des interfaces (cache, dépôt, verrou), ce qui rend les services testables sans infrastructure.

### Génération procédurale
Les objets trouvés en expédition sont générés à partir de catalogues de textes et d'une table de rareté pondérée, avec gestion de l'accord grammatical (genre, articles) en français.

### Expéditions
Les lieux et leur niveau se déclarent dans `engine.expeditions.locations` : ajouter un lieu revient à ajouter une ligne, plus l'asset correspondant dans le client.

- **Creusage d'une case (l'éclaireur)** : le premier appel paie `engine.expeditions.dig-cost` (le coût envoyé par le client est ignoré) et tire une rareté de 0 à 4. Tant qu'aucune expédition n'est envoyée sur cette case, recreuser la case renvoie la même rareté gratuitement ; l'envoi n'oublie que la case envoyée.
- **Envoi** : coût = `étages × 100 × niveau du lieu`. L'expédition est gardée dans Redis jusqu'à l'ouverture de son coffre.
- **Coffre** : il ne s'ouvre qu'une fois. Son nombre d'objets est fixé à l'envoi :

```
n = min(15, max(1, round(étages × (0,5 + 0,25 × niveau) × (1 + 0,25 × rareté))))
```

### Équipements et personnages

**Objets équipables.** Chaque objet généré a `engine.items.equipable-chance` % de chance (5 par défaut) d'être un équipement.
Ses caractéristiques tiennent dans un seul champ JSON, la colonne `items.stats` (`jsonb`, `NULL` pour un objet ordinaire) :

```json
{ "slot": 3, "for": 5, "luk": 2, "spe1": "finish_him_1", "spe2": "sharp_1" }
```

| Clé | Sens |
|---|---|
| `slot` | numéro de l'emplacement où l'objet s'équipe (tableau ci-dessous) |
| `for`, `con`, `agi`, `luk` | force, constitution, agilité et chance ajoutées au personnage |
| `spe1`, `spe2`… | identifiants de compétences définies dans le moteur (`Equipment.Skill`), avec leur niveau : `sharp_1` |

Le client ne reçoit que l'identifiant d'une compétence : il affiche sa propre description.

**Niveaux.** Une compétence est une *famille* (`riposte`) et un *niveau* (`1`) : l'identifiant d'un niveau est `riposte_1`.
Il n'existe pour l'instant qu'un niveau par famille. Les chiffres d'une compétence (25 % de chance de riposte, 20 % de
renvoi des épines, les durées, les intervalles…) sont ceux de son niveau, dans `skills.csv` : une version plus
forte, par exemple une riposte à 30 %, est une ligne de plus (`RIPOSTE_2(Family.RIPOSTE, 2)`, et ses valeurs dans `skills.csv`) que l'on donne à un
nouvel objet ou à un nouveau personnage, sans toucher aux règles de combat, qui demandent la famille et lisent les
chiffres du niveau que le personnage a (le plus haut, s'il en a plusieurs). Les évènements des combats envoyés au client
portent l'identifiant de la **famille** (`riposte`), pas celui du niveau. Un identifiant sans niveau (`riposte`), lu en
base ou envoyé par un ancien client, vaut le niveau 1 ; un identifiant inconnu est ignoré (c'est ainsi que `breakable`,
retirée, ne gêne plus : `V022__remove_breakable.sql` l'enlève des objets).

| Compétence | Effet |
|---|---|
| `luck_charm` | à l'ouverture du coffre, chaque objet porté par le personnage de l'expédition a 25 % de chance d'ajouter un objet |

Les autres compétences servent en combat : voir « Obstacles et combats ». Un équipement porte une compétence d'autant
plus souvent qu'il est rare (commun 10 %, peu commun 20 %, rare 35 %, épique 60 %, légendaire 100 %), et une fois sur
cinq une seconde. Chaque compétence ne se trouve que sur les familles d'objets qui lui vont (`finish_him` sur une épée,
`ambush` sur des bottes…).

**Emplacements.** Les numéros sont stockés en base et connus du client : ils ne changent jamais.

| N° | Emplacement | Objets | Caractéristique |
|---|---|---|---|
| 1 | Tête | casques | constitution |
| 2 | Armure | armures | constitution |
| 3 | Arme | épées | force |
| 4 | Bouclier | boucliers | constitution |
| 5 | Bottes | bottes | agilité |
| 6 | Gants | gants | force |
| 7 | Anneau | anneaux | chance |
| 8 | Amulette | amulettes | chance |
| 9 | Talisman | talismans | chance |

Un équipement reçoit le nom et un des sprites de sa famille (`Equipment.Kind`) : ceux de la planche d'objets du client
(les 181 premiers identifiants) et 16 skins par famille que le client dessine lui-même (`ItemArt.cs`, identifiants
181 à 324, dans l'ordre des familles). `engine.items.graphics-count` (325) est le nombre total de sprites du client ;
un objet ordinaire ne reçoit qu'un sprite de la planche. La valeur de sa caractéristique dépend de sa rareté :
commun 1-5, peu commun 4-10, rare 8-18, épique 15-30, légendaire 30-50.

**Forge.** Le joueur peut rendre équipable un objet ordinaire (`stats` nul) de son inventaire, contre de l'or
(`forgeItem`). C'est la grande dépense du jeu : l'or s'accumule (environ 14 000 par expédition de 10 étages à Mordak,
68 000 à Bobafett) et n'avait presque aucun usage.

- **Résultat.** L'objet devient un équipement exactement comme un objet généré de sa rareté : une famille
  (`Equipment.Kind`, donc un emplacement) tirée au hasard, puis le nom et un sprite de cette famille et des
  caractéristiques tirées par `Equipment.randomStats` (valeur selon la rareté, compétence d'autant plus fréquente que
  l'objet est rare). Il **garde son id, sa rareté, son prix de vente et sa description**. Il prend le nom de sa famille
  (« épée brillante » plutôt que « babiole brillante ») : dans l'équipe et l'inventaire, un équipement se reconnaît à
  son nom et à son sprite, et un nom de bibelot sur une épée serait trompeur ; la description garde la trace de ce
  qu'il était. Le prix de vente ne change pas : forger puis vendre ne rapporte rien.
- **Coût** (`engine.forge.costs`, en or, selon la rareté de l'objet) :

| Rareté | Coût | Valeur de l'objet | Ordre de grandeur |
|---|---|---|---|
| commun | 10 000 | 1 000-1 999 | moins d'une expédition complète à Mordak |
| peu commun | 25 000 | 2 000-3 998 | ~2 expéditions à Mordak |
| rare | 75 000 | 5 000-9 995 | ~1 expédition complète à Bobafett |
| épique | 500 000 | 20 000-39 980 | ~7 expéditions à Bobafett |
| légendaire | 2 000 000 | 100 000-199 900 | ~30 expéditions à Bobafett |

  Chaque palier coûte de 5 à 15 fois la valeur de l'objet jusqu'à rare, de 10 à 25 fois au-delà :
  vendre le butin et forger l'objet choisi reste un vrai sacrifice, et un équipement légendaire forgé (caractéristique 30-50, une compétence assurée) reste un objectif de long
  terme. Le client lit la grille avec `getForgeCosts` : il n'a aucun prix en dur.
- **Matières** (`engine.forge.recipes`, `ForgeRecipes`), en plus de l'or. La rareté donne la qualité et la quantité, la
  famille donne la matière. À partir d'épique (`both-from`), chaque famille demande les deux : celle qu'elle n'utilise
  pas s'ajoute, à `secondary-percent` de la quantité.

| Rareté | Qualité | Quantité | Casque | Bottes | Armure |
|---|---|---|---|---|---|
| commun | 1 | 2 | 2 lingots | 2 tissus | 2 lingots, 1 tissu |
| peu commun | 2 | 4 | 4 lingots | 4 tissus | 4 lingots, 2 tissus |
| rare | 4 | 6 | 6 lingots | 6 tissus | 6 lingots, 3 tissus |
| épique | 5 | 8 | 8 lingots, 4 tissus | 8 tissus, 4 lingots | 8 lingots, 4 tissus |
| légendaire | 7 | 10 | 10 lingots, 5 tissus | 10 tissus, 5 lingots | 10 lingots, 5 tissus |

  Épée et bouclier comme le casque, gants comme les bottes ; anneau et amulette demandent la moitié des lingots,
  talisman la moitié du tissu. S'il manque une matière : 412, et rien n'est pris, ni or ni matière.
- **Lingots et tissu** (`refineMaterial`, `Refinery`) : 10 `ore_N` donnent 1 `ingot_N`, 10 `plant_N` donnent 1 tissu,
  sans or. Les 14 plantes vont par deux : `plant_1` et `plant_2` donnent `cloth_1`, `plant_13` et `plant_14` `cloth_7`. Les
  deux plantes d'une paire ne se mélangent pas dans une même fabrication.
- **Règles.** Sous le verrou du joueur : 401 mauvaise clé, 404 objet absent de ses objets, 409 objet déjà équipable
  (un objet porté l'est forcément), 402 `{money, cost}` si l'or manque (rien n'est pris). Sinon l'or est retiré de la
  session, l'objet est remplacé dans la liste Redis et noté dans `modifiedIds` : la synchronisation l'écrit en base
  (voir « Cache write-behind »), qu'il y soit déjà ou pas encore. La réponse donne l'objet forgé (`item`, au format de
  `getItems`), le nouveau solde (`money`) et le prix payé (`cost`).

**Personnages.** Les personnages du jeu sont définis dans le moteur (`CharacterCatalog`) : un numéro, un nom, un rang et
des caractéristiques propres (force, constitution, agilité, chance). Les personnages de rang D et C n'ont aucune
compétence à eux ; un B en a 1, un A 2, un S 3, un SS 4 et un SSS 5. Chaque joueur commence avec les `engine.characters.count` premiers (3) et recrute les autres
(voir « Recrutement »). Ses personnages sont dans la table `characters` (`user_id`, `num`, `equipment`, `copies`, `xp`) : `num` est le
numéro du personnage dans le catalogue, `copies` le nombre de fois où il a été obtenu, `xp` l'expérience qu'il a gagnée.
La colonne `equipment` (`jsonb`) ne contient que l'id de l'objet par numéro d'emplacement :

```json
{ "2": 812, "3": 640 }
```

- Un objet équipé reste un objet du joueur, mais il quitte l'inventaire : `getItems` ne le renvoie plus et `sellItems` le refuse.
  Le retirer, ou équiper un autre objet au même emplacement, le remet dans l'inventaire.
- `equipItem` accepte aussi un objet porté par un autre personnage du joueur : il lui est retiré et change de porteur en une
  seule fois, sans passer par l'inventaire ; celui qu'il remplace, lui, y retourne. Si l'un des deux personnages est en
  expédition (raid compris, jusqu'à l'ouverture du coffre) : 409, et rien ne change.
- Comme pour le reste, toute modification est faite dans Redis (`treasure_inc.characters.<publicKey>`) sous le verrou du joueur ;
  la synchronisation l'écrit en base plus tard.
- `getCharacters`, `equipItem` et `unequipItem` répondent avec tous les personnages du joueur :
  `[{num, name, rank, stats: {for, con, agi, luk}, skills, combat, level, xp, xpNext, copies, expeditionId, equipment: {"<slot>": {objet}}}]`.
  `stats` sont les caractéristiques du personnage à son niveau, sans son équipement, et `skills` ses compétences
  propres. `combat` est ce qu'il vaut en combat, équipement compris : `{hp, attack, defense, interval, crit, dodge}`.

**Personnages et expéditions.** Une expédition est menée par un personnage (`character`), indisponible jusqu'à l'ouverture de son coffre :
il ne peut ni mener une autre expédition ni changer d'équipement (409). Quand tous les personnages sont partis, plus rien ne peut être creusé ni envoyé.

### Niveaux et expérience

Chaque personnage a un **niveau**, de 1 à 100, et gagne de l'**expérience** en menant des expéditions. Les règles sont dans `Leveling`.

- **Gain.** À l'ouverture du coffre, le personnage de l'expédition gagne
  `étages × engine.expeditions.xp-per-floor (10) × niveau du lieu × (1 + 0,25 × rareté)` points (arrondi à l'entier inférieur) :
  de 10 points pour un étage à Mordak à 800 pour dix étages à Vulkarak sur une case légendaire. Le montant est fixé à l'envoi
  et renvoyé par `startExpedition` (`xp`).
- **Niveaux.** Passer du niveau `n` au suivant demande `100 × n` points : chaque niveau est plus long que le précédent
  (100 points pour le niveau 2, 9 900 pour le niveau 100, 495 000 en tout). Au niveau 100 un personnage ne gagne plus rien.
- **Caractéristiques.** Chaque niveau gagné donne des points de caractéristique, d'autant plus que le rang est élevé :
  1 pour un D, 2 pour un C, 3 pour un B, 4 pour un A, 5 pour un S, 6 pour un SS, 7 pour un SSS. Ils sont répartis un par un
  entre la force, la constitution, l'agilité et la chance, en proportion des caractéristiques d'origine du personnage : il garde son profil.
- **Stockage.** Seul le total des points gagnés est stocké (`characters.xp`, et `xp` dans Redis) : le niveau et les
  caractéristiques s'en déduisent.

`generateItemsForUser` renvoie, à côté des objets, ce que l'expédition a rapporté à son personnage
(`null` pour une expédition sans personnage) :

```json
"xp": { "character": 2, "gained": 150, "levelBefore": 1, "level": 2, "xp": 50, "xpNext": 200,
        "statsBefore": { "for": 2, "con": 3, "agi": 1, "luk": 1 }, "stats": { "for": 2, "con": 4, "agi": 1, "luk": 1 } }
```

`xp` est l'expérience acquise dans le niveau courant et `xpNext` ce que ce niveau demande (0 au niveau 100) ; ce sont les
mêmes champs que ceux d'un personnage. `gained` est ce qui a réellement été gagné (0 au niveau 100), bonus d'expérience compris.

### Bonus d'expérience

Tant qu'un **bonus d'expérience** dure, les personnages gagnent `engine.xp-boost.factor` (× 1,5) fois l'expérience des
expéditions dont le coffre est ouvert (arrondi à l'entier le plus proche). C'est l'ouverture du coffre qui compte, pas
l'envoi. Le code est dans le paquet `boost` (`XpBoostService`).

- **Potion d'XP.** Un objet ordinaire (sans stats), reconnu à son nom `item.xp_potion.name` (`XpPotion`), avec le sprite
  de la potion dorée (74) et la rareté `rare`. `useItem` la consomme (retirée de Redis et de la base) et donne
  `engine.xp-boost.potion-duration` (30 min) de bonus. Tout autre objet est refusé (422). Une expédition menée jusqu'au
  dernier étage a `engine.xp-boost.potion-chance` (20 ‰) de chances d'en rapporter une dans son dernier coffre.
- **Quêtes.** Chaque tableau quotidien a exactement une quête, tirée au hasard avec lui (jamais le `daily_bonus`),
  dont la récompense habituelle est remplacée par 30 min de bonus (`reward` : `money`, `items` et `gems` à 0, `xpBoostMinutes` à 30), utilisé tout de suite quand la quête est récupérée. Elle compte pour le `daily_bonus` comme les autres. Un tableau
  enregistré sans elle en reçoit une à sa lecture. Les quêtes hebdomadaires n'en donnent jamais.
- **Pas de cumul.** Un deuxième bonus n'augmente pas le facteur : sa durée s'ajoute à ce qui reste.
- **Stockage.** Seulement dans Redis, comme les quêtes : `treasure_inc.xp_boost.<publicKey>` = `<fin>|<depuis>` (ISO-8601),
  qui expire à la fin du bonus. Rien à écrire en base.
- **Client.** `login`, `useItem` et `claimQuest` renvoient `xpBoost` : `{factor, endsAt, remaining, duration}` (secondes
  restantes, et secondes entre la dernière prolongation et la fin, quand la barre est pleine), ou `null` sans bonus.

### Obstacles et combats

Le chemin d'un personnage dans une expédition est **entièrement décidé par le moteur à l'envoi** (`ExpeditionRun`) :
`startExpedition` le renvoie dans `run`, et le client le rejoue sans rien calculer.

**Reprise après un redémarrage du client.** À l'envoi, ce que le client montre d'une expédition (`run` ou `raid`,
`timing`, `floorsMs` : durée de chaque étage sans toucher l'écran, en ms) est gardé à part, dans
`treasure_inc.expedition_runs.<publicKey>`, jusqu'à l'ouverture du coffre. `login` le renvoie dans `user.expeditions`,
une entrée par coffre non ouvert, avec les mêmes champs que la réponse à l'envoi (sans `money`). Le client reprend à
l'étage qu'il avait atteint. Une expédition envoyée par un moteur plus ancien n'y figure pas.

**Obstacles.** Chaque étage a `engine.expeditions.obstacles.spots` (2) emplacements. Chacun a `barricade-chance` (15 %)
de chance de porter une barricade et `monster-chance` (15 %) de porter un monstre. Le coffre de fin d'étage a
`guardian-chance` (20 %) de chance d'être gardé par un **gardien** : un monstre plus fort (vie × 1,5, attaque × 1,2)
qui laisse le coffre en mourant.

- Une **barricade** ne fait que bloquer le personnage le temps qu'il la détruise :
  `solidité × intervalle d'attaque / attaque`, entre 1 et 20 secondes. Solidité : 25 × l'échelle de l'étage.
- Un **monstre** se combat. Il y en a dix (`Monster.KINDS`, du rat des mines au golem de pierre), chacun avec son profil.
  L'échelle de l'étage vaut `échelle du lieu × (1 + 0,12 × (étage − 1))` : un monstre moyen a
  `26 × échelle` points de vie et `2 + 4 × échelle` d'attaque.
  L'échelle du lieu (`Monster.LEVEL_SCALE`) dépend de son niveau : × 1 au niveau 1, × 8 au niveau 2, × 60 au niveau 3, × 95 au niveau 4.
  Le niveau 1 se fait avec un débutant ; le niveau 2 demande un personnage qui a pris des niveaux et porte un peu
  d'équipement (un rang B niveau 20 en équipement peu commun finit 10 étages environ 2 fois sur 3) ; le niveau 3
  demande un haut niveau et un bon équipement (un rang SS niveau 70 en équipement épique finit 10 étages 9 fois sur 10,
  un rang S niveau 50 en épique environ 1 fois sur 7) ; le niveau 4 (Vulkarak)
  demande le niveau maximum et le meilleur équipement (un rang SS niveau 100 en équipement légendaire finit 10 étages
  environ 8 fois sur 10, le même en épique 9 fois sur 20, un SS niveau 70 en épique 1 fois sur 5). Les évènements et les
  raids s'arrêtent au niveau 3 (`GameEvent.MAX_LEVEL`) : cette échelle ne les concerne pas.

**Le personnage en combat** (`Fighter`), équipement compris :

| Valeur | Formule |
|---|---|
| Points de vie | 60 + 8 × constitution |
| Attaque | 6 + 2 × force |
| Défense | constitution — un coup reçu fait `attaque × 100 / (100 + 3 × défense)`, au moins 1 |
| Vitesse | une attaque toutes les `2000 / (1 + 0,05 × agilité)` ms, 400 ms au plus vite |
| Critique | 5 % + 1 point pour 2 de chance, 50 % au plus ; un coup critique fait 150 % des dégâts |

**Combat** (`Combat`). Il est automatique : chacun frappe à son rythme jusqu'à la mort de l'un des deux (un combat de
plus de 2 minutes est perdu). Le personnage **garde ses blessures** d'un combat au suivant. Si ses points de vie tombent
à zéro, l'**expédition s'arrête** : il ne rapporte que la part des étages terminés
(`objets × étages terminés / étages`, de même pour l'expérience) — rien du tout s'il meurt au premier étage.

**Compétences.** Un personnage a les siennes et celles de son équipement. Les valeurs diffèrent selon la source : la
première est celle du **personnage**, la seconde celle d'un **objet**. Quand la valeur d'un objet n'est pas précisée, c'est celle du personnage. Une compétence est une famille et un niveau (voir « Niveaux » plus haut) : un personnage qui en a plusieurs niveaux garde le plus haut. Les identifiants ci-dessous sont ceux des familles ; ceux des niveaux ajoutent `_1`. Une compétence active ne compte qu'une fois : le
personnage qui l'a lui-même utilise ses valeurs, sinon celles de ses objets. Une compétence passive du personnage compte
une fois, et chaque objet équipé qui la porte ajoute sa valeur.

| Active (utilisée en combat selon les circonstances) | Perso / objet |
|---|---|
| `finish_him` | l'ennemi a moins de 20 % / 10 % de ses points de vie : attaque critique à 2× / 1,5× dégâts (1 fois par combat) |
| `engagement` | au début du combat : défense +10 % / +5 % pendant 5 s |
| `second_wind` | à 30 % de vie ou moins : récupère 25 % / 10 % de sa vie (1 fois par combat) |
| `berserk` | à 50 % de vie ou moins : attaque 30 % / 10 % plus vite pendant 6 s (1 fois par combat) |
| `riposte` | après un coup reçu : 10 % de chance de frapper aussitôt, à 50 % / 20 % des dégâts |
| `shield_bash` | chaque attaque a 25 % de chance d'étourdir l'ennemi 1,5 s ; pas deux fois en moins de 8 s |
| `double_strike` | une attaque sur 4 / 10 frappe deux fois |
| `ambush` | au début du combat : une attaque à 150 % de dégâts (sur les épées seulement) |
| `poison` | toutes les 10 s, une attaque empoisonne : 30 % de l'attaque par seconde pendant 5 s (pas sur les anneaux) ; le personnage seul l'applique aussi sur 25 % de ses attaques |
| `last_stand` | le premier coup fatal de l'expédition laisse 1 point de vie, puis rien ne blesse pendant 6 s |
| `war_cry` | au début du combat : attaque de l'ennemi −10 % pendant 6 s |
| `drain` | toutes les 6 s, s'il est blessé : une attaque qui rend en vie 2 % / 1 % des dégâts infligés (1 au moins) |

| Passive (toute la durée de l'expédition) | Perso / objet (par objet) |
|---|---|
| `tough` | points de vie +2 % / +1 % |
| `sharp` | attaque +2 % / +1 % |
| `swift` | vitesse d'attaque +2 % / +1 % |
| `thick_skin` | défense +2 % / +1 % |
| `keen_eye` | chance de critique +5 points / +1 point |
| `demolisher` | barricades détruites 2× plus vite |
| `regeneration` | récupère 10 % / 2 % de sa vie à la fin de chaque étage |
| `thorns` | renvoie 5 % / 2 % des dégâts reçus |
| `looter` | chaque monstre vaincu a 20 % / 5 % de chance d'ajouter un objet au coffre |
| `dodge` | 10 % / 2 % de chance d'esquiver une attaque |

**Code des compétences.** Chaque famille est une classe du paquet `combat.skill`, qui hérite de `SkillEffect` et agit aux
moments qui la concernent (début du combat, attaque, coup reçu, vie basse, temps qui passe, ennemi vaincu, fin d'étage).
La même classe sert en expédition, en raid et en arène. Seules les **valeurs** changent selon la source (personnage ou
objet) et le mode (PvE ou PvP) : elles sont dans `src/main/resources/skills.csv`
(`family,level,source,pve,pvp`). Une valeur PvP absente reprend la valeur PvE ; une valeur qu'un mode ne fixe pas vaut
0 et l'effet correspondant ne fait rien (`demolisher`, `regeneration`, `looter` et `luck_charm` ont ainsi un effet
propre au PvP). Les tests `CombatReferenceTest` et `ExpeditionReferenceTest` comparent des combats à tirage fixe à une
référence enregistrée avant cette organisation : ne la réécrire que si une règle PvE change volontairement.

**Format de `run`.** Les étages s'arrêtent à celui où le personnage est mort.

```json
"run": { "maxHp": 84, "floorsCompleted": 1, "dead": true, "floors": [
  { "healed": 0, "hpEnd": 61, "encounters": [
    { "type": "barricade", "position": 33, "hp": 25, "duration": 3105 },
    { "type": "monster", "position": 66, "hp": 18, "duration": 3400,
      "monster": { "kind": "rat", "name": "Rat des mines", "hp": 18, "attack": 4, "defense": 0, "interval": 1200 },
      "fight": { "win": true, "duration": 3400, "hpStart": 84, "hpEnd": 61, "events": [
        { "t": 1200, "type": "hit", "by": "m", "amount": 4, "hp": 80, "monsterHp": 18 },
        { "t": 1700, "type": "hit", "by": "c", "skill": "finish_him", "amount": 14, "crit": true, "hp": 80, "monsterHp": 4 } ] } } ] } ] }
```

`type` d'une rencontre : `barricade`, `monster` ou `guardian` ; `position` va de 0 (début de l'étage) à 100 (le coffre).
`type` d'un événement : `hit`, `heal`, `dodge` ou `skill` (compétence utilisée sans coup) ; `by` vaut `c` (personnage)
ou `m` (monstre) ; `hp` et `monsterHp` sont les points de vie après l'événement.

Seul le résultat est gardé dans Redis avec l'expédition (`floorsCompleted`, `bonusItems`) : le détail des combats n'est
envoyé qu'une fois, dans la réponse de `startExpedition`.

### Raids

Un évènement de type `raid` (champ `kind` de `game_events`, `expedition` par défaut) n'a pas d'étages : un **groupe** de
`partySize` personnages différents (3 pour l'instant, 6 au plus) affronte ensemble un **boss** (`boss`), en un seul
combat (`RaidCombat`), décidé par le moteur à l'envoi comme une expédition. Les personnages du groupe sont tous occupés
jusqu'à l'ouverture du coffre. Trois raids : « Raid à Gardakan » (`V021__raids.sql`), « Raid du Poule-phoque »
(`V031__raid_poule_phoque.sql`) et « Raid du Crabe-coffre » (`V040__raid_crabe_coffre.sql`).

- **Le boss** (`Boss`) : Fulbubulg le terrible (`fulbubulg`), troll des cavernes. Sa vie, son attaque et sa défense sont
  en pourcentage d'un monstre moyen du premier étage du niveau du raid (1 813 %, 67 %, 67 %) ; sa vie est donnée pour
  3 personnages et suit la taille du groupe. Au niveau 3 : 28 283 points de vie, 162 d'attaque, 40 de défense, une
  attaque toutes les 2,6 s. Réservé aux meilleures équipes de niveau 20 : trois rangs S en équipement épique gagnent
  presque toujours, trois rangs A en épique presque jamais, trois rangs B en rare jamais.
- **Poule-phoque** (`poule_phoque`) : le boss du niveau 1 (13 000 %, 1 100 %, 500 %), soit 3 380 points de vie, 66 d'attaque,
  5 de défense. Le combat est serré pour trois rangs C de niveau 5 en équipement peu commun complet (environ une
  victoire sur deux). Dans ce même équipement, trois rangs B gagnent presque toujours ; en équipement commun, trois
  rangs C perdent. Pas d'entrave, rage plus faible (20 % plus vite, 10 % plus fort). Son raid donne un objet au moins
  peu commun.
- **Crabe-coffre** (`crabe_coffre`) : le boss du niveau 2 (3 375 %, 259 %, 188 %), soit 7 020 points de vie, 88 d'attaque,
  15 de défense, pour trois personnages de niveau 12. Avec un équipement complet tiré au hasard et ses compétences,
  trois rangs B de niveau 12 gagnent environ une fois sur deux en peu commun, toujours en rare, jamais en commun ; trois
  rangs C perdent presque toujours en peu commun. Pas d'entrave, rage à 25 % plus vite et 15 % plus fort.
- **Coquille** (`Boss.Shell`, Crabe-coffre seulement) : à 8 s, puis 11 s après chaque sortie, il s'enferme 4 s
  (`shell`) : il n'attaque pas et ne subit que 15 % des dégâts, poison compris (1 au moins). Quand il ressort
  (`unshell`), il est sonné 3 s : il n'attaque pas et subit 150 % des dégâts ; il attaque dès qu'il se reprend. Il ne
  s'enferme pas pendant qu'il charge son gros coup : il attend que le coup soit tombé.
- **Cible** : chaque attaque frappe un personnage encore debout, au hasard.
- **Gros coup** : toutes les 4 attaques, le boss charge 1,5 s (événement `charge`), puis frappe tous les personnages
  debout à 150 % de son attaque (`smash`, suivi d'un `hit` par personnage).
- **Rage** : une fois, sous 30 % de sa vie (`rage`) : il attaque 40 % plus vite et 25 % plus fort.
- **Entrave** : toutes les 12 s (la première à 6 s), il immobilise un personnage debout au hasard (de préférence un qui
  ne l'est pas déjà) : celui-ci n'attaque pas pendant 5 s (`fetter`, `amount` = durée en ms ; il peut encore être frappé).
- Les personnages se battent comme en expédition (statistiques, critiques, compétences). Ce qu'une compétence fait au
  boss vaut pour tout le groupe (`war_cry`, `shield_bash`, qui retarde aussi le gros coup). Un personnage à 0 point de
  vie est hors combat (`down`). Le groupe perd quand tous sont tombés, ou au bout de 3 minutes.
- **Récompenses** : si le boss meurt, le coffre contient l'or, les gemmes et les `rewardItems` objets de l'évènement
  (tirés comme un coffre du même niveau), ce qu'ajoutent les porte-bonheur de tout le groupe, et un objet d'au moins la
  rareté `rewardMinRarity` (les chances des raretés inférieures sont reportées sur les autres). Chaque personnage gagne
  l'expérience de 10 étages du niveau du raid, le double contre le Poule-phoque, moitié plus contre le Crabe-coffre
  (`Boss.xpPercent`). Un boss peut avoir ses propres chances de rareté (`Boss.loot`), à la place de celles du niveau :
  chaque objet du Crabe-coffre est peu commun (90 %) ou rare (10 %), jamais mieux, ceux des porte-bonheur aussi. Si le groupe
  perd, le coffre est vide mais chaque personnage gagne quand même un peu d'expérience : la moitié de celle d'une
  victoire, au prorata de la vie enlevée au boss (`RAID_LOST_XP_PERCENT`).
- **Durée** : 3 s d'arrivée du groupe, le combat, puis 2,5 s (ou la pause de la mort) : rien à accélérer.
- `rewardMinRarity` vaut pour tout évènement : l'expédition d'un évènement qui va jusqu'au bout l'ajoute à son dernier
  coffre.
- Un client plus ancien ne voit pas les raids (`getEvents` sans `raids`) et `startEventExpedition` les refuse.

Réponse de `startRaid` : `raid` vaut `{boss: {kind, name, hp, attack, defense, interval, smashEvery, chargeMs,
ragePercent, fetterMs}, party: [{character, maxHp, hpEnd}], win, duration, bossHp, events, chest}` (`chest` : meilleure rareté du
coffre, `null` s'il est vide). Un événement : `{t, type, by, hero, skill, amount, crit, hp, bossHp}` ; `type` vaut `hit`,
`heal`, `dodge`, `skill`, `down`, `charge`, `smash`, `rage`, `fetter`, `shell` ou `unshell` (`amount` = durée en ms) ; `by` vaut `c` (personnage) ou `m` (boss) ; `hero` est
l'indice du personnage concerné dans `party` (celui qui agit, ou celui que le boss frappe ; absent pour `charge`,
`smash`, `rage`, `shell`, `unshell`) et `hp` sa vie après l'événement. À l'ouverture du coffre (`generateItemsForUser`), `xps` donne
l'expérience de chaque personnage du groupe (`xp` : celle du premier) et `characters` le groupe.

### Recrutement

Les personnages s'invoquent par des **portails**, sans savoir à l'avance qui sortira. Les portails sont gardés en base
(tables `game_portals` et `game_portal_characters`) et changés depuis Maestro (onglet « Portails » de l'admin) par les
requêtes d'administration `listPortals`, `savePortal` et `deletePortal` (`PortalEndpoints`) : un changement est écrit
**tout de suite** dans PostgreSQL, puis dans Redis (clé `treasure_inc.portals`). Au démarrage, le moteur lit les
portails en base et les écrit dans Redis ; chaque instance en garde une copie, relue dans Redis toutes les
`engine.portals.refresh` (30 s), et relue en base quand Redis l'a perdue (`PortalService`).

Un portail a un titre, une image (un sprite `Resources/Portals/<image>` du client ou une URL, affichée à la place des
anneaux animés), un **prix par tirage en gemmes ou en or** (`currency` : `gems` ou `money`), un ordre d'affichage et un
interrupteur : seuls les portails activés sont montrés aux joueurs. `recruit` fait 1 ou `engine.recruitment.multi` (10)
tirages d'un coup, au prix de 1 ou 10 tirages.

Un portail peut avoir un ou plusieurs **personnages vedettes** (`featured`, colonne de `game_portal_characters`,
`V041__portal_featured_characters.sql`) : quand l'un d'eux est tiré, le client l'annonce par une animation. Cela ne change
rien à sa chance.

Chaque personnage du portail a **sa propre chance** d'être tiré (en pour cent, trois décimales au plus, gardée en base en
millièmes de pour cent) ; les chances d'un portail font 100 %. `masterpack1` (« Masterpack vol. 1 », créé par
`V011__portals.sql`) garde les chances d'avant : celle d'un rang partagée à parts égales entre ses personnages.
L'admin propose la même répartition pour un nouveau portail (`rankRates` de `listPortals`) :

| Rang | SSS | SS | S | A | B | C | D |
|---|---|---|---|---|---|---|---|
| Chance habituelle | 0,1 % | 0,9 % | 3 % | 9 % | 17 % | 30 % | 40 % |

- Un personnage que le joueur n'a pas rejoint son équipe : il peut aussitôt être équipé et mener une expédition.
- Un personnage déjà possédé est un **doublon** : seul son compteur `copies` augmente (voir « Étoiles »).
- `recruit` répond avec les tirages dans l'ordre, `draws: [{num, name, rank, stats, isNew, copies, guaranteed,
  stars, starsAt, nextStarIn, starGained, duplicateTokens}]`, la monnaie du
  portail (`currency`), le nouveau solde de cette monnaie (`gems` ou `money`), les jetons (`tokens`, et `tokensEarned`
  pour ces tirages, hors `duplicateTokens`, la somme des doublons en trop), le compteur de la garantie (`pity`) et tous les personnages du joueur ;
  402 `{currency, gems ou money}` quand le solde ne suffit pas. Le client s'appuie sur les rangs tirés pour son animation.
- `getPortals` décrit les portails activés (prix, monnaie, image, chances par rang et par personnage, personnages) : le
  client n'a aucune de ces valeurs en dur.

#### Garantie (« pity »)

Un portail peut garantir un personnage d'un rang **ou mieux** (`pity_rank`) au plus tard à un tirage (`pity_draws`),
réglés dans l'admin et nuls par défaut (`V042__pity_and_tokens.sql`). Valeurs prévues : SS au 80e tirage pour les portails
en gemmes, au 300e pour `masterpack1`.

- Le moteur compte, par joueur et par portail, les tirages faits depuis le dernier personnage de ce rang ou mieux. Le
  tirage qui atteint le seuil se fait seulement parmi ces personnages, qui gardent leurs chances relatives
  (`guaranteed: true`). Chanceux ou garanti, l'un d'eux remet le compteur à zéro.
- Un multiple compte tirage par tirage : ceux qui suivent une garantie comptent pour la prochaine.
- Le compteur n'expire pas et reste quand le portail ferme. L'invocation du tutoriel compte. Si le seuil est baissé sous
  le compteur d'un joueur, son prochain tirage est garanti. Sans garantie, rien n'est compté.
- La chance réelle d'un SS ou mieux passe de 3 % à 3,29 % (seuil 80) et de 0,5 % à 0,64 % (seuil 300). `rates` ne change pas.

#### Jetons et échange

Chaque tirage rapporte les jetons de son portail (`game_portals.tokens`, 0 par défaut ; prévu : 10 en gemmes, 1 en or).
Le solde est commun à tous les portails et n'expire pas. `exchangeCharacter` achète un personnage au prix de son rang
(`engine.summons.prices`) :

| Rang | A | S | SS | SSS |
|---|---|---|---|---|
| Jetons | 200 | 500 | 1 000 | 2 000 |

- Un rang sans prix (B, C, D) ne s'échange pas. Les autres s'échangent s'ils sont dans un portail ouvert et si leur date
  d'entrée y est passée ou absente (`exchange_from`, par personnage de portail) ; un seul portail suffit.
- Un **nouveau personnage** entre dans l'échange 30 jours après sa sortie : poser sa date à l'activation de son portail.
- Un personnage déjà possédé donne un doublon, qui compte pour ses paliers ; au dernier palier, l'échange est refusé (410).
- `copies` évite le double achat : une demande envoyée deux fois trouve un autre nombre d'exemplaires (409).
- Un échange ne change aucun compteur et ne compte pas pour la quête `recruits`.

Jetons et compteurs sont dans l'entrée Redis des personnages (`treasure_inc.characters.<clé>`, champ `summons`), pour
s'écrire en une fois avec eux, puis dans `user_summons` à la synchronisation. Une entrée écrite par un moteur plus ancien
n'a pas ce champ : il est alors relu en base. Un moteur plus ancien l'efface en réécrivant l'entrée : **n'activer la
garantie et les jetons qu'une fois toutes les instances à jour.**

#### Étoiles

Un personnage porte 4 étoiles au plus, allumées par ses doublons. Elles montrent ses paliers et ne donnent rien elles-mêmes.
Rien n'est enregistré : `CharacterCatalog.Info.starsAt()` les calcule. Avec n paliers et m = min(4, n), l'étoile k est sur
le palier numéro plafond(k × n / m) ; la dernière est toujours le dernier palier (éveil final, cadre doré du client). Deux
gains au même nombre de doublons ne font qu'un palier. Sans palier : pas d'étoile. Avec les paliers par défaut :

| Rang | SSS, SS | S | A | B | C | D |
|---|---|---|---|---|---|---|
| Doublons des étoiles | 1, 2, 3, 4 | 4, 6, 8, 10 | 8, 12, 20, 24 | 15, 25, 35, 45 | 21, 35, 56, 70 | 30, 50, 80, 100 |

- Personnages, tirages et offres d'échange portent `stars` (allumées), `starsAt` (les doublons de chacune) et `nextStarIn`
  (doublons manquants, `null` quand tout est allumé) ; un tirage dit en plus `starGained`.
- Dans l'arène, chaque personnage d'une équipe porte `stars` et `maxStars`, copiés avec ses caractéristiques : une équipe
  inscrite avant les prend au retour de son joueur. `null` pour elle d'ici là, pour les personnages de Marius et les mannequins.

#### Doublons en trop

Une fois tous les paliers atteints, un tirage de plus n'ajoute pas d'exemplaire : il donne des jetons
(`engine.summons.duplicate-tokens`, `duplicateTokens` du tirage). Un rang sans valeur n'est pas converti ; un personnage
sans palier est au maximum dès son premier exemplaire, comme à l'échange.

| Rang | SSS | SS | S | A | B | C | D |
|---|---|---|---|---|---|---|---|
| Jetons | 200 | 100 | 50 | 20 | 5 | 2 | 1 |

**Éteint par défaut.** Pour l'activer, mettre `ENGINE_SUMMONS_CONVERT_DUPLICATES=true` dans l'environnement du moteur
(`conf--engine-env-configmap.yaml` en Kubernetes, `.engine.env` en local) et le redémarrer. Un barème vide l'éteint aussi.

- Un multiple se compte tirage par tirage. Un doublon converti compte pour la garantie et la quête `recruits`, et n'annonce
  aucun palier. Jetons, personnages et garantie sont dans la même écriture Redis.
- **Anciens doublons** : à la première lecture du joueur sous son verrou, ceux qui dépassent le dernier palier deviennent des
  jetons, une seule fois. La marque `converted` (`user_summons.duplicates_converted`, `V044__converted_duplicates.sql`)
  reste, même si l'admin baisse ensuite des paliers. `convertedTokens` est ce qu'ils ont rapporté, rendu par `getSummons`
  jusqu'à `conversionSeen`. C'est définitif : éteindre la conversion ne rend pas les doublons.
- **Ancienne instance encore active** : elle ignore la marque et l'efface en réécrivant l'entrée Redis ; le moteur la relit
  alors en base. Elle recommence aussi à compter les doublons sans limite. Si la marque n'était pas encore synchronisée, ces
  doublons-là sont convertis à leur tour : rien n'est payé deux fois, mais une baisse de paliers faite entre-temps le
  serait, et le message peut se perdre. **N'activer la conversion qu'une fois toutes les instances à jour.**

Compter avant d'activer ce que la conversion distribuera (paliers lus en base, barème ci-dessus) :

```sql
SELECT g.rank, count(*) AS personnages, sum(c.copies - 1 - m.dernier) AS doublons,
       sum((c.copies - 1 - m.dernier) * CASE g.rank WHEN 'SSS' THEN 200 WHEN 'SS' THEN 100 WHEN 'S' THEN 50
           WHEN 'A' THEN 20 WHEN 'B' THEN 5 WHEN 'C' THEN 2 ELSE 1 END) AS jetons
FROM characters c JOIN game_characters g ON g.num = c.num
CROSS JOIN LATERAL (SELECT coalesce(max((t ->> 'duplicates')::int), 0) AS dernier
                    FROM jsonb_array_elements(g.duplicates) t) m
WHERE c.copies - 1 > m.dernier GROUP BY g.rank ORDER BY g.rank;
```

#### Promo du jour

Un portail **en gemmes** peut offrir, une fois par jour et par joueur, un tirage simple à 10 % de son prix
(`Portal.DISCOUNT_PERCENT`, arrondi au-dessus : 100 gemmes deviennent 10). Elle s'active portail par portail dans l'admin
(`daily_discount`, coupée par défaut, `V043__daily_discount.sql`).

- La journée change à **minuit, heure de Paris** (`engine.quests.zone`), comme la boutique et les quêtes. Une promo non prise
  ne se reporte pas.
- `recruit` avec `discount: true` la prend ; sans ce champ, le tirage est au prix normal, même si la promo reste à prendre.
- À part son prix, c'est un tirage comme les autres : mêmes chances, il compte pour la garantie, les jetons et la quête
  `recruits`. Un joueur qui n'a pas de quoi payer garde sa promo.
- Le jour de la dernière promo prise est gardé par portail avec les jetons (`summons.discounts`, puis
  `user_summons.discounts`) : **ne l'activer qu'une fois toutes les instances à jour**, pour la même raison.

`savePortal` garde la valeur actuelle de `pityRank`, `pityDraws`, `tokens`, `dailyDiscount` et `exchangeFrom` quand ils sont absents (un
export plus ancien ne coupe rien) ; `null` les efface. Une garantie sans personnage du rang demandé ou mieux est refusée.

Ajouter un personnage (21 aujourd'hui) :

1. **Moteur** : une ligne à la fin de `CharacterCatalog.DEFAULTS` (les numéros ne changent jamais). Pas de migration : au
   démarrage, le moteur écrit dans `game_characters` ceux qui y manquent, sans toucher aux autres.
2. **Client** : sa planche (`Assets/import/crew/<sprite>.png`, 12 cases de 48x64), son dormeur
   (`Assets/Sprites/Repaire/Dormeurs/<sprite>.png`), son portrait (case 1) et son profil (case 7) à la fin des deux listes
   de `Resources/CharacterPortraits.asset`, sa feuille dans `Sprites/Repaire/RepaireCrew.asset`, et ses noms anglais et
   portugais (`tools/i18n-names.js`, `tools/i18n-names-pt.json`).
3. **Web** : son image `public/assets/characters/<sprite>.png` (48x64) et `data/characterNames.json`
   (`node scripts/sync-item-texts.js`).
4. **Portail** : il n'entre dans aucun portail tout seul. L'ajouter à un portail depuis l'admin une fois le client publié :
   un client plus ancien lui donne le portrait d'un autre personnage. Poser sa date d'entrée dans l'échange (30 jours après).

Les migrations sont jouées par **Flyway** : un Job Kubernetes (hook ArgoCD `PreSync`, image publique `redgate/flyway`, scripts clonés du dépôt au tag de la release) passe `flyway migrate` avant le déploiement du moteur ; si une migration échoue, le sync s'arrête et rien n'est déployé. Règles : un script `VNNN__nom.sql` par changement, jamais modifié une fois joué, sans `BEGIN`/`COMMIT`, rétrocompatible avec la version précédente du moteur (ajouter avant de supprimer). Une base existante doit être baselinée une fois (`flyway baseline -baselineVersion=025`), ainsi qu'une base neuve créée avec `create_db.sql`. `check_migrations.sql` dit quelles migrations une base a déjà.

Le schéma se met à jour avec `src/main/resources/db/migration/V001__equipment.sql`, `V002__recruitment.sql`, `V003__xp.sql`, `V004__armor_sprites.sql` (redonne un sprite d'armure aux
armures générées avec un sprite de casque ou de bottes) puis `V005__gems_gifts.sql` (colonne `users.gems` et table `gifts`) et `V006__settings.sql` (table `app_settings` : maintenance, version minimale du client).
`V010__private_key_hash.sql` hache les clés privées (voir « Clés des joueurs »).
`V011__portals.sql` crée les tables des portails avec `masterpack1` : à passer **avant** de déployer le moteur qui
les lit (sans portail, `recruit` répond 404).

### Tutoriel

Un nouveau joueur suit le tutoriel de Marius dans le client. Le moteur garde l'**étape atteinte** (table
`user_tutorials`, écrite tout de suite en base et pas par la session Redis) et fournit ce qui y est toujours pareil
(`tutorial/Tutorial`) :

| Étape | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
|---|---|---|---|---|---|---|---|---|
| | accueil | expédition | coffre | équiper | vendre | invoquer | au revoir | terminé |

- L'étape **n'avance que** (mise à jour conditionnelle) : `setTutorialStep` vers une étape dépassée ne change rien.
- Un joueur **sans ligne** a fini le tutoriel : les comptes antérieurs à `V014__tutorial.sql` n'en ont pas, un
  compte créé ensuite reçoit sa ligne (étape 0) avec lui, dans la même transaction.
- `startTutorialExpedition` passe l'étape à 2 puis envoie gratuitement **Kentucky Johanes** (personnage 1, que tout
  nouveau joueur possède) sur **2 étages** du premier lieu de niveau 1 : une barricade au premier, le monstre le plus
  faible (rat) au second, toujours vaincu. Le coffre contient toujours les mêmes objets : une machette (arme, rare)
  et quatre babioles qui se revendent **7 000 pièces** ensemble. L'étape revient à 1 si l'expédition ne part pas.
- `tutorialRecruit` passe l'étape à 6 puis fait **un tirage** dans le portail demandé, au prix de la vente des
  babioles, **en or** quel que soit le portail. L'étape revient à 5 si le joueur ne peut pas payer
  ou si l'invocation échoue avant le débit ; après le débit, elle reste à 6 pour ne pas faire payer deux fois.

### Quêtes

Chaque joueur a deux **tableaux de quêtes** : un quotidien et un hebdomadaire. Chacun contient
`engine.quests.daily-count` / `weekly-count` (3) quêtes tirées au hasard dans le catalogue (`QuestCatalog`), toutes
de nature différente. Un tableau dure une période : un jour, ou une semaine à partir du lundi, à minuit dans le fuseau
`engine.quests.zone` (Europe/Paris). La première action du joueur dans une nouvelle période tire un nouveau tableau.

| Ce que la quête compte (`metric`) | Compté quand | Quotidienne | Hebdomadaire |
|---|---|---|---|
| `expeditions` — expéditions réalisées | le coffre est ouvert | 5 → 1 500 + 2 objets | 30 → 10 000 + 8 objets |
| `floors` — étages terminés | le coffre est ouvert | 25 → 1 500 + 2 | 150 → 10 000 + 8 |
| `clears` — expéditions menées jusqu'au dernier étage | le coffre est ouvert | 3 → 2 000 + 2 | 15 → 12 000 + 8 |
| `monsters` — monstres combattus (gardiens compris, quelle que soit l'issue) | le coffre est ouvert | 20 → 2 500 + 3 | 100 → 15 000 + 10 |
| `items` — objets ramassés dans les coffres | le coffre est ouvert | 100 → 2 500 + 3 | 500 → 15 000 + 10 |
| `equipment` — équipements trouvés dans les coffres | le coffre est ouvert | 2 → 2 000 + 2 | 10 → 12 000 + 8 |
| `recruits` — personnages invoqués (doublons compris) | `recruit` | 20 → 5 000 + 3 | 50 → 20 000 + 10 |
| `sales` — objets vendus | `sellItems` | 30 → 1 000 + 2 | 200 → 8 000 + 8 |
| `digs` — cases creusées (recreuser une case ne compte pas) | `digCase` | 10 → 1 500 + 2 | 50 → 10 000 + 8 |

- **Progression.** Les services concernés signalent ce que le joueur vient de faire à `QuestTracker`, sous son verrou :
  toutes les quêtes de ses tableaux qui comptent cette action avancent, quotidiennes comme hebdomadaires. La progression
  s'arrête à l'objectif. Une expédition ne compte qu'à l'ouverture de son coffre (le nombre de monstres combattus est
  gardé avec elle dans Redis, `monsters`).
- **Récompense.** Une quête terminée ne donne rien toute seule : le joueur la **récupère** avec `claimQuest`, une seule
  fois. L'argent est crédité sur la session et les objets sont générés comme ceux d'un coffre (ils ne comptent pas pour
  les quêtes). Une récompense non récupérée est **perdue** quand son tableau est remplacé.
- **Stockage.** Les tableaux ne vivent que dans Redis, comme les expéditions : `treasure_inc.quests.<publicKey>`, gardé
  `engine.quests.ttl` (8 jours, plus qu'une semaine pour ne perdre aucun tableau en cours).

`getQuests` répond avec les deux tableaux ; `claimable` est le nombre de récompenses en attente et `resetIn` le nombre
de secondes avant le remplacement du tableau. Le client écrit lui-même la phrase d'une quête à partir de `metric` et
`goal`.

```json
{ "claimable": 1,
  "daily": { "period": "2026-11-16", "resetIn": 5400, "quests": [
    { "id": "daily_expeditions", "metric": "expeditions", "goal": 5, "progress": 5, "completed": true,
      "claimed": false, "reward": { "money": 1500, "items": 2, "gems": 0 } } ],
    "bonus": { "id": "daily_bonus", "metric": "quests", "goal": 3, "progress": 1, "completed": false,
      "claimed": false, "reward": { "money": 0, "items": 0, "gems": 1000 } } },
  "weekly": { "period": "2026-W47", "resetIn": 351000, "quests": [] } }
```

Ajouter une quête : une valeur dans `QuestCatalog.Metric`, ses deux lignes (quotidienne et hebdomadaire) dans le
catalogue, l'appel à `QuestTracker.addLocked` là où l'action a lieu, et sa phrase dans le client (`Quest.Describe`).

**Super-bonus quotidien.** Chaque tableau quotidien a, en plus de ses quêtes tirées, une quatrième quête toujours la
même : `daily_bonus` (`QuestCatalog.BONUS`, métrique `quests`), « accomplir 3 quêtes quotidiennes », qui rapporte
**1 000 gemmes**. Elle n'est pas tirée et n'est pas dans la liste `quests` : `getQuests` la renvoie à part, dans
`daily.bonus`, et le client l'affiche en récapitulatif sous les quêtes du jour.

- Sa progression n'est pas stockée : c'est le nombre de quêtes du tableau quotidien **terminées** (récupérées ou non),
  plafonné à son objectif. Seul le fait qu'elle a été récupérée est gardé, dans le tableau (`bonusClaimed`) : un nouveau
  jour remet donc le bonus à zéro. Un tableau stocké avant le bonus le reçoit sans rien perdre.
- Elle se récupère comme les autres, avec `claimQuest` et `quest: "daily_bonus"`, et compte dans `claimable`.
- `engine.quests.daily-count` ne doit pas descendre sous 3, sans quoi le bonus ne pourrait plus être terminé.

### Journal

Un **journal** est une liste d'étapes que le joueur fait une seule fois, dans n'importe quel ordre, chacune avec sa
récompense, et une récompense finale quand tout est fait et récupéré. Le domaine `journal` ne connaît pas le tutoriel :
`JournalCatalog` décrit chaque journal (id, chapitres, étapes, ce que chaque étape compte, objectif, récompense, fin).
En ajouter un (des hauts faits, par exemple) est une entrée du catalogue et ses textes dans le client : ni table, ni
requête. Les ids sont enregistrés chez les joueurs : ne jamais les renommer.

Le journal du tutoriel (`tutorial`) :

| Étape | Compte (`Metric`) | Récompense |
|---|---|---|
| `chest` | `EXPEDITIONS`, un coffre ouvert | 1 000 pièces |
| `equip` | `EQUIPS`, un objet équipé | 1 000 pièces |
| `sell` | `SALES` | 100 gemmes |
| `summon` | `RECRUITS` | 5 000 pièces |
| `mine` | `MINES`, une partie réglée (`finishMine`) | 10 000 pièces, 2 `ingot_1`, un bouclier commun ordinaire |
| `forge` | `FORGES`, `forgeItem` réussi (pas l'affinage) | 1 potion d'expérience |
| `explore` | `NEW_CASES`, 3 cases terminées pour la première fois | 1 carte au trésor peu commune |
| `raid` | `RAIDS`, le coffre d'un raid ouvert, gagné ou perdu | 200 gemmes |
| `arena` | `ARENA_TEAMS`, l'équipe inscrite | 300 gemmes |
| `fin` | tout est récupéré | 1 équipement rare au moins, 1 000 gemmes |

- **Progression.** Les autres domaines ne font qu'un signalement, à `QuestTracker` : `PlayerTracker` le passe aux quêtes
  et aux journaux. Les métriques des journaux ne sont dans aucune quête tirée au hasard. Un journal illisible ne fait pas
  échouer l'action du joueur (`event=journal_not_counted`).
- **Départ.** Un joueur sans journal le reçoit à sa première requête. `JournalStart` dit ce qui compte déjà : pour un
  compte qui a passé la vente dans le tutoriel (ou qui n'a jamais eu de tutoriel), `chest`, `equip` et `sell` (3/9, comme un
  nouveau joueur à la fin du sien), rien d'autre. Un compte arrêté à la vente n'a que les deux premiers : il vend ensuite.
- **Ne bloquer personne.** `JournalFacts` dit ce qui est vrai maintenant et ne peut pas être refait : une équipe déjà
  inscrite pour la semaine valide `arena`. Quand il reste moins de 3 cases jamais terminées dans les régions ouvertes,
  toute case terminée compte pour `explore` (`StoryRules.countsAsNew`).
- **Récompense.** Prise avec `claimJournalStep`, une seule fois : l'étape est marquée avant de donner, sous le verrou du
  joueur. Celle de la mine paie exactement une forge commune de bouclier : un test la compare à `engine.forge`.
- **Stockage.** Une ligne par joueur et par journal (`user_journals`, `V035`), écrite par la synchronisation ; dans Redis,
  `treasure_inc.journals.<publicKey>`.

Requêtes : `getJournals`, `claimJournalStep` (`journal`, `step` ; l'id de la fin pour la dernière récompense),
`presentJournal` (`journal` : le client l'a montré au joueur, une fois pour toutes).

### Vitrine

La salle des trophées du repaire a **10 places** où le joueur expose ses plus beaux objets, sans aucun bonus. On y met un
équipement ou un trésor, pas ce qui se consomme (cartes au trésor, potions d'expérience ; les matières ne sont pas des objets).

- **Hors de l'inventaire.** Comme un objet équipé, un objet exposé reste un objet du joueur mais quitte l'inventaire
  (`ItemService.Shown`) : ni vendable, ni forgeable, ni utilisable, ni équipable tant qu'il n'est pas retiré (404).
  Remplacer un objet rend l'ancien ; redemander ce qui est déjà en place ne change rien.
- **Ni perdu, ni doublé.** La vitrine ne garde que des ids : l'objet lui-même ne bouge pas de la liste du joueur. Tout se fait
  sous le verrou du joueur. Une place dont l'objet n'existe plus (vendu par un moteur plus ancien) est vide.
- **Stockage.** Une ligne par joueur (`user_showcases`, `V036`), écrite par la synchronisation après les objets ; dans Redis,
  `treasure_inc.showcase.<publicKey>`.

### Tampons

La récompense quotidienne (`engine.stamps`) est un **chemin de 7 tampons**, un par jour ; le septième fait tourner la
**grande roue**. Les lots et les chances sont dans la configuration ; le client affiche ceux qu'il reçoit.

| Tampon | Lot |
|---|---|
| 1 | 2 000 pièces |
| 2 | 20 minerais, sortes tirées comme à la mine (`engine.mine.drops`) |
| 3 | 100 gemmes |
| 4 | 1 potion d'expérience |
| 5 | 5 000 pièces |
| 6 | 1 équipement peu commun |
| 7 | la grande roue |

La roue a 8 parts, dans le sens horaire depuis le haut (chances en %, 100 en tout) : 500 gemmes 25, carte au trésor peu
commune 22, 20 000 pièces 18, carte rare 3, 2 potions 14, 1 000 gemmes 7, équipement rare 10, carte épique 1. Les raretés
sont exactes. Une configuration fausse (total différent de 100, rareté inconnue…) empêche le moteur de démarrer.

- **Le jour** est celui du moteur, dans `engine.quests.zone`. Un jour raté ne coûte rien : le chemin avance au nombre de
  jours de visite.
- **Le chemin suivant.** Un chemin terminé reste affiché, avec la part gagnée (`won`, à partir de 0), jusqu'à minuit. Le
  lendemain commence le suivant, sur la carte suivante (Mordak, Gardakan, Ondrakar, puis on recommence). Ce passage est
  calculé à la lecture, qui n'enregistre rien.
- **Une seule fois.** Le tampon est noté avant de donner le lot, sous le verrou du joueur. Le client envoie le chemin
  (`map`, un numéro qui ne fait que grandir ; `location` est la carte) et le tampon qu'il voit : s'ils ne correspondent
  plus, ou si le tampon du jour est pris, rien n'est donné et la réponse 409 porte l'état à jour.
- **Tous les joueurs** commencent au premier tampon, anciens compris. Le moteur ne regarde pas le tutoriel : c'est le client
  qui ne montre rien avant sa fin.
- **Stockage.** Une ligne par joueur (`user_stamps`, `V037`), écrite par la synchronisation ; dans Redis,
  `treasure_inc.stamps.<publicKey>`.

### Gemmes

Les **gemmes** sont la monnaie premium du jeu, à côté de l'or (`money`). Un joueur commence avec 0 gemme.

- Elles paient les invocations (voir « Recrutement ») et se gagnent avec le super-bonus quotidien et les cadeaux
  (voir « Boîte à cadeaux »). Une récompense de quête ou de cadeau a un champ `gems` à côté de `money`.
- Elles vivent dans la session Redis comme l'or (`user.gems`, une session plus ancienne sans ce champ vaut 0) et la
  synchronisation les écrit dans `users.gems` (`Repository.updateBalance`).
- `login` et `createUser` les renvoient dans `user.gems`.

### Boutique
Quatre étagères (`engine.shop`) : la potion d'XP et trois étagères avec leurs prix par rareté et sa monnaie (`currency` : `money`, l'or, ou `gems`) ; une rareté sans prix n'est pas en vente.

- **Coffres mystère** (`mystery`) : un équipement de la rareté du coffre, inconnu avant l'achat, en quantité illimitée, à quatre fois le prix de la forge jusqu'à rare et au double pour l'épique : 40 000, 100 000, 300 000 et 1 000 000 d'or, de commun à épique.
- **Équipements du jour** (`daily`) : 6 équipements tirés pour chaque joueur à sa première visite du jour, vendus une fois chacun au double du prix de la forge jusqu'à rare (20 000, 50 000 et 150 000 d'or) et au prix de la forge pour l'épique (500 000). Chances (`weights`, en ‰) : 325, 100, 475, 100, 0, soit la moitié des chances habituelles des communs et peu communs reportée sur les rares et épiques ; au moins un est rare ou mieux (`guaranteed`). Le prix est fixé au tirage. Ils changent à minuit (`engine.quests.zone`), les invendus sont perdus. L'achat donne le jour affiché (`day`) : après minuit il est refusé (409) plutôt que de payer un autre objet.
- **Cartes au trésor** (`maps`) : 100 000, 300 000 et 1 000 000 d'or, de peu commune à épique (la légendaire n'est pas vendue : un butin légendaire doit rester exceptionnel), `max-per-day` (1) de chaque rareté par jour. La réponse donne `left` (encore achetables aujourd'hui) et `owned` (possédées).
- **Potion d'XP** (`potion`, réponse `potions: [{price, currency, graphics}]`) : 50 000 or (`engine.shop.potion.price`), en quantité illimitée. L'achat (`shelf` : `potion`) la met dans l'inventaire sans l'utiliser (voir « Bonus d'expérience »).
- **Persistance** : `treasure_inc.shop.<publicKey>` dans Redis, écrit dans la table `user_shops` (`state` jsonb, une ligne par joueur) par la synchronisation. Migration : `V027__user_shops.sql`.

### La mine
Un match 3 joué dans le client par un personnage disponible (`mine`, réglages `engine.mine`). Le départ est gratuit ; le moteur ne suit pas la partie : il note son début, et règle le retour.

- **Une partie à la fois** (`startMine`) : elle vit dans Redis (`treasure_inc.mine.<publicKey>`, 24 h). Une nouvelle partie remplace l'ancienne, qui est perdue. Le personnage n'est pas bloqué pour autant.
- **Le retour** (`finishMine`) : mort ou rentré, le joueur garde ce qu'il a trouvé. Le moteur tire un objet par coffre, plus ou moins rare selon la profondeur (voir plus bas). Une partie ne se rend qu'une fois : redemandée (réponse perdue), elle redonne le même résultat avec les soldes du moment, et rien de plus.
- **Profondeur** : une minute de jeu (`depth-seconds`). Les coffres ouverts la 1re minute ont les chances de rareté de Mordak, la 2e celles de Gardakan, ensuite celles d'Ondrakar (`engine.mine.locations`, chances dans `engine.expeditions.locations.*.loot`). Le client envoie `chestDepths`, le nombre de coffres par minute depuis la première, en plus du total `chests` qui fait foi. Un coffre annoncé plus profond que ne le permet le temps mesuré (avec la marge des bornes) est ramené à la profondeur au-dessus. Sans ce champ (ancien client), tous les coffres sont à la 1re profondeur. `startMine` renvoie `depths`, le nombre de profondeurs.
- **Jauge du bateau** : `startMine` renvoie `cargo`, tiré de `bill` : la place d'un objet (`itemLoad`) et les bateaux du plus petit au plus grand (`maxLoad` absent pour le dernier, sans limite). Le client affiche ainsi pendant la partie le bateau qu'il faudra.
- **Bornes** (`limits`) : les quantités du client ne sont pas contrôlées, sauf ce que le temps écoulé, mesuré par le moteur, rend impossible. Elles sont alors réduites, pas refusées : 10 unités de matière par seconde + 100, une rencontre (monstre ou coffre) toutes les 3 s + 2, sur le temps écoulé + 10 s.
- **Facture** (`bill`) : la location du bateau qui rapporte le butin.

```
total = (somme des prix des objets + matières × 30) × tarif du bateau
```

| | commun | peu commun | rare | épique | légendaire | unité de matière |
|---|---|---|---|---|---|---|
| Prix | 500 | 1 000 | 2 500 | 10 000 | 50 000 | 30 |

| Bateau | barque | sloop | brick | galion |
|---|---|---|---|---|
| Charge maximale (objet : 10, matière : 1) | 50 | 120 | 250 | sans limite |
| Tarif | 100 % | 115 % | 130 % | 150 % |

  3 communs et 40 matières : charge 70, sloop, (1 500 + 1 200) × 1,15 = **3 105 or**, pour environ 4 500 or d'objets. La vente des objets doit à peine rembourser le bateau : un objet coûte un tiers de son prix de vente moyen, avant le tarif du bateau, les matières (qui ne se vendent pas) font le reste, et une sortie ordinaire (une matière par seconde) environ 75 à 90 % de ses objets. C'est une moyenne : le prix de vente étant tiré entre 1 000 et 1 999 (× la rareté), une sortie malchanceuse, ou chargée en matières, peut coûter plus qu'elle ne rapporte.
- **Or insuffisant** : le joueur repart avec ce qu'il peut payer : les objets du plus rare au plus commun (un objet trop cher est laissé, un moins cher peut passer), puis les matières, minerai et plantes en proportion. `left` dit ce qui reste sur place, `fullPrice` ce qu'aurait coûté le tout. Le solde n'est jamais négatif.
- **Matières** (`material`) : des compteurs par joueur, pas des objets : `ore_1` à `ore_7`, `plant_1` à `plant_14`, `ingot_1` à `ingot_7`, `cloth_1` à `cloth_7`, du plus commun au plus rare. Le client ne compte que du minerai et des plantes : au paiement, le moteur tire la sorte de chaque unité ramenée (`MineDrops`, poids `engine.mine.drops`, environ 40 % pour `ore_1` et 1,5 % pour `ore_7`). Les anciennes clés `ore` et `plant` sont lues comme `ore_1` et `plant_1`. Redis `treasure_inc.materials.<publicKey>`, écrits dans la table `user_materials` (`counts` jsonb) par la synchronisation ; `login` les renvoie. Migration : `V029__user_materials.sql`. Ajouter une matière : une clé dans `Materials.KINDS`.

### Arène
Cinq personnages contre cinq, chaque semaine du lundi au dimanche (`engine.quests.zone`), contre l'équipe d'un autre
joueur, absent pendant le combat. Tout se règle dans `engine.arena` ; `ENGINE_ARENA_ENABLED=false` ferme l'arène, et la
connexion le dit au client (`user.arena`). Un moteur sans arène ne renvoie pas ce champ.

**La puissance d'une équipe ne sort jamais du moteur**, pas même celle du joueur : aucune réponse ne la contient, un test
le vérifie. Le joueur ne lit que le niveau d'un adversaire (`easy`, `balanced`, `hard`). D'un autre joueur, il ne
reçoit que le pseudo, les personnages, leur place et leurs compétences, jamais la clé publique ni l'identifiant.

- **Équipe** : deux personnages devant, trois derrière, deux compétences au plus chacun, parmi les siennes et celles de
  ses équipements. La même équipe attaque et défend. Inscrite, elle est fixée jusqu'à lundi ; le lundi elle est reconduite
  et reste modifiable jusqu'à la première attaque de la semaine. Les personnages restent libres pour les expéditions.
- **Stats** : elles suivent le joueur (niveau, équipements) à la connexion et à l'ouverture de l'arène. Une compétence
  choisie reste, même si l'objet qui la donnait est vendu.
- **Adversaires** : trois, qui ne changent qu'après une attaque ou le lendemain. Le moteur prend au hasard des équipes de
  puissance voisine (`matching.power-percent`), joue des combats en secret et garde celles que le joueur bat environ 75,
  50 et 25 fois sur 100. Sans équipe qui convient, Marius en envoie une, réglée de la même façon.
- **Combat** (`ArenaCombat`) : joué par le moteur, 45 s au plus. À la fin du temps gagne l'équipe qui a retiré la plus
  grande part de la vie d'en face ; à égalité, le défenseur. Les compétences ont leurs valeurs PvP.
- **Points** : 10, 20 ou 40 par victoire, rien n'est perdu ; 5 attaques par jour. Une défense qui tient rapporte 2 points,
  10 par jour au plus. L'attaque est écrite en une transaction, et la graine du combat est gardée : la même demande
  renvoyée rend le même combat, compté une fois.
- **Coffres** à 100, 225 et 400 points. Ceux qu'un joueur n'a pas ouverts partent dans sa boîte à cadeaux le lundi.
- **Classement** : dix attaques dans la semaine pour y entrer ; à égalité, le premier arrivé au score est devant.
- **Clôture** : deux minutes après la fin de la semaine, les prix partent dans la boîte à cadeaux. Tout tient dans une
  transaction qui commence par la ligne de `arena_weeks` : rejouée, ou lancée par deux moteurs, elle ne donne rien de plus.
- **Entraînement** : un vrai combat contre cinq mannequins identiques, aux stats moyennes de l'équipe. Leur force dépend
  des personnages, pas des places ni des compétences choisies, qui sont ce que le joueur vient essayer.

Tables (`V034__arena.sql`) : `arena_teams`, `arena_scores`, `arena_draws`, `arena_fights` (gardés 14 jours) et
`arena_weeks`.

**Équilibre mesuré** avec les personnages, les objets et les compétences du jeu, tirés au hasard (300 duels de 100 combats
par palier). À refaire après un réglage : 
`./mvnw test -Dtest=ArenaBalanceMeasure -Darena.measure=true`.

| Palier | Durée médiane | Au bout des 45 s | Victoires à puissance égale | Mannequins facile / équilibré / difficile |
|---|---|---|---|---|
| Début (rangs D-C, niveau 8, peu commun) | 35 s | 4 % | 48 % | 93 / 51 / 11 % |
| Milieu (rangs C-A, niveau 20, rare) | 31 s | 5 % | 49 % | 90 / 52 / 14 % |
| Avancé (rangs B-SS, niveau 40, épique) | 24 s | 1 % | 51 % | 90 / 46 / 14 % |

Les adversaires proposés sont battus en moyenne 73 à 77 %, 48 à 52 % et 25 à 28 % du temps, à 6 ou 7 points près pour
chacun. Les trouver prend 0,15 à 0,3 s de calcul, hors de la boucle d'évènements.

### Boîte à cadeaux

Les cadeaux sont envoyés aux joueurs par les administrateurs (**Maestro**, `POST /admin/gifts`, qui relaie la requête
`sendGift`) ou, plus tard, donnés par le jeu. Un cadeau a un **intitulé** (« Lancement du jeu : profitez de ces gemmes
gratuites ! ») et une **récompense** : des gemmes, de l'or, et des objets générés au moment où il est récupéré, d'une
rareté imposée ou tirée comme dans un coffre. Il attend dans la boîte du joueur jusqu'à ce qu'il le récupère, une seule
fois ; il peut expirer.

- **Stockage.** Contrairement au reste de l'état du jeu, les cadeaux vivent dans **PostgreSQL** (table `gifts`, une
  ligne par joueur) : ils sont destinés à des joueurs qui n'ont peut-être pas joué depuis longtemps et n'ont donc pas de
  session Redis. Un envoi est un seul `INSERT … SELECT` sur `users`, les joueurs ne sont jamais chargés.
- **Récupération** (`claimGift`). Sous le verrou du joueur, le cadeau est d'abord marqué récupéré en base (ligne
  verrouillée, `claimedat`), puis l'or et les gemmes sont crédités sur la session et les objets générés : une erreur après
  coup ne peut pas le donner deux fois.
- **Boîte** (`getGifts`). Les cadeaux ni récupérés ni expirés, du plus récent au plus ancien
  (`engine.gifts.list-limit`, 100 au plus), et leur nombre total :

```json
{ "count": 1, "gifts": [
  { "id": 12, "title": "Lancement du jeu : profitez de ces gemmes gratuites !",
    "reward": { "money": 0, "gems": 1000, "items": 3, "rarity": "epic" },
    "createdAt": "2026-11-20T10:00:00Z", "expiresAt": "2026-12-04T10:00:00Z" } ] }
```

**Envoi** (`sendGift`, administration). La requête n'est envoyée que par Maestro, sur le canal Redis des requêtes :
l'API ne relaie que les requêtes du jeu.

```json
{ "title": "Lancement du jeu : profitez de ces gemmes gratuites !",
  "reward": { "gems": 1000, "money": 5000, "items": 3, "rarity": "epic" },
  "players": { "activeDays": 30, "inactiveDays": null, "createdDays": null, "publicKeys": ["12345678900"] },
  "expiresInDays": 14 }
```

| Paramètre | Sens |
|---|---|
| `title` | obligatoire, 120 caractères au plus (les espaces autour sont retirés) |
| `reward.gems`, `reward.money` | 0 à 100 000 000 |
| `reward.items` | nombre d'objets générés à la récupération, 0 à 100 |
| `reward.rarity` | `common`, `uncommon`, `rare`, `epic` ou `legendary` : tous les objets ont cette rareté ; absent ou `null` : chaque objet est tiré comme dans un coffre. Demande `items` > 0 |
| `players` | optionnel : sans lui, **tous** les joueurs reçoivent le cadeau. Ses critères sont optionnels et se cumulent (ET) |
| `players.activeDays` | joueurs actifs depuis `x` jours au plus : dernière activité = le plus récent de `lastlogin` et `updatedat` (écrit à chaque synchronisation de la session) |
| `players.inactiveDays` | joueurs **sans** activité depuis `x` jours (pour faire revenir les absents) |
| `players.createdDays` | joueurs inscrits depuis `x` jours au plus (bienvenue aux nouveaux) |
| `players.publicKeys` | ces joueurs seulement (1 à 10 000 clés publiques de 11 chiffres, doublons ignorés ; une clé inconnue est ignorée) |
| `expiresInDays` | optionnel : le cadeau ne peut plus être récupéré après ce nombre de jours (1 à 3650) ; sans lui il n'expire pas |

Il faut au moins une gemme, une pièce ou un objet. La réponse donne l'identifiant de l'envoi (`batch`, écrit sur
chaque cadeau) et le nombre de joueurs qui l'ont reçu (`sent`) ; une requête invalide reçoit 400 avec la raison.

### Nouveautés
Les articles que le jeu affiche à la connexion (notes de version, évènements en cours, conseils) sont écrits et publiés
depuis Maestro, sans nouvelle version du client. Tables `news_articles` et `news_images` (`V032__news.sql`), vides au
départ.

- **Publication** : `publishNews` place l'article à une position (à partir de 1) et renumérote les articles publiés sans trou,
  dans une seule transaction qui verrouille les articles ; `unpublishNews` et `deleteNews` referment le trou. Un article
  dépublié garde son contenu et `publishedAt` (sa dernière publication ; `null` : jamais publié).
- **Copie** : les articles publiés sont copiés dans Redis (`treasure_inc.news`) et en mémoire de chaque instance, relus toutes les
  `engine.news.refresh` (30 s), comme les évènements. Les brouillons et les archives ne sont lus qu'en base.
- **Images** : `image` (la couverture) et les images du contenu sont `upload:<id>` (image envoyée depuis Maestro), une adresse
  `https://` ou le nom d'un sprite du client. PNG ou JPEG de 600 Ko au plus, le format étant vérifié sur les premiers
  octets et pas seulement sur le type annoncé. `id` est le début du SHA-256 du contenu : une même image n'est gardée qu'une
  fois, et l'image d'un id ne change jamais. Les octets ne vont ni dans la copie Redis ni en mémoire ; l'API garde les
  dernières images servies.
- **Pas de purge** : une image qu'aucun article n'utilise plus reste dans `news_images`.
- **Contenu** (`body`, `bodyEn`, `bodyPt`, 20 000 caractères au plus) : un petit sous-ensemble de Markdown, le même dans l'administration
  et dans le jeu : `## ` en début de ligne (intertitre), `- ` en début de ligne (puce), `**gras**`, `![légende](image)`
  seule sur sa ligne, ligne vide entre deux paragraphes. Tout le reste est du texte.

### Langues des textes de l'administration
Le français est obligatoire ; l'anglais (`…En`) et le portugais du Brésil (`…Pt`, colonnes `_pt` de
`V038__portuguese_texts.sql`) sont facultatifs, avec les mêmes longueurs maximales : `namePt` (personnages, portails,
évènements), `descriptionPt` (évènements), `titlePt` (cadeaux, nouveautés), `summaryPt` et `bodyPt` (nouveautés),
`reasonPt` (maintenance). Le moteur renvoie toutes les langues ; le client choisit : en portugais, le portugais, sinon
l'anglais, sinon le français. Les cadeaux de l'arène ont leur titre dans les trois langues.

### Maintenance et version du client

Les réglages du jeu sont changés depuis Maestro (onglet « Maintenance » de l'admin) par les requêtes d'administration
`getSettings`, `setMaintenance`, `setMinClientVersion` et `setTestClientVersion` (envoyées par Maestro seul, sur le canal Redis des requêtes).

- **Stockage** : la table `app_settings` (une seule ligne, `V006__settings.sql`) les garde ; le moteur les recopie
  dans la clé Redis `treasure_inc.settings` (JSON, sans expiration), que **l'API lit directement** : elle connaît donc la
  maintenance même quand le moteur est arrêté. Si Redis les a perdus, le moteur les relit en base et les y remet.
- **Instances** : chaque instance du moteur garde les réglages en mémoire, relus dans Redis toutes les
  `engine.settings.refresh` (5 s) : un changement fait sur une instance atteint les autres dans ce délai.
- **Maintenance** : activée (`enabled`), elle s'applique de `start` (tout de suite si absent) à `end` (jusqu'à ce qu'on
  la coupe si absent) ; passé `end`, le jeu reprend tout seul. Pendant ce temps, le dispatcher répond 503 avec la raison
  à toute requête du jeu (connexion, création de joueur, expéditions…). Les requêtes d'administration
  (`RequestHandler.admin` : `healthcheck`, `forceSync`, `sendGift`, réglages) restent servies.
- **Version minimale du client** (`minClientVersion`, `0` : toutes) : l'API la donne dans son `/healthcheck` ; le
  client Unity compare son `Application.version` et refuse la connexion en invitant à mettre l'application à jour.
- **Version en test interne** (`testClientVersion`, null : aucune ; `V030__test_client_version.sql`) : l'API la donne aussi
  dans son `/healthcheck`. Au démarrage, le client lit toujours celui de la production ; s'il a exactement cette
  version, il joue sur le serveur de DEV. Le même build passe ainsi du test interne au test ouvert : vider le réglage,
  puis promouvoir.

### Observabilité
- Logs structurés `clé=valeur` (lisibles et exploitables dans Kibana), JSON en production, **masquage automatique** des champs sensibles et troncature des charges volumineuses.
  Les paramètres des requêtes et les réponses ne sont écrits qu'au niveau `debug`, avec masqués (`***`) tous les champs
  dont le nom contient `private_key`, `privateKey`, `private-key`, `keyHash`, `password`, `secret` ou `token`, à toute
  profondeur : la clé privée renvoyée par `createUser` n'apparaît donc pas. Un message JSON invalide n'est décrit que
  par sa taille et la position de l'erreur (le message de l'analyseur pourrait en citer un morceau).
- Métriques **Prometheus** (Micrometer) et sondes de santé **SmallRye Health**.

## Organisation du code

```
src/main/java/.../engine
├── messaging   transport, dispatcher, contrat des handlers, format des réponses
├── user        joueurs : service, cache, verrou, persistance, handlers
├── item        objets : génération, équipements, cache, persistance, handlers
├── character   personnages : catalogue, niveaux, recrutement, équipement, cache, persistance, handlers
├── combat      combats : le personnage en combat, les monstres, le déroulement d'un combat ; `skill` : une classe par compétence
├── expedition  expéditions : creusage, envoi, obstacles, coffres, règles, noms générés
├── quest       quêtes quotidiennes et hebdomadaires, super-bonus : catalogue, tableaux des joueurs, récompenses, handlers
├── journal     journaux : catalogue, progression, récompenses, cache, persistance, handlers
├── showcase    vitrine du repaire : objets exposés, cache, persistance, handlers
├── stamp       récompense quotidienne : chemin de tampons, grande roue, cache, persistance, handlers
├── news        nouveautés : articles et images publiés depuis Maestro, copie Redis, persistance, handlers
├── shop        boutique : coffres mystère, équipements du jour, cartes au trésor, persistance, handlers
├── gift        boîte à cadeaux : envoi (Maestro), récupération, persistance, handlers
└── sync        synchronisation cache → base de données : planifiée, ou forcée par Maestro
```

Le code est organisé **par domaine métier** plutôt que par couche technique, chaque domaine exposant ses ports (interfaces) et ses adaptateurs Redis / PostgreSQL.

## Qualité

- Tests unitaires du dispatcher et des handlers (JUnit, Quarkus test).
- Configuration externalisée (YAML + profils), aucun réglage métier en dur.
- Images Docker JVM et **natives (GraalVM)** pour des démarrages rapides et une empreinte mémoire réduite.

## Lancer le projet en local

Prérequis : JDK 21, une instance PostgreSQL et une instance Redis.
Les paramètres de connexion se fournissent par variables d'environnement (convention Quarkus, par ex. `QUARKUS_DATASOURCE_USERNAME`, `QUARKUS_REDIS_HOSTS`…), jamais dans le dépôt.

```shell
./mvnw quarkus:dev          # mode développement avec rechargement à chaud
./mvnw test                 # tests
./mvnw package              # build JVM
./mvnw package -Dnative     # build natif (GraalVM ou build en conteneur)
```

## Auteur

Arnaud Boidard — conception et développement de l'ensemble du projet Treasure Inc.
