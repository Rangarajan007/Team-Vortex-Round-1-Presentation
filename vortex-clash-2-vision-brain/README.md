# Clash Voice · Part 2 — Vision and Brain (plus the PC edition)

> **Team Vortex** · Hack2skill *Clash of Commits* · Problem: a **Voice-to-Action controller for Clash Royale**

Part 1 works out *what you said*. This part decides *what to do about it*: which of your four cards that is, whether you can afford it yet, where on the screen the place you named actually is, and how to tap it. It also reads the game screen, so it knows your hand and your elixir without any access to the game's internals.

It ships with a complete **Windows edition** that plays Clash Royale inside the BlueStacks emulator over `adb`, so the whole chain *voice, understanding, screen, tap* can be run from a PC.

| | |
|---|---|
| Screen reading | Colour-based elixir bar reading and template-based hand recognition, from ordinary screenshots |
| Decisions | The **Brain**: card selection, elixir gating, geometry, command queueing |
| PC edition | Swing window + `adb` to BlueStacks, Vosk on the PC microphone |
| Language | Kotlin on the JVM (JDK 17 or newer) |
| Tests | **104** JUnit tests (the language layer's own tests live in Part 1) |
| Needs | Part 1, as a read-only copy in `vendor/voice-language` |

## Try it

You need JDK 17 or newer. On Windows use `gradlew.bat` instead of `./gradlew`.

```bash
./gradlew test        # all tests, no phone, no emulator, no microphone needed
./gradlew run         # the PC edition window (needs BlueStacks to do anything useful)
./gradlew distZip     # build/distributions/clash-voice-desktop.zip: unpack and double-click "Clash Voice Desktop.bat"
```

The best way to see the Brain work **without** a game is the end-to-end tests. `PipelineTest` and `FakeAdbEndToEndTest` take a synthetic screenshot and a spoken sentence and follow them all the way to the exact finger path the Brain would send: *learn the hand by voice, then play by voice*.

To use the PC edition for real: switch on **Android Debug Bridge** in BlueStacks (Settings, Advanced), start the app, press **Find BlueStacks**, save your deck, download the voice model, calibrate once on the BlueStacks screen, then press Start. If something fails, run **Doctor.bat**: it prints what the app can see (Java, adb, BlueStacks, microphones, voice model).

## How it fits together

```mermaid
flowchart LR
    MIC["PC microphone"] --> V["Vosk (offline)<br/>from Part 1"]
    V --> L["Part 1<br/>language layer"] --> B["Brain"]
    SHOT["BlueStacks screenshot<br/>(adb)"] --> FP["FrameProcessor"]
    FP --> HR["HandReader<br/>which 4 cards?"]
    FP --> ER["ElixirReader<br/>how much elixir?"]
    HR --> B
    ER --> B
    B --> G["Geometry<br/>place name to pixel"]
    G --> TAP["adb input swipe / tap"]
```

More detail is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## What is in this repository

| Path | What it does |
|---|---|
| `core/Brain.kt` | Takes parsed commands and the latest screen reading and decides what to do: pick the card in your hand, wait for elixir (or refuse if the wait is too long), place it, run a chain of cards in order. It acts on streaming partial results, before the speaker has finished. |
| `core/Geometry.kt` | Where things are on **this** screen. One-time calibration (two bridge markers, four card markers, two elixir markers) fixes an 18 x 32 tile arena grid; "left bridge" or "enemy tower" become pixels, clamped to the screen. |
| `core/Elixir.kt` | A live elixir estimate. It counts up between frames (1 per 2.8 s, doubled and tripled in the bonus phases), subtracts every card it plays, and corrects itself whenever the bar is read. |
| `core/Hand.kt` | `VisionReading` (what the screen reader saw in one frame) and `HandTracker` (which card is in which of the four slots; screen reads win, and after a card is played the slot is predicted to hold the "next" preview card so back-to-back commands still work). |
| `vision/ElixirReader.kt` | Reads the elixir bar from colour (bright pink filled, dark purple empty), tolerant of a few pixels of marker error. |
| `vision/HandReader.kt` | Recognises your cards **without shipping any game art**: your deck is enrolled from your own screen ("learn hand"), and each slot is compared against those eight cards only. |
| `vision/FrameProcessor.kt`, `vision/Pixels.kt` | One screenshot in, one reading out; the read-only pixel view that tests and the phone share. |
| `desktop/` | The Windows edition: `Adb.kt` (talking to adb), `BlueStacks.kt` (finding adb and the emulator's port), `MainWindow.kt` and `CalibrationDialog.kt` (Swing), `DesktopRuntime.kt` (wires voice, screen and taps), `DesktopSettings.kt`, `Frames.kt`. |
| `launcher/` | `Clash Voice Desktop.bat` (double-click, no console window) and `Doctor.bat`. |
| `vendor/voice-language/` | Read-only copy of Part 1. See [vendor/README.md](vendor/README.md). |

## Tests

**104 tests**, run with `./gradlew test`.

| Area | What is checked |
|---|---|
| Brain | the brief's own scenario; acting on partial results; a bare direction waits for the rest of the phrase; waiting for elixir then firing; refusing when the wait is too long; chains run in order as elixir allows; cards not in the hand are rejected; **it never guesses when the hand cannot be read** |
| Geometry and elixir | tile grid from two bridge markers; spells default to the enemy side, troops stay on your half; points are clamped into the screen; dead-reckoning, drift correction, double-elixir detection from the bar's slope |
| Vision | elixir read within a few hundredths of an elixir; a dark blue card tray is not an elixir bar; recognising enrolled cards in any order, even dimmed or washed out |
| End to end | learn the hand by voice then play by voice from a synthetic screenshot; a menu screen is not a battle; a black screenshot is reported, not treated as "no bar"; a screenshot of another size asks for recalibration; the hand is never enrolled by elimination |
| Language through the Brain | mishearings repaired before they reach the Brain ("a lot two" plays slot two); sound-alike stand-ins still play the right card; tower intents become screen positions; attack and defend geometry |
| PC edition | adb output parsing; finding BlueStacks and its port; the exact `input swipe` / `input tap` lines; a pretend adb for the full voice-to-tap path, a failing screenshot, a broken long-lived shell |

## Privacy and security

- Screenshots are read in memory and are not saved by this code. Only your settings (deck, calibration, the small card templates) are stored, in one file in your user folder (`~/.clash-voice/settings.properties`). Nothing is uploaded.
- The only network use is the optional voice-model download, over HTTPS.
- The PC edition talks to `adb` on your own machine only.
- No game memory, packets or hidden APIs are used: everything comes from the picture on the screen and the taps that go back.

## Accessibility

Reading the hand and the elixir from the screen means the player never has to say a card's slot or check the elixir bar: "fireball right bridge" is enough, and the Brain waits until the card is affordable. This is what makes a voice-only way of playing practical.

## Limits, honestly

- The PC edition is **not yet verified against a real BlueStacks, microphone or Vosk model** (update this line once you have). What is tested: adb output parsing, port discovery, the full voice-to-tap path against a pretend adb, and the screen reading on synthetic screenshots.
- It is slower than the phone app: every screenshot and tap goes through adb.
- The game must be in portrait.
- Clash Royale is a trademark of Supercell, and Supercell's terms restrict automation and third-party tools. **Use a secondary account.**

## Documents

| For | Read |
|---|---|
| Tests: what, how, and what is not covered | [docs/TESTING.md](docs/TESTING.md) |
| Security and privacy: data, permissions, downloads, dependencies | [SECURITY.md](SECURITY.md) |
| Speed: measured numbers and design | [docs/EFFICIENCY.md](docs/EFFICIENCY.md) |
| Accessibility: features, contrast, gaps | [docs/ACCESSIBILITY.md](docs/ACCESSIBILITY.md) |
| How the problem is met across the three repositories | [docs/PROBLEM_ALIGNMENT.md](docs/PROBLEM_ALIGNMENT.md) |
| How it is built | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |

## The three parts

This project is one app split into three repositories, one per team member. Each repository builds and passes its own tests **on its own**. Where one part needs another, it carries a read-only copy of it under `vendor/` (Parts 2 and 3 have a `vendor/README.md` that explains how and how to refresh it).

| Part | Repository | Owns | Needs |
|---|---|---|---|
| 1 | `vortex-clash-1-voice-language` | Vosk speech, word repair, card dictionary, command grammar, assistant commands | nothing |
| 2 | `vortex-clash-2-vision-brain` | Screen reading, elixir, geometry, the Brain that decides what to tap, the Windows/BlueStacks edition | Part 1 |
| 3 | `vortex-clash-3-android-app` | The assistant (questions and confirmations), the Android app, accessibility service, Compose screens | Parts 1 and 2 |

```mermaid
flowchart LR
    P1["Part 1<br/>Voice and language"] --> P2["Part 2<br/>Vision and brain"] --> P3["Part 3<br/>Android app"]
    P1 -.-> P3
```


## Team and licence

Built by **Team Vortex** for *Clash of Commits* (Hack2skill). This repository is Part 2 of 3. Licensed under the MIT licence (see `LICENSE`).
