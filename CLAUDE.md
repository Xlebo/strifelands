# Strifelands

Free-to-play real-time card battler for Android. 1v1 real-time matches (PvP or against a server-side bot), no pay-to-win, each player builds a deck of 8 from a pool of 13 cards.

## Tech Stack

- **Game client**: LibGDX (Kotlin) — targets Android + Desktop (Desktop for dev testing)
- **Server**: Ktor (Kotlin) + WebSockets — authoritative game simulation
- **Serialization**: `kotlinx-serialization` JSON throughout
- **Deployment**: none required — runs locally; optional free hosting on Render via the `Dockerfile` (see Deployment)

## Module Structure

```
:server          — Ktor JVM application (authoritative server)
:game:core       — LibGDX game logic, shared across platforms
:game:android    — Android launcher + native libs
:game:desktop    — Desktop launcher for development/testing
```

## How to Run

**Server (local):**
```
./gradlew :server:run
```

**Desktop game (connects to local server):**
```
./gradlew :game:desktop:run
```

**Desktop game against a local server in one go:** `./gradlew :game:desktop:testRun` starts the server itself (unless something already answers `/health` on :8080; log in `game/desktop/build/testRun-server.log`), opens the game against `ws://localhost:8080/ws` and stops the server it started when the window is closed.

**Android:** Build and install via IntelliJ IDEA's Android run configuration. Requires Android SDK installed and a physical device or emulator.

## Game Design

**Arena** (`shared/.../Arena.kt` is the single source of the geometry, 1 tile = 100 units): x 0…1900 (19 tiles), y 0…3000 (30 tiles). Low y is player 0's side, high y is player 1's. Across: 2 pad, tower (3 tiles), 2 pad, castle (5), 2 pad, tower (3), 2 pad. Along, per side from the back edge: 1 pad, castle (3 tiles deep), tower (3), 7 tiles to the bridge; the two-tile river (y 1400–1600) splits it. Ground units cross only on one of three one-tile-wide bridges at x=350 / 950 / 1550, each lined up with the centre of a tower (the side bridges with the towers, the middle one with the castle, so it leads straight at the castles and is covered by both towers). Flying units ignore the river.

Tower positions (towers are rectangles, `Arena.towerHalfW/towerHalfH`: tower 3 x 3 tiles, castle 5 x 3):
- P1: Tower(350,550), Castle(950,250), Tower(1550,550)
- P2: Tower(350,2450), Castle(950,2750), Tower(1550,2450)
(`Arena.towerY/castleY`. A troop that is shoved off the side of a bridge slides back onto it (`Pathing.clampGround`).)

**Placement:** troops go on your own bank only, on whole tiles (the whole width, from the river to the back edge including behind the castle; y 0…1400 for P0, 1600…3000 for P1). The server snaps the aimed point to the centre of its tile (`Arena.snapTroop`) and rejects tiles under (inside the footprint of) a standing tower (`INVALID_PLACEMENT`). The client shows a bright tile grid on the allowed tiles and red on everything else, plus a draft (`PlacementPreview`, `ArenaRenderer.renderPlacementPreview`): the target tile and a hitbox circle per troop. If the aimed tile is not allowed the draft is a suggestion: the aimed tile is crossed out in red with a line to the nearest allowed tile within two tiles (`Arena.suggestTroopTile`), and that tile is what gets played; with no allowed tile that close there is no draft and releasing plays nothing. The client sends the already valid tile centre, the server stays strict. Press/drag shows the draft, releasing plays the card (desktop: it follows the mouse, a click plays). Spells (Fireball, Shock) can be cast anywhere, including the opponent's half, are not snapped and show their blast circle.

**Pockets:** when an enemy tower falls, the player who destroyed it may deploy troops on that side of the enemy bank (`Arena.unlockedPockets` / `isPocketTile` / `troopTile`): from the river up to 3 tiles short of the enemy castle's front edge (`POCKET_CASTLE_GAP`), and on its side without the middle column (x < 900 or > 1000: the road to the castle stays closed); when both towers of the enemy are down the pocket is the whole width, middle included. Never closer than 3 tiles to the castle. Same tile rules as on the own bank (snapped to tile centres, not under a standing tower, `INVALID_PLACEMENT` otherwise); the client shows the pocket as an allowed area with grid and border, and `suggestTroopTile` can suggest its tiles. Only towers unlock, not the castle; the opponent gets nothing from it.

