# TreasureIncENGINE_rebirth

Moteur de jeu serveur : Java 21, Quarkus, Hibernate Reactive Panache, client PostgreSQL réactif, Redis.
Non exposé : il reçoit les requêtes de l'API (et de Maestro) sur le canal Redis `message-log` et répond sur
`message-log-res`. L'état chaud des joueurs est dans Redis, écrit plus tard dans PostgreSQL (write-behind).

## Organisation
- `src/main/java/org/bogomips/treasureInc/engine/` : un paquet par domaine (user, item, character, expedition,
  combat, quest, gift, events, settings), `messaging` (transport, dispatcher, handlers), `sync` (Redis → PostgreSQL).
- `src/main/resources/application.yml` : configuration (profils `%dev`, `%test`).
- `src/main/resources/db/migration/VNNN__nom.sql` : migrations Flyway des bases existantes, jouées par un Job ArgoCD PreSync
  (image publique `redgate/flyway`, scripts clonés au tag de la release ; manifestes dans `TreasureIncK8S`). Schéma neuf : `treasure-inc-conf/bd`, puis `flyway baseline`.
- `README.md` : référence détaillée (types de requête, règles de jeu). Lire la section utile, pas tout le fichier.

## Commandes
```shell
./mvnw test                     # tests
./mvnw package -DskipTests      # jar pour src/main/docker/Dockerfile.jvm
./mvnw quarkus:dev              # mode dev (port 8088, PostgreSQL et Redis locaux)
```
Les dev services sont désactivés : `RequestDispatcherTest` (@QuarkusTest) a besoin de PostgreSQL
(`localhost:5432/test`) et de Redis (`localhost:6379`) ; les autres tests sont unitaires.

## Règles
- Ajouter une requête = ajouter un handler (bean CDI) ; ne pas toucher au transport ni au dispatcher.
- Toute écriture d'un joueur passe par sa session Redis et son verrou ; la synchronisation vit dans `sync`.
- Clés privées : jamais en clair en base (`sha256$<sel>$<hash>`), jamais dans les journaux.
- Changement de schéma : nouveau `VNNN__nom.sql` (sans `BEGIN`/`COMMIT`, Flyway ouvre la transaction ; jamais modifier un script déjà joué ; rétrocompatible avec le moteur précédent) ET mise à jour de `treasure-inc-conf/bd/create_db.sql`.
- Numéros d'objets (`graphics`, emplacements, raretés) partagés avec le client Unity : ne jamais réordonner.
- Version : voir `AGENTS.md` à la racine (version commune avec l'API).
