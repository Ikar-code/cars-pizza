# Cars Pizza — prise de commande vocale pour pizzeria

Application Android native (Kotlin, Jetpack Compose) pour une pizzeria où **un seul employé** prépare les pizzas
et prend les commandes. **Tout se fait à la voix, sans jamais toucher l'écran** : l'écran reste allumé et sert
uniquement à afficher (commande en cours, tickets à préparer). L'employé dicte la commande, l'application crée
un **ticket**, il le **valide** (ou le corrige / l'annule), puis le ticket rejoint la liste des commandes à préparer.
Il change l'état des tickets, gère le menu et consulte l'historique, toujours à voix haute.

> « Deux margherita et une reine, c'est tout. » → 2 × Margherita + 1 × Reine, ticket validé, total annoncé.

Toutes les phrases utiles sont dans [`docs/mains-libres.md`](docs/mains-libres.md).

Documents du projet : [`docs/cahier-des-charges.md`](docs/cahier-des-charges.md) (v1.0, novembre 2026) et
[`docs/schema.sql`](docs/schema.sql) (schéma SQLite).

## Fonctionnalités (cahier des charges §6)

| Réf. | Fonctionnalité | Où |
|---|---|---|
| F1 | Commande vocale en **écoute permanente** (aucun bouton) : dictée → texte | **Gemini 3.8 Live** (`voice/GeminiLiveClient.kt`), repli sur la reconnaissance Android |
| F2 | Micro externe (USB / filaire) s'il est branché, sinon micro de l'appareil | `voice/AudioCapture.kt` (`MicSelector`) |
| F3 | Analyse de la commande : pizzas du menu + quantités | outils Gemini (`voice/OrderTools.kt`) + `voice/CommandParser.kt` |
| F4 | Création du ticket : numéro, date/heure, lignes, total | `data/OrderRepository.kt` |
| F5 | Validation : relire, valider, corriger ou annuler avant enregistrement, à la voix | outils `read_order`, `remove_pizzas`, `validate_order`, `cancel_order` |
| F6 | Liste des commandes, triée par ordre d'arrivée | affichée en permanence ; lue à voix haute (`list_orders`) |
| F7 | Suivi de l'état : en attente → en préparation → terminée | « je lance le ticket 3 », « le ticket 3 est prêt » (`update_order_status`) |
| F8 | Saisie manuelle si la voix échoue | **remplacée** : l'application est mains libres, la reconnaissance Android prend le relais sans Gemini |
| F9 | Gestion du menu : ajout, modification, suppression, prix, disponibilité | à la voix (`add_menu_pizza`, `set_pizza_price`, `set_pizza_availability`, `delete_menu_pizza`) |
| F10 | Historique des commandes terminées (et annulées) | « montre l'historique » (`show_screen`) |

### Cycle de vie d'un ticket (§7)

1. L'employé dicte (le micro est toujours ouvert) → 2. transcription + reconnaissance des pizzas et quantités →
3. la commande en cours s'affiche pour relecture → 4. il valide, corrige ou annule →
5. à la validation, le ticket est **enregistré en base** (`PENDING`) et ajouté à la liste →
6. `PENDING` → `PREPARING` → `COMPLETED` (ou `CANCELLED`).

La commande en cours de dictée vit **en mémoire** ; rien n'est écrit en base tant qu'elle n'est pas validée.
La validation écrit en **une seule transaction** le ticket, ses lignes et la première ligne d'historique :
une commande validée n'est jamais perdue ni à moitié enregistrée (§9, fiabilité).

## Voix : Gemini 3.8 Live (mains libres)

```
micro (PCM 16 kHz) ─▶ VoiceGate ─▶ WebSocket Gemini Live ─▶ appels d'outils ─▶ ToolExecutor ─▶ OrderRepository (SQLite)
                                      ▲        │            commande, tickets, menu, écran
   voix du modèle (24 kHz) ◀──────────┘        └─ résultat renvoyé au modèle
```

- **Écoute permanente** : le micro s'ouvre au lancement et reste ouvert tant que l'appli est devant. Une session
  coupée (réseau, limite de durée de Gemini) est rouverte toute seule, avec un délai croissant. `VoiceGate` n'envoie
  à Gemini que les moments où quelqu'un parle (avec un peu d'audio avant et après) : pas d'heures de silence envoyées.
- Le modèle (`gemini-3.8-live`) comprend la phrase, **répond à voix haute en phrases très courtes** (l'employé ne lit
  pas l'écran) et ignore le bruit et les conversations avec les clients.
- **Il ne modifie jamais rien lui-même** : il appelle des outils (`voice/OrderTools.kt`). C'est l'application
  (`voice/ToolExecutor.kt`) qui rapproche le nom dit du menu en base, applique la modification et renvoie le résultat.
  Les prix et les totaux viennent donc toujours de la base, jamais du modèle.
- **Actions irréversibles** (annuler un ticket enregistré, supprimer une pizza) : l'outil refuse sans `confirmed = true`
  et le modèle demande « Je confirme ? » à voix haute ; seul un « oui » dit juste après permet de continuer.
- L'écran change à la voix (« montre le menu », « montre l'historique ») puis revient seul sur la commande après 25 s.
- Le menu disponible est envoyé au modèle à chaque session ; il peut appeler `read_menu` si le menu a changé.
- **Repli** sans clé, sans réseau ou si la clé est refusée : reconnaissance vocale d'Android **en boucle** +
  `CommandParser` et `ControlIntents` (tickets, pizzas épuisées, menu lu à voix haute, bilan). La synthèse vocale
  répond, et l'écoute ne reprend qu'après la fin de la voix. En repli, ajouter, changer le prix ou supprimer une pizza
  du menu demande Gemini ; le bruit ambiant est plus mal filtré.

