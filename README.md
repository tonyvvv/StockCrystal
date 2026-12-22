# StockCrystal

A search-based analysis engine for Minecraft Crystal PvP. It takes a snapshot of a 1v1 fight, generates
plausible actions, searches replies to a bounded depth, and returns raw analysis as JSON: ranked candidate
actions, scores, principal variations, search statistics and uncertainty signals.

It does **not** label moves ("brilliant", "blunder"), render anything, or play back replays. Those belong in
layers built on top of this output.

It also does not contain or claim "every crystal move". It searches a capped set of candidate actions under
an approximate model of the game. See [docs/MECHANICS.md](docs/MECHANICS.md) for exactly what is modeled
and how roughly. Nothing here has been validated against a live Minecraft server or against strong players.

## Build and run

Requires Java 17+. Dependencies: Gson (runtime), JUnit 4 (tests).

    ./gradlew test                  # Windows: gradlew.bat test
    ./gradlew installDist
    build/install/StockCrystal/bin/StockCrystal scenarios/open_duel.json

    build/install/StockCrystal/bin/StockCrystal validate my-recording.json

The first form analyses a position. The second compares the simulator with a recorded fight
([docs/RECORDING.md](docs/RECORDING.md)) and lists where predicted damage, totem pops and pearl flight
times differ from what the game did.

The CLI reads a request from a file (or stdin) and prints the result. Exit code 2 means the request was
rejected; the output is then `{"error": {"code", "path", "message"}}`.

Without network access, point the build at a folder containing `gson-2.10.jar`, `junit-4.13.2.jar` and
`hamcrest-core-1.3.jar`: `gradle --offline -PofflineLibs=<dir> test`.

From Java:

    String resultJson = Engine.analyze(requestJson, () -> cancelled.get());

`Engine` is stateless and thread-safe. The second argument is polled during search; return `true` to cancel.

## In game

`mod/` is a client-side Fabric mod for Minecraft 26.1.2 with the engine inside. It runs on the fight recordings
that the [Crystal Analysis](../CrystalAnalysis) mod saves in `.minecraft/crystalanalysis/`. Build it with JDK 25:

    gradlew.bat -p mod build

Put `mod/build/libs/stockcrystal-0.2.0.jar` in your `mods` folder together with Fabric API for 26.1.2 (Fabric
Loader 0.20.1 or newer) and the Crystal Analysis jar, which records the fights.

These commands run the engine on a saved recording in the background and print a short summary in chat. The
full JSON result is saved next to the recording.

| Command | What it does |
|---------|--------------|
| `/stockcrystal validate [file]` | Compares the engine with your most recently saved recording, or the named file in the `crystalanalysis` folder, like `StockCrystal validate`. Counts each explosion once per player (reached or not) and lists how many differ in damage or totem pops, and how many pearl flight times differ. Report: `recording-...-validation.json` |
| `/stockcrystal analyze <tick> [file]` | The engine's three best moves for you at that tick of the recording, with scores in rough health points. Full result, with lines and uncertainty: `recording-...-tick<N>.json` |

They only read recordings, never the live game. One request runs at a time, and an analysis takes up to about
5 seconds (the default search limits). Ticks count from 1 when a recording starts; there are no frames while
nobody is in range or a player is dead.

## Layout

| Package        | Role |
|----------------|------|
| `cpvp.state`   | State model: `GameState`, `PlayerState`, `World` (immutable block grid), pending effects |
| `cpvp.action`  | `Action` interface and the Crystal PvP action records |
| `cpvp.core`    | `GameMode`: the seam between a mode (generation, simulation, evaluation) and everything else |
| `cpvp.crystal` | The Crystal PvP mode: `Rules`, `Weights`, generator, simulator, evaluator, damage maths |
| `cpvp.search`  | Mode-independent iterative-deepening minimax with limits and cancellation |
| `cpvp.pattern` | Action-pattern detectors over event sequences (never used for scoring) |
| `cpvp.api`     | Versioned JSON API: validation in, results out |
| `cpvp.validate`| Checks the simulator against recordings of real fights |
| `cpvp.cli`     | Command-line wrapper |

`scenarios/` holds representative positions; each one is also run by the test suite.

## Extending

- **New mechanic in Crystal PvP:** add an `Action` record, generate it in `CrystalGenerator`, apply it in
  `CrystalSimulator`, and add a test. New state goes in `PlayerState`/`GameState` and `SnapshotParser`.
- **New game mode:** implement `GameMode` and select it in `SnapshotParser` by its `mode` id. `Search` and
  `Engine` need no changes (the test suite runs the search on a toy game to keep it that way). The snapshot
  schema currently carries Crystal PvP inventory fields; a mode with different items needs schema additions.
- **New pattern:** implement `PatternDetector` and return it from the mode's `patterns()`.
- **ReplayMod adapter:** produce API v1 requests (see [docs/API.md](docs/API.md)): one snapshot per analysed
  tick, plus recent `events` for pattern detection. Leave out what the replay cannot see; the engine fills
  in documented assumptions and lists them in the result.
