# Architecture — Part 2: Vision and Brain

Part 2 is the middle layer. It takes **commands** from Part 1 and **screenshots** from the game, and produces **finger paths**. It does not know whether the screenshots come from a phone or from BlueStacks, which is why the same code serves the Android app (Part 3) and the Windows edition in this repository.

## Data flow

```mermaid
flowchart TD
    subgraph input["Inputs"]
        SAY["Spoken sentence<br/>(Part 1)"]
        SHOT["Screenshot"]
    end
    SHOT --> FP["FrameProcessor"]
    FP --> HR["HandReader<br/>templates of YOUR deck"]
    FP --> ER["ElixirReader<br/>bar colours"]
    HR -->|"4 slots"| HAND["HandTracker"]
    ER -->|"bar fill"| ELX["ElixirModel<br/>dead-reckoning + correction"]
    SAY --> BR["Brain"]
    HAND --> BR
    ELX --> BR
    BR -->|"which slot, when"| GEO["ScreenLayout / ArenaGeometry<br/>tile to pixel"]
    GEO --> ACT["Actuator<br/>(interface)"]
    ACT --> A1["Windows edition:<br/>adb input swipe / tap"]
    ACT --> A2["Android app (Part 3):<br/>accessibility gesture"]
```

## Design decisions

**The Brain talks to interfaces, not to devices.** Time comes from a `Clock`, taps go to an `Actuator`, messages to a `Hud`. The tests plug in a fake clock and a recording actuator, so a whole conversation with the Brain, including waiting for elixir, runs in milliseconds with no hardware. The Windows edition and the Android app are just two more actuators.

**No game art, no game internals.** The hand is recognised against templates the player enrols from their own screen ("learn hand"), and each slot is compared against at most eight cards. The elixir bar is read from colour. Nothing reads the game's memory or network traffic.

**Never guess.** If the hand cannot be read, the Brain says so instead of playing a card. If a card is not in the hand it is rejected. If the wait for elixir would be too long it refuses. The tests pin each of these.

**Elixir is estimated, then corrected.** The screen is only read now and then, so the model counts up between readings, subtracts each card it plays at once, and is pulled back to the truth whenever the bar is read. It also learns double and triple elixir from the bar's slope.

**One-time calibration.** The arena is an 18 x 32 tile grid. Two bridge markers, four card markers and two elixir-bar markers (placed by the player once) give the tile size and the screen position of any tile, on any resolution.

**Streaming.** The Brain can act on a partial recognition result before the speaker has finished, but only when the command is already complete and stable (this logic is in Part 1's `StreamAssembler`).

## Package map

| Package | Contents |
|---|---|
| `core` | `Brain`, `Geometry`, `Elixir`, `Hand` |
| `vision` | `FrameProcessor`, `HandReader`, `ElixirReader`, `Pixels` |
| `desktop` | Swing window, adb, BlueStacks discovery, settings |
| `vendor/voice-language` | Part 1, read-only |