### Clé API Gemini

Pas d'écran de réglages. La clé est lue **à la compilation** : ligne `gemini.apiKey=VOTRE_CLE` dans
`local.properties` (ignoré par Git) ou variable d'environnement `GEMINI_API_KEY`. Elle n'est jamais dans le dépôt,
mais elle se trouve dans l'APK : appareil unique de la pizzeria seulement. Pour une diffusion plus large, il faudrait
un petit serveur intermédiaire ou des jetons éphémères.

### Aucun toucher, vraiment ?

- Seule demande inévitable : **l'autorisation du micro**, une fois. Pour l'éviter : `adb shell pm grant fr.btssio.carspizza android.permission.RECORD_AUDIO`.
- L'écran reste allumé et l'appli en plein écran. Pour un vrai kiosque, épingler l'appli (« fixer l'écran ») ou en faire
  l'appli d'accueil de l'appareil, sinon un appui sur le bouton Accueil la ferme et coupe le micro.

## Base de données (Room / SQLite)

Le schéma de [`docs/schema.sql`](docs/schema.sql) est la référence : **une entité Room par table**
(`data/Entities.kt`), mêmes colonnes, mêmes clés étrangères, mêmes index, avec leurs DAOs (`data/Daos.kt`).
Au premier lancement, le menu de départ (`assets/db/seed.sql`, 8 pizzas modifiables) est inséré.
Room exporte son schéma dans `app/schemas/` au premier build (utile pour le MLD du dossier).

| Table | Rôle |
|---|---|
| `pizza` | Menu : nom, description, prix (centimes), temps de préparation, disponibilité |
| `ticket` | Commande : numéro (`AAAAMMJJ-NNN`, repart à 001 chaque jour), date, état, total |
| `ticket_item` | Lignes d'un ticket. Nom et prix unitaire **copiés** : modifier le menu ne réécrit pas les anciens tickets |
| `ticket_status_history` | Chaque changement d'état (affiché dans l'historique). Table indépendante, sans clé étrangère |
| `ingredient`, `pizza_ingredient`, `stock_movement` | Stock : présentes dans le schéma, **pas encore utilisées par l'application** (hors périmètre v1) |

Points d'attention :

- Prix en **centimes** (entiers) : aucune erreur d'arrondi.
- Room active les clés étrangères à l'ouverture (équivalent du `PRAGMA foreign_keys = ON` du script).
- **Contraintes `CHECK`** (quantité > 0, statuts autorisés, prix ≥ 0…) : Room ne peut pas les générer depuis une
  `@Entity`. Elles restent dans `docs/schema.sql` ; dans l'application elles sont appliquées par le code
  (enum `TicketStatus`, formulaires du menu, `OrderRepository`).
- Un ticket avec ses lignes et son historique se lit en une requête grâce à `@Relation` (`TicketWithRelations`).
- Supprimer une pizza du menu met `ticket_item.pizza_id` à `NULL` sans toucher aux anciens tickets.

## Architecture

- **MVVM** : `HandsFreeScreen` (affichage seul) → `HandsFreeViewModel` (micro, session, repli) → `ToolExecutor` → `OrderRepository` → DAOs → `PizzeriaDatabase` (Room / KSP).
- `CommandParser`, `ControlIntents` et `VoiceGate` n'ont aucune dépendance Android : testés en JVM pur (`CommandParserTest`, `ControlIntentsTest`, `VoiceGateTest`).
- Flux réactifs : les DAOs renvoient des `Flow`, les listes se mettent à jour toutes seules.
- Transactions : `db.withTransaction { … }` (validation d'un ticket, changement d'état + historique).
- Dépendance ajoutée : OkHttp (WebSocket Gemini Live).

## Lancer le projet

1. Ajouter `gemini.apiKey=VOTRE_CLE` dans `local.properties`.
2. Ouvrir le dossier dans **Android Studio**, laisser Gradle se synchroniser (JDK 17, SDK Android 35).
3. Lancer sur un **téléphone réel** (micro). Autoriser le micro une seule fois, puis ne plus toucher l'écran.
4. Tests : `./gradlew test`.

## Limites connues

- Gemini Live demande une connexion Internet. Hors ligne, c'est la reconnaissance Android (hors ligne selon l'appareil), avec moins de fonctions.
- Micro externe : USB et casque filaire ; le Bluetooth n'est pas géré.
- Pas d'encaissement, de synchronisation, d'impression de tickets ni de gestion de stock (hors périmètre v1).
- Le micro ne reste ouvert que tant que l'appli est devant (règle d'Android sans service au premier plan).
- À valider sur appareil réel : reconnaissance en cuisine (bruit), écho voix du modèle / micro, seuil de `VoiceGate`
  (0,03 par défaut), et consommation de l'écoute permanente. Le code n'a pas été compilé dans l'environnement de rédaction.