**Hand cycling:** of the 8 deck cards only four are playable at a time. The server shuffles each player's deck at match start (`CardCycle` in `GameState.kt`, `GameState.setDeck`): the first four are the hand, the other four wait in the queue. A played card goes to the back of the queue and the first queued card takes its slot in the hand (slot order is stable, so the tray does not jump). A card outside the hand is rejected with `INVALID_CARD` (no elixir is charged, nothing cycles). `GAME_STATE_UPDATE` carries `hand` (4 cards) and `nextCard`; the tray (`CardHandUI`) shows the four cards plus a small NEXT preview and greys out a slot from the moment its card was sent until the new hand arrives. Bots only play cards from their hand (`BotView.hand`); a state without a cycle (tests) allows every card.

**Gold (code name `elixir`):** in the UI the resource is gold (a row of ten coin stacks above the tray, gold coin cost badges, clock phases GOLD x1 / DOUBLE GOLD); the protocol and server keep the names `elixir`, `myElixir`, `NOT_ENOUGH_ELIXIR`. Starts 5, max 10, **0.7/sec (`ELIXIR_REGEN`) for the first 2 minutes, double that (1.4/sec) in the 3rd minute and in overtime**; `elixirRate` sent to clients is the multiplier on 0.7 (1 or 2) (`GameLogic.elixirRate`, sent to clients as `elixirRate`). Each card costs elixir; the server rejects plays you can't afford (`NOT_ENOUGH_ELIXIR`) and the client shows a red flash + buzz. The bar sits above the card tray with a number badge.

**Win:** Destroy enemy Castle, or most towers after the 3-minute timer. Level towers at 3:00 start a **1-minute overtime (sudden death)**: the first tower to fall decides it (`GameState.overtime`, `GameStateUpdate.overtime`; `timeRemainingMs` then counts the overtime minute; ends with reason `TIMER_EXPIRED`). If the overtime minute also ends level, or both castles fall on the same tick, it is a **draw** (`GAME_ENDED` reason `DRAW`, winner -1). Max match length is 4 minutes. The client shows a clock in the top right corner (`MatchTimerUI`) with the phase: ELIXIR x1 / DOUBLE ELIXIR / SUDDEN DEATH.

**13 cards; each player picks a deck of 8** (`Decks.DEFAULT` = the first 8 below, used by old clients and for invalid decks):

| Card | Elixir | HP | DMG | Speed | Range | Targets | Notes |
|---|---|---|---|---|---|---|---|
| Knight | 3 | 1200 | 120 | 60 | melee | Ground | Tanky melee |
| Archer | 3 | 340 | 60 | 60 | 6.0 | All | Ranged, spawns 2 |
| Giant | 5 | 3000 | 140 | 40 | melee | Buildings | Ignores troops |
| Fireball | 4 | — | 600 | — | AoE r=3.5 | Enemy only | Spell, flies 1.2 s (`flightTicks`) then damages whatever is in the circle |
| Bats | 3 | 240 | 55 | 80 | 2.0 | All | Flying, spawns 3 |
| Raiders | 5 | 900 | 100 | 60 | melee | Ground | Spawns 4 |
| Rifleman | 4 | 580 | 180 | 60 | 6.5 | All | Hard-hitting ranged |
| Ironclad | 4 | 1200 | 380 | 60 | melee | Ground | Slow, high DMG |
| Shock | 2 | — | 160 | — | AoE r=2.5 | Enemy only | Spell, lands after 2 ticks, stuns (no attacks for 0.5 s) |
| Scamps | 2 | 200 | 80 | 110 | melee | Ground | Fast, spawns 3 |
| Slingers | 2 | 110 | 50 | 100 | 5.0 | All | Ranged, spawns 3 |
| Sharpshooter | 5 | 320 | 260 | 45 | 9.0 | All | Archer with the longest troop range, slow shots |
| Skeletons | 3 | 80 | 40 | 80 | melee | Ground | A horde: spawns 8 (two rows of four), tiny |

