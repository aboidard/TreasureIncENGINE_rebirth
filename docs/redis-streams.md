# Requêtes du moteur sur Redis Streams — conception

Statut : **en préparation**. L'implémentation est derrière un réglage (`engine.transport.*`) ; Redis Pub/Sub reste le
transport par défaut.

## 1. Le problème

Aujourd'hui l'API et Maestro publient chaque requête sur le canal Pub/Sub `message-log` et attendent la réponse sur
`message-log-res`, corrélée par `replyId`.

- **Chaque instance du moteur reçoit chaque requête.** Avec deux instances, un `recruit` débite les gemmes et tire
  les personnages deux fois (le verrou par joueur sérialise les deux exécutions, il ne les dédoublonne pas), un
  `createUser` crée deux comptes, un `sendGift` de Maestro envoie deux cadeaux à tous les joueurs. Le moteur ne peut
  donc pas avoir plus d'une instance.
- **Pub/Sub ne garde rien.** Une requête publiée pendant un redémarrage du moteur (ou une coupure de sa connexion
  d'abonné) est perdue : le client attend le timeout de l'API (5 s) puis reçoit 504.
- **Chaque instance de l'API reçoit toutes les réponses** et ignore les `replyId` qu'elle ne connaît pas (en
  journalisant une erreur « no callback ») : le coût grandit avec le nombre d'instances de l'API.

## 2. La cible

```mermaid
flowchart LR
    A1[API 1] -->|XADD| S[(Stream<br/>treasure_inc.requests)]
    A2[API 2] -->|XADD| S
    M[Maestro] -->|XADD| S
    S -->|XREADGROUP groupe engine| E1[Engine 1]
    S -->|XREADGROUP groupe engine| E2[Engine 2]
    E1 -->|PUBLISH replyTo| R1((message-log-res.api-1))
    E2 -->|PUBLISH replyTo| R2((message-log-res.api-2))
    R1 --> A1
    R2 --> A2
    E1 <-->|journal d'idempotence| J[(treasure_inc.requests.done.*)]
    E2 <--> J
```

### 2.1 Requêtes : un stream, un groupe de consommateurs

| Élément | Valeur |
|---|---|
| Stream | `treasure_inc.requests` (`engine.streams.requests`) |
| Groupe | `engine` (`engine.streams.group`), créé au démarrage par `XGROUP CREATE … $ MKSTREAM` (l'erreur `BUSYGROUP` est ignorée) |
| Consommateur | un nom par instance et par démarrage : `<HOSTNAME>-<aléa>` |
| Entrée | un seul champ `body` : l'enveloppe JSON actuelle, plus `replyTo` et `expiresAt` |

Enveloppe :

```json
{ "replyId": "6f1c…-uuid", "replyTo": "message-log-res.api-7f3a", "expiresAt": 1764520000000,
  "payload": { "type": "recruit", "params": { "user": "12345678900", "private_key": "…", "portal": "masterpack1" } } }
```

- **Producteurs** (API, Maestro) : `XADD treasure_inc.requests MAXLEN ~ 100000 * body <json>`. Le `MAXLEN ~` (approché,
  donc peu coûteux) borne le stream : 100 000 entrées de ~300 octets, une trentaine de Mo au pire. Il doit rester très
  au-dessus du nombre de requêtes en attente, sinon une entrée encore non acquittée pourrait être tronquée (elle est
  alors simplement perdue, comme aujourd'hui).
- **Moteur** : une boucle `XREADGROUP GROUP engine <moi> COUNT n BLOCK 2000 STREAMS treasure_inc.requests >`. Redis
  remet chaque entrée à **une seule** instance. Après traitement : réponse, puis `XACK`. Le nombre de requêtes en
  cours par instance est borné (`engine.streams.max-in-flight`, 64) : la lecture suivante ne demande que la place libre.
- **Reprise** : toutes les `engine.streams.claim-interval` (10 s), chaque instance fait
  `XAUTOCLAIM treasure_inc.requests engine <moi> 15000 0-0 COUNT 50` : elle reprend les entrées remises à une autre
  instance et non acquittées depuis `claim-min-idle` (15 s), c'est-à-dire celles d'une instance morte (ou bloquée).
  15 s dépassent largement un traitement normal (attente du verrou 5 s au plus) : une instance vivante ne se fait pas
  voler une requête en cours.
- **Démarrage** : une requête publiée pendant que **aucun** moteur ne tourne reste dans le stream et sera lue au
  démarrage suivant, si elle n'a pas expiré (ci-dessous).

### 2.2 Expiration : ne jamais exécuter une requête que plus personne n'attend

Le producteur écrit `expiresAt` (epoch ms) = maintenant + son propre timeout (API : 5 s ; Maestro : 10 à 30 s). Le
moteur **acquitte sans l'exécuter** une requête expirée (sans `expiresAt` : date de l'id du stream +
`engine.streams.max-age`, 30 s). Raisons :

- le client a déjà reçu 504 et va probablement réessayer : exécuter l'ancienne requête après coup ferait un doublon
  (un `recruit` payé deux fois) dont le joueur n'aurait pas eu la réponse ;
- c'est aussi le garde-fou contre un **message empoisonné** (qui ferait tomber chaque instance qui le traite) : il
  expire au bout de quelques secondes au lieu d'être repris indéfiniment ; pas besoin de compteur de remises ni de
  file de messages morts pour l'instant.

Conséquence assumée : la reprise d'une instance morte ne sert qu'aux requêtes longues (Maestro) ; pour une requête du
jeu (5 s), elle ne fait qu'acquitter des entrées expirées. Le vrai gain pour le jeu est ailleurs : plus de double
exécution, plusieurs instances du moteur, et un redémarrage progressif (rolling update) sans perte puisque l'autre
instance lit le stream.

### 2.3 Réponses : un canal Pub/Sub par instance d'API

Chaque instance de l'API (et de Maestro) choisit au démarrage un identifiant et s'abonne à
`message-log-res.<instance>` ; elle le met dans `replyTo`. Le moteur publie la réponse sur `replyTo`, ou sur le canal
commun `message-log-res` quand la requête n'en a pas (producteur ancien).

Options étudiées :

| Option | Pour | Contre |
|---|---|---|
| Canal commun (aujourd'hui) | rien à changer | chaque API reçoit toutes les réponses, coût × nombre d'instances |
| **Canal Pub/Sub par instance** (retenu) | une seule livraison, aucune clé à nettoyer (un canal n'est pas une clé), latence minimale | une réponse publiée pendant une coupure de l'abonné est perdue |
| Stream de réponse par instance | réponse durable | il faut lire en bloquant, borner et supprimer le stream d'une instance morte (`EXPIRE`) ; la durabilité ne sert à rien : celui qui attend la réponse est une promesse en mémoire dans *cette* instance, qui disparaît avec elle |

La réponse n'a de valeur que pour l'instance qui l'attend, tant qu'elle l'attend : un canal par instance suffit. Si
l'abonné est coupé, la requête se termine en 504 comme aujourd'hui ; l'action, elle, a été faite une fois et une seule.

Sécurité : le moteur n'accepte comme `replyTo` qu'un nom qui commence par `<engine.channels.replies>.` (sinon il
répond sur le canal commun) : une requête ne peut pas le faire publier sur le canal des requêtes ni ailleurs.

## 3. Idempotence : un message rejoué après une panne

Une entrée remise mais pas acquittée (panne en plein traitement, ou entre la réponse et le `XACK`) sera reprise par
une autre instance. Il faut donc savoir quelles requêtes peuvent être rejouées.

### 3.1 Classement des requêtes

| Requête | Rejouer est… | Pourquoi |
|---|---|---|
| `healthcheck`, `login`, `getItems`, `getPrivateItems`, `getCharacters`, `getPortals`, `getQuests`, `getGifts`, `getEvents`, `getSettings`, `listEvents` | sans danger | lecture (ou écriture qui ne dépend que de l'instant : `lastLogin`, tirage du tableau de quêtes de la période) |
| `equipItem`, `unequipItem`, `setMaintenance`, `setMinClientVersion`, `saveEvent`, `deleteEvent`, `forceSync` | sans danger | l'état final est le même quel que soit le nombre d'exécutions |
| `recruit` | **dangereux** | débite les gemmes et tire de nouveaux personnages à chaque exécution |
| `createUser` | **dangereux** | un compte de plus, dont la clé ne serait jamais remise |
| `sendGift` | **dangereux** | un envoi de plus à tous les joueurs ciblés |
| `digCase` | **dangereux** | la première exécution paie ; une panne entre le débit et l'enregistrement de la case ferait payer deux fois |
| `startExpedition`, `startEventExpedition` | **dangereux** | débit ; un rejeu répond 409 (personnage parti) au lieu de la vraie réponse, avec le déroulé du combat |
| `generateItemsForUser` | **dangereux** | le coffre ne s'ouvre qu'une fois : un rejeu répond 404 et le client ne voit jamais ses objets |
| `sellItems`, `claimQuest`, `claimGift` | **dangereux** | état protégé (404 / 409 au rejeu) mais la réponse rejouée est fausse |

Tout type **absent de la liste « sans danger » est traité comme dangereux** : une nouvelle requête est protégée par
défaut (`StreamRequestProcessor.REPLAY_SAFE`).

### 3.2 Journal d'idempotence (clé = `replyId`)

Pour une requête dangereuse, avant d'appeler le handler :

```
SET treasure_inc.requests.done.<replyId> "pending" NX EX 600
```

| Résultat | Que fait le moteur |
|---|---|
| la clé n'existait pas | exécute ; puis `SET … <réponse JSON> EX 600` ; puis publie la réponse ; puis `XACK` |
| la clé contient une réponse | ne réexécute pas : republie la réponse enregistrée, `XACK` (panne entre l'enregistrement et l'acquittement) |
| la clé vaut `pending` | une autre exécution a commencé et n'a pas fini (panne en plein traitement) : l'issue est **inconnue**. Le moteur ne réexécute pas, répond **409** `{"message": "request outcome unknown"}` et acquitte. Le client recharge son état. |

- Le `replyId` doit être unique : l'API passe de `Math.random().toString(36)` (10 caractères) à `crypto.randomUUID()`,
  Maestro utilise déjà un UUID.
- 600 s couvrent largement la reprise (15 s) et l'expiration (≤ 30 s) ; seules les réponses des requêtes dangereuses
  sont gardées (quelques Ko chacune), les lectures ne passent pas par le journal.
- Limite assumée : ce n'est pas du « exactement une fois ». Le handler écrit dans Redis et en base sans transaction
  commune avec le journal ; une panne en plein handler laisse un état partiel, comme aujourd'hui. Le journal garantit
  seulement qu'une requête dangereuse n'est **jamais exécutée deux fois** (au plus une fois) et que sa réponse est
  rejouée si elle a été calculée.

## 4. Migration sans coupure

Réglages du moteur :

```yaml
engine:
  transport:
    pubsub: true    # écoute engine.channels.requests (défaut)
    streams: false  # consomme engine.streams.requests (défaut : non)
```

Réglage de l'API : `ENGINE_TRANSPORT=pubsub|streams` (défaut `pubsub`). Maestro : `maestro.engine.transport` (à
faire). Dans tous les modes, l'API envoie `replyTo` et écoute son canal personnel **et** le canal commun.

1. **Moteur v+1, une seule instance, les deux transports** (`pubsub: true`, `streams: true`). Il répond sur `replyTo`
   quand il y en a un. Rien ne change pour les producteurs.
2. **API (puis Maestro) en `streams`**, instance par instance (rolling update). Pendant la bascule une partie des
   requêtes arrive par Pub/Sub, l'autre par le stream : le moteur sert les deux. Retour arrière : remettre
   `ENGINE_TRANSPORT=pubsub`.
3. **Moteur `pubsub: false`**, quand plus aucun producteur n'utilise Pub/Sub (le compteur
   `engine_requests_total{transport="pubsub"}` reste à zéro).
4. **Plusieurs instances du moteur** : seulement maintenant. Tant que `pubsub: true`, deux instances exécuteraient
   deux fois les requêtes arrivées par Pub/Sub.

## 5. Impact sur Maestro

- `RedisEngine.request` : en mode streams, `XADD` au lieu de `PUBLISH`, avec `expiresAt` = maintenant + son timeout,
  et `replyTo` = `message-log-res.maestro-<uuid>` (un canal par instance, abonné une fois au démarrage plutôt qu'un
  abonnement par requête comme aujourd'hui).
- `sendGift` est la requête la plus dangereuse de Maestro : avec le stream et le journal, un envoi n'est plus jamais
  doublé, même avec plusieurs moteurs.
- `GET /admin/status` peut montrer la santé du bus : longueur du stream (`XLEN`), requêtes en attente
  (`XPENDING` résumé), retard du groupe (`lag` de `XINFO GROUPS`, Redis 7), consommateurs (`XINFO CONSUMERS`).
- Le compteur de charge (`treasure_inc.stats.requests.*`) ne change pas : il est tenu par le moteur.

## 6. Métriques

Côté moteur (Micrometer, `/q/metrics`) :

| Métrique | Sens |
|---|---|
| `engine_requests_total{transport, outcome}` | requêtes reçues par transport (`pubsub`, `streams`) et issue : `processed`, `replayed` (réponse rejouée du journal), `unknown` (pending d'une autre exécution, 409), `expired`, `rejected` (malformée) |
| `engine_stream_claimed_total` | entrées reprises à une autre instance par `XAUTOCLAIM` |
| `engine_stream_in_flight` | requêtes du stream en cours sur cette instance |

À ajouter (Maestro ou un job du moteur) : longueur du stream, nombre d'entrées en attente et leur âge, retard du
groupe. Alerte utile : `pending` qui grandit, ou `expired` non nul en régime normal (moteur trop lent ou arrêté).

## 7. Ce qui reste à faire

- Maestro en mode streams (§ 5).
- Supprimer les consommateurs morts du groupe (`XGROUP DELCONSUMER` pour ceux sans entrée en attente et inactifs
  depuis un jour, via `XINFO CONSUMERS`) : un nom de consommateur nouveau à chaque démarrage les accumule.
- Jauges de santé du stream (§ 6) et alertes.
- Test de charge (`stresstest-TI`) avec deux instances du moteur.
- Ajuster `MAXLEN` et `claim-min-idle` après mesure.
