# Testing — Part 2 of 3

**104 automated tests**, plain JUnit 4, run with `./gradlew test`. No test needs a phone, an emulator, a microphone, a voice model or a network. They also run on every push in GitHub Actions (workflow: CI).

## How the code is made testable

- **Decisions are separated from devices.** Everything that decides something (what a sentence means, whether a card is affordable, whether to ask "did you mean...?") is plain Kotlin behind small interfaces. The things that need hardware (clock, finger, microphone, screen) are interfaces, and the tests plug in fakes: `FakeClock`, `RecordingActuator`, `RecordingHud`, a pretend adb, synthetic screenshots.
- **Time is injected.** Waiting for elixir, duplicate windows, prompt time-outs and streaming delays are tested by moving a fake clock, so the tests are fast and never flaky.
- **Every reported bug becomes a test.** Each time a real problem was found (for example "mega right bridge" losing its place word, or a loose card match swallowing "right"), a regression test was added next to the fix.

## Inventory

| Test file | Tests | What it checks |
|---|---:|---|
| `com/webapp/edithai/clash/BrainTest.kt` | 21 | The Brain: the brief's scenario, acting on partial results, waiting for elixir, refusing when the wait is too long, chains in order, cards not in hand, never guessing when the hand is unreadable. |
| `com/webapp/edithai/clash/GeometryElixirTest.kt` | 10 | Tile grid from two markers, spells vs troops sides, clamping to the screen; elixir dead-reckoning, drift correction, double elixir learned from the bar. |
| `com/webapp/edithai/clash/GrammarBrainTest.kt` | 2 | A sound-alike stand-in still plays the right card through the Brain. |
| `com/webapp/edithai/clash/MetaAndTowerBrainTest.kt` | 2 | Every example on the screen is understood by the Brain; tower intents become screen positions. |
| `com/webapp/edithai/clash/PerformanceBudgetTest.kt` | 2 | Latency guard: a spoken command reaches the finger, and a 1080 x 2400 screenshot is read, well inside a loose budget. |
| `com/webapp/edithai/clash/PipelineTest.kt` | 7 | End to end on synthetic screenshots: learn the hand by voice then play by voice; menu and black screens; a different screenshot size asks for recalibration; no enrolment by elimination. |
| `com/webapp/edithai/clash/VisionTest.kt` | 15 | Reading the elixir bar and the hand: accuracy, false bars rejected, enrolled cards recognised in any order, dimmed and washed-out cards. |
| `com/webapp/edithai/clash/VoiceCorrectorBrainTest.kt` | 5 | Mishearings are repaired before the Brain acts ("a lot two" plays slot two), including streaming partials and your own fixes. |
| `com/webapp/edithai/clash/VoiceUpgradeBrainTest.kt` | 20 | Attack and defend geometry, a lone card name, usual lane, locations arriving a moment later, waiting modes. |
| `com/webapp/edithai/clash/desktop/DesktopUnitTest.kt` | 14 | adb output parsing, connect answers, PNG check, the exact input commands, missing adb handled; BlueStacks discovery, ports from its config; settings round trip. |
| `com/webapp/edithai/clash/desktop/FakeAdbEndToEndTest.kt` | 6 | The whole voice-to-tap path against a pretend adb: learn then play, tap-then-tap, fallback shell, a failing screenshot in plain words, refusing to start until set up. |

## What is not covered, and why

- The Swing window and the real BlueStacks / adb are hardware. What is tested is everything around them: adb output parsing, BlueStacks discovery, the exact commands, and the whole voice-to-tap path against a pretend adb.

Parts 1 and 2 (and this repository's `vendor/` copies of them) are tested in their own repositories: Part 1 has 126 tests, Part 2 has 104, Part 3 has 80 (310 in total).