## Server Architecture

**Authoritative model:** server runs all simulation. Clients send actions only; render what server says.

**Game loop:** 20 ticks/sec (50ms/tick) via Ktor coroutine in `GameRoom`.

**Fairness rule:** unit and tower attacks of one tick are decided from the state at the start of the tick and applied together afterwards, so list order (= player seat) never gives a free hit. Spells never hurt the caster's own side. The bot tournament (`BotTournamentTest`) guards seat fairness.

**Movement & targeting:** ground units path around the river (`Pathing`: walk to the bridge with the shortest trip, cross, continue; `Pathing.clampGround` keeps them out of the river); melee units cannot hit across the river, ranged ones can. Units only notice enemy troops within their sight range, `GameLogic.sightRange`: the larger of 3 tiles and the card's range + half a tile, measured between hitbox edges (so ranged troops see further than melee ones). With nobody in sight a ground troop marches on the towers along its lane (`Arena.laneBridgeX`): only troops within 1.5 tiles of the middle bridge's centre (x 800–1100) take the middle bridge — however close to the castle they stand, the middle road does not exist for anyone further out — and go for the castle (also after crossing, unless they see a troop), all others take the side bridge on their own side and go for that tower (another tower if that one is down); flyers take the nearest tower or castle (by design: the castle lies behind the towers, so flyers go for it only once both towers of the side are down). The route is kept when a tower falls: a marching ground troop always crosses at its lane's bridge (`Pathing.waypoint(..., bridgeX)`), and if its lane's tower is gone it picks the nearest remaining tower by way of that bridge, so it never turns towards another bridge. Giants ignore troops. The client draws dirt roads from each bridge to its tower (`BattleScene.buildArena`).

**Vocabulary:** there are only Towers (3 x 3, one gun in the middle) and the Castle (5 x 3, two cannons). The code says `TowerType.TOWER` / `CASTLE`, `TOWER_RANGE`, `CASTLE_RANGE`, `Arena.CASTLE_X`, `towerY`, `castleY`; on the wire the old names stay (`KING`, `PRINCESS`, `KING_DESTROYED`) via `@SerialName`, so old clients still parse everything.

**Castle activation:** a castle does not shoot until one of its own towers has fallen or the castle itself has taken damage (`TowerData.active`, `GameLogic.wakeCastles`; once awake it stays awake; sent as `TowerState.active`, default true). Towers are always active. The client keeps the cannons stowed while the castle sleeps and raises them (with a cannon sound) when it wakes.

**Castle cannons:** two cannons (`TowerData.guns`, `Arena.cannonX/cannonY`: `CANNON_DX` = 240 left and right of the castle's centre, `CANNON_DY` = 100 towards the enemy), each with its own cooldown and focus, `AttackEvent.gun` says which one fired. `CASTLE_RANGE` = 740, measured from the cannon: derived as the distance needed to hit a Rifleman (`RIFLEMAN_RANGE` = 650) that stands in front of the middle of the castle and shoots at it, so the castle never fails to answer such a Rifleman (`CastleTest`). It is fine that this also reaches troops that attack the tower on the other side from the inside. Bots count the castle's help in defence only when it is awake and a cannon reaches.

**Tower range:** a tower reaches half a tile less than its distance to the near end of the bridge in front of it (`TOWER_RANGE` = 800, derived from `Arena`, measured from the tower's centre), the castle's cannons 740 (`CASTLE_RANGE`, see Castle cannons), to the edge of the target's hitbox. Ranged troops are tuned against it in `CardDefs` (not hard-coded): Sharpshooter 9 tiles (a tile more than a tower), Archer 6 (half a tile less than the Rifleman), Rifleman 6.5 (1.5 less), Slingers 5 (a tile less than the Archer).

**Focus:** towers and troops lock on their first target (`focusUnit` on `UnitData`/`TowerData`, `focusTower` for troops) and keep it until it dies, leaves the tower's range / the troop's sight, or the shooter is stunned by Shock. A tower locks only onto troops that are in range (nearest first). A troop locks onto a tower once it starts hitting it, so passing enemies do not distract it; before that it still switches to troops that come into sight.

**Weight classes** (`Footprints.WeightClass`, `WeightTest`): every troop is in one of five classes that give its hitbox radius and default weight: TINY (r 20, weight 1: Bats, Scamps, Slingers, Skeletons), LIGHT (25, 2: Archer, Rifleman, Sharpshooter), MEDIUM (38, 4: Raiders, Knight), HEAVY (48, 8: Ironclad), HUGE (65, 16: Giant). When a troop spawns its weight is the class weight times a random factor of ±20% (`UnitData.mass`, from `GameState.rnd`, seeded in simulations; the hitbox never changes, and the classes are a factor 2 apart so they never overlap), so of two troops of one class one always clearly wins a collision.

**Collisions:** every troop is a circle (`Footprints.unitRadius`, shared with the client). Ground troops push each other apart and cannot enter a standing tower (`Collisions.resolve`; towers are solid rectangles, `Arena.distToTower` gives the distance to one); flyers collide only with other flyers. The heavier troop gives way less, and the lighter one is also **shoved**: pushed back along the contact line and sideways (the side is picked by its id), the more the bigger the weight difference (`SHOVE_BACK`, `SHOVE_SIDE`), so a giant ploughs through a crowd and a lighter troop that meets a heavier one head-on is shouldered back or aside. Attack ranges are measured from hitbox edge to hitbox edge (melee range 40; a tower's edge is its rectangle). Spells hit what their circle touches. On a bridge the whole hitbox stays on it (`Pathing.clampGround(x, y, radius)`: the centre stays within half a tile minus the radius, a giant walks down the middle line) and troops queue single file: there they are pushed apart along the bridge only, so wide troops never squeeze past each other. Only troops that fit side by side in the lane (two TINY or LIGHT ones, together at most one tile wide, `Collisions`) are pushed apart across the bridge and walk abreast. At the bridge mouth a troop is let onto the bridge only when its centre is (nearly) in the lane (`Pathing.clampGround`), so nobody is teleported sideways. **A troop that cannot be placed validly does not move** (`GameLogic.keepValid`, `OVERLAP_TOLERANCE`): when the collisions of a tick leave two troops overlapping more than they did at the start of the tick, the one that moved into the other goes back to where it stood, so a crowd that presses on a giant on a bridge waits instead of stacking up. A shoving (stuck) troop whose veer ran into somebody tries the other side next tick (`UnitData.wiggleFlip`), so the rule never freezes a column for good. **Unstick** (`GameLogic.trackStuck`, `UnitData.stuckTicks/pushTicks`, `UnstickTest`): a ground troop that wants to walk but gets hardly anywhere for 0.5 s (e.g. two archers locked side by side in front of a one-tile bridge) counts 1.5 times heavier in collisions for 1.5 s (`PUSH_BOOST`), so it shoulders the others aside and a lock breaks; while it shoves it also veers 35° off its course to a side picked by its id (`wiggle`), so two enemies that meet head-on (two giants on the middle bridge, which is too narrow to pass each other side by side) shove one another off the bridge and slip past on open ground; nobody passes through anybody.

**Tick order:** advance elixir → decrement timer → move/attack units → tower auto-attack → remove dead → check win → broadcast `GAME_STATE_UPDATE`

**Disconnects / reconnect:** a dropped player does NOT stop the match. The room keeps simulating and the player has `GameRoom.DISCONNECT_GRACE_MS` (30 s) to come back, then forfeits (`GAME_ENDED` reason `FORFEIT`; `LEAVE_MATCH` forfeits at once). There is no login: `playerId` (UUID, stored on the device on Android; random per launch on desktop, override with `-Dplayer.id=`) is the session token. `JOIN_QUEUE` from a player with a running match re-attaches them (`MatchFound` again, then state updates); `resume=true` means "I was mid-match": if the room is gone the server replies with the stored result, or `ABANDONED` (e.g. after a server restart) instead of queueing. `GAME_STATE_UPDATE` carries `opponentConnected` / `opponentGraceMs`. A client that stops reading is dropped after 2 s so it cannot stall the loop. The client keeps the last state and shows "reconnecting" (`ClientGameState.connected`), retrying every 1 s. Anyone who knows a `playerId` can take over that seat — fine for the MVP, add real auth before a public release. Tests: `ReconnectTest` (server) and `ReconnectIntegrationTest` (real client + TCP proxy cut) in `game/core`.

**Key classes to build:**
- `GameRoom` — holds two `WebSocketServerSession`s, owns `GameState`, runs the loop
- `GameLogic` — pure functions: `tick()`, `applyCardPlay()`, movement, combat
- `CardValidator` — rejects `NOT_ENOUGH_ELIXIR`, `INVALID_PLACEMENT`, `INVALID_CARD`
- `MatchmakingService` — `ConcurrentLinkedQueue`; when size ≥ 2, creates `GameRoom`
- `Messages.kt` — sealed classes for all WebSocket message types

## Message Protocol

All messages: JSON with `"type"` discriminator field. Use `kotlinx.serialization` sealed classes with `classDiscriminator = "type"`.

**Client → Server:**
```json
{ "type": "JOIN_QUEUE", "playerId": "device-uuid" }
{ "type": "PLAY_CARD", "card": "KNIGHT", "x": 512.0, "y": 620.0 }
{ "type": "LEAVE_MATCH" }
```

**Server → Client:**
```json
{ "type": "MATCH_FOUND", "roomId": "abc123", "playerIndex": 0 }
{ "type": "GAME_STATE_UPDATE", "tick": 142, "timeRemainingMs": 163000, "myElixir": 7.4, "opponentElixir": 5.1, "units": [...], "towers": [...] }
{ "type": "GAME_ENDED", "winner": 0, "reason": "KING_DESTROYED" }
{ "type": "CARD_PLAY_REJECTED", "reason": "NOT_ENOUGH_ELIXIR" }
```

## Client Architecture

**Thread safety:** WebSocket runs on coroutine dispatcher; LibGDX renders on its own thread. Use `AtomicReference<ClientGameState>` — network writes swap atomically, render reads with `.get()`.

**Coordinate mapping:** `scale = screenHeight / 1800f`. All server world coords × scale before drawing.

**Menu / decks / modes:** `MenuScreen` has two tabs. BATTLE: mode (PvP or BOT) and, for BOT, the bot personality (RUSHER, DEFENDER, CHAOS, COACH = away from keyboard, never plays; MASTER = the strongest, it beats every other bot from either seat), then PLAY. DECK: tap a deck slot, then a collection card (or the other way round); a card already in the deck swaps places. Choices persist in LibGDX Preferences (`MenuStore`, pure logic in `DeckModel`/`MenuChoices`). `JoinQueue(playerId, deck?, mode, bot?, resume)`: the server validates the deck (8 distinct cards, else `Decks.DEFAULT`), `CardValidator` rejects cards outside it with `INVALID_CARD`. Bot matches run on the server (`GameRoom` with a bot `Seat`, bots in `server/.../bots/Bots.kt` decide every 10 ticks through the normal play queue, each with its own deck); human is always seat 0, the match starts at once, `playerId` of the bot seat starts with `bot:`. PLAY AGAIN reuses the last choice (`GameWebSocketClient.joinQueue()`).

**Screen flow:** MenuScreen → MatchmakingScreen → GameScreen → ResultScreen

**Card placement UX:** tap card → SELECTING mode → tap arena (own half) → send PLAY_CARD

**Rendering:** 3D low-poly. `ArenaRenderer` = `BattleScene` (tilted orthographic camera, arena, rigged unit/tower models, projectiles, effects) + a 2D overlay (HP bars, placement zone, elixir bar). Server (x, y) maps to 3D (x, height, -y). Taps are picked against the ground plane via `ArenaRenderer.pickWorld`.
- Models are generated, not hand-made: `python tools/models/generate_models.py` writes `.g3dj` files to `game/core/src/main/resources/models/` (loaded from the classpath, so Android needs no asset config). Edit the script, re-run, commit both.
- Animation is procedural (`render/Poses.kt`) on named nodes (`arm_r`, `leg_l`, `wing_l`, `turret`, ...). Sign conventions are documented in `Rig.kt`.
- Server sends `attacks` / `spells` events in `GAME_STATE_UPDATE`; the client uses them to trigger attack animations and projectiles. Damage is already applied server-side, projectile flight is cosmetic. Events travel via `BattleEvents` queues so none are lost between frames.
- Dev preview with no server (scripted battle, optional screenshots): `./gradlew :game:desktop:run -Ppreview` and `-Ppreview.script="3@500,900,520=C:/tmp/a.png"` (see `ModelPreviewScreen`).
- The board is always shown from the local player's side (`BattleScene.setViewer`): player 1's camera is rotated 180° so their own towers are at the bottom of the screen. All picking/projection goes through the camera, so game logic keeps using server coordinates.
- Card art (`game/android/src/main/assets/cards/*.png`) is rendered from the 3D models: `./gradlew :game:desktop:run "-Pcardart=<abs path to that folder>"` (see `CardArtScreen`). Re-run after changing the models.
- UI font: `python tools/fonts/generate_font.py` renders Roboto (SIL OFL, `tools/fonts/OFL.txt`) into `assets/fonts/ui.fnt/png` at 64 px; `ui/UiFont.kt` loads it mip-mapped and `font.setUiScale(s)` keeps the old scale numbers (1 ≈ 15 px). Always use `setUiScale`, never `data.setScale(x)` with one argument (it would be 4× too big).
- Menu screenshot without a server: `./gradlew :game:desktop:run "-Pmenushot=<png>" -Pmenutab=DECK -Pmenumode=BOT` (it also writes your saved choices, delete `~/.prefs/strifelands` afterwards).
- App icon / logo: `python tools/icon/generate_icon.py` (Pillow) draws a castle behind a stack of gold coins and writes the Android adaptive icon (`game/android/src/main/res/mipmap-*`), `tools/icon/logo_512.png` (store logo) and the desktop window icons (`game/desktop/src/main/resources/icons`). Edit the script, re-run, commit both.
- Audio: music, stingers and SFX are synthesised by `python tools/audio/generate_audio.py` into `game/android/src/main/assets/audio/` (original compositions; edit the note tables in the script). `audio/SoundManager.kt` plays them (volumes at the top of the file; failures never crash the game).
- Assets in `game/android/src/main/assets` are read with `Gdx.files.internal`; the desktop `run` task uses that folder as its working dir. Models stay on the classpath.

**Key classes to build:**
- `GameWebSocketClient` — singleton, manages connection + reconnect
- `MessageHandler` — dispatches inbound JSON to typed handlers
- `ArenaRenderer` — draws towers, units, HP bars via `ShapeRenderer`
- `CardHandUI` — bottom tray, grays out cards you can't afford
- `CardPlacementController` — handles tap-select-place flow

## Testing

`./gradlew test` runs everything (also in CI, `.github/workflows/ci.yml`: tests, desktop compile, Docker image + `/health`).
- **Pure logic:** `GameLogicTest`, `CardValidatorTest`, `DisconnectTrackerTest`, `MessagesTest` (protocol must stay backward compatible).
- **WebSocket scenarios:** `ReconnectTest` (server, in-memory sockets); `ReconnectIntegrationTest` (`game/core`: the real client + a TCP proxy that cuts the connection).
- **Bots** (`server/.../bots/Bots.kt` in main, they are also the in-game opponents; `CoachBot` is the AFK baseline the others must beat, `MasterBot` the benchmark: `BotMatchTest` requires it to beat Rusher/Defender from both seats and Chaos in 90 %): `Bot` decides from a `BotView` (= what a client sees), so the same bots run in-process (`MatchSimulator`, full 3-minute match in milliseconds, checks invariants every tick) and over sockets (`BotSocketMatchTest`, ~6 s real time). `BotTournamentTest` prints a win matrix (`./gradlew :server:test --tests '*BotTournamentTest' -i`). Add a bot or a pairing there when balancing or adding a mechanic.
- `KnownIssuesTest` holds `@Ignore`d tests for known bugs; remove the `@Ignore` when you fix one.
- Do not pipe long Gradle output into `head` (it stalls the build) and do not run two test builds at once (`cleanTest` collides).

## Implementation Milestones

1. Gradle skeleton compiles, desktop window opens
2. Server WebSocket — accepts connections, echoes messages
3. Message protocol — sealed classes serialize/deserialize (unit tests)
4. Matchmaking — two clients connect, both receive MATCH_FOUND
5. Server game loop — ticks at 20/sec, elixir increments, timer counts down
6. Unit simulation — spawn, move, attack, die; tower combat; win detection
7. Card validation — CardValidator + Fireball spell; unit tests
8. **Client network — connects to server, receives state, logs to console ← FIRST E2E TEST**
9. Arena rendering — ShapeRenderer draws units, towers, HP bars, elixir bar, timer
10. Card hand UI + input — select card, tap to place, send PLAY_CARD
11. Full screen flow — all screen transitions working
12. Android build — runs on physical device, connects to local server over Wi-Fi
13. Cloud deploy — two phones on different networks play a match (hosting currently local only)
14. Polish — sprites, sounds, stat tuning

### Polish TODO (before any public release)
- **Restyle the characters to be original.** The current models are fine for a working version, but some designs may still sit close to well-known looks (the pink-haired archer, the orange-bearded giant, the winged blue bats, the tricorn rifleman). Cards are already renamed (Bats, Raiders, Rifleman, Ironclad, Shock, Scamps, Slingers) and the Ironclad is restyled; give the rest their own silhouette and palette too. Models live in `tools/models/generate_models.py`; card art is re-exported from them, so re-run the card-art export afterwards.

## Distributing to testers (Firebase App Distribution)

`tools/distribute.sh ["release notes"]` builds the debug APK (against the Render server) and uploads it with the Firebase CLI; testers in the group get an e-mail / the App Tester app with the install link. One-time setup: `firebase login`, a Firebase project with an Android app `com.strifelands.game`, a tester group (default `testers`), then copy `tools/distribute.config.example` to `tools/distribute.config` (git-ignored) with the app id. The project exists: Firebase project `strifelands-game` (console: https://console.firebase.google.com/project/strifelands-game), group `testers`. New testers: `firebase appdistribution:testers:add <mail> --group-alias testers --project strifelands-game`. `versionCode` comes from `-PversionCode` (the script passes the commit count).

## Deployment (optional, free)

The server is a plain JVM app: the `Dockerfile` builds a fat JAR (`:server:shadowJar`) and runs it; it reads `PORT` (default 8080) and exposes `GET /health`. The previous Fly.io deployment was removed.

- **Server profiles:** `-Pserver=render` (default, `wss://strifelands-dev.onrender.com/ws`), `-Pserver=local` (`ws://localhost:8080/ws`, run `./gradlew :server:run` first), `-Pserver=emulator` (`ws://10.0.2.2:8080/ws`); `-PserverUrl=...` overrides all. Works for `:game:desktop:run` and the Android build. At launch the client pings `GET /health` (`ServerStatus`, `wakeServer`) so a sleeping Render instance (cold start ≈ 1 min) boots while the player is in the menu, and the client keeps polling it (every 2 s while down, 10 s while up) and PLAY / PLAY AGAIN are disabled (greyed out, no tap) until it answers (`ServerStatus.canPlay`, `nextServerStatus`); the menu shows what is happening (contacting / waking up / unavailable). Other targets (emulator `ws://10.0.2.2:8080/ws`, phone `ws://<PC IP>:8080/ws`, allow port 8080 in the Windows firewall).
- **Free hosting without billing risk:** Render's free web service (Docker). Do NOT add a payment method — without one, hitting the free limits suspends the service instead of billing. Free services sleep after ~15 min idle (cold start ≈ 1 min). Setup: Render dashboard → New → Web Service → this repo → Language Docker → Instance type Free → Health Check Path `/health`. Then use `wss://<service>.onrender.com/ws` as `serverUrl`.
- Leftover from an earlier Railway attempt: `railway.json` and `Procfile` (unused).

## Developer Notes

- User has strong Java/Kotlin backend background, limited mobile/game experience
- LibGDX was chosen over Jetpack Compose (Compose has no game loop or sprite batching)
- LibGDX `ShapeRenderer` and `SpriteBatch` cannot be used in the same `begin()`/`end()` block
- Android `minSdk = 26` (Android 8.0), `compileSdk = 35`
- The `copyAndroidNatives` Gradle task unpacks LibGDX `.so` files into `game/android/libs/<abi>/`
