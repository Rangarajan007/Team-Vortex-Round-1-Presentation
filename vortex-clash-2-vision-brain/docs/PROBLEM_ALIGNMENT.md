# Problem alignment — Part 2 of 3

**Problem:** a *Voice-to-Action controller for Clash Royale* (Hack2skill, *Clash of Commits*): the player speaks, and the game acts. This is our reading of it as a chain of eight needs, and where each is met across the three repositories. Rows marked "here" are in this repository.

| Need | How it is met | Part | Where | Tests |
|---|---|---|---|---|
| 1. Hear what the player says, hands-free | Offline speech recognition with Vosk on the phone and the PC; a word list tuned to the deck ("smart listening") | Part 1 | `voice/Voice.kt`, `core/VoiceGrammar.kt`; `service/SpeechEngines.kt` (Android) | GrammarTest, VoiceTest |
| 2. Turn speech into intent | Repair mishearings, match card names to the deck, parse cards, places, chains, towers and assistant commands | Part 1 | `core/VoiceCorrector.kt`, `CardMatcher.kt`, `CardDictionary.kt`, `Commands.kt`, `Targets.kt` | ParserTest, CardDictionaryTest, VoiceCorrectorTest, MetaAndTowerTest |
| 3. Know the game state | Read the four cards and the elixir bar from a screenshot; no game internals | **Part 2 (here)** | `vision/HandReader.kt`, `vision/ElixirReader.kt`, `core/Elixir.kt` | VisionTest, GeometryElixirTest, PipelineTest |
| 4. Turn intent into an action | Pick the card in the hand, wait until it is affordable, convert "left bridge" into a screen position, send the drag or the tap | **Part 2 (here)** | `core/Brain.kt`, `core/Geometry.kt` | BrainTest, VoiceUpgradeBrainTest, PipelineTest |
| 5. Act on the real game | Android: accessibility gestures and screenshots. PC: BlueStacks over adb | **Part 2 and 3 (here)** | `service/ClashAccessibilityService.kt` (phone), `desktop/Adb.kt` (PC) | FakeAdbEndToEndTest (PC, pretend adb); the phone service is type-checked only |
| 6. Talk back and stay safe | Confirm when unsure ("Did you mean Fireball?"), ignore duplicates, explain failures, say what cannot be done | Part 3 | `core/Assistant.kt`, `core/Guidance.kt`, `service/Speaker.kt` | AssistantTest, GuidanceTest |
| 7. Be usable by a real person | Setup checklist, calibration, Compose screens, accessibility labels | Part 3 | `ui/`, `core/Guidance.kt` | GuidanceTest (logic); screens are type-checked only |
| 8. Respect the game and the user | Offline audio, narrow accessibility scope, honest disclosure, no game memory or network access, secondary-account warning | **Part 1, 2 and 3 (here)** | See `SECURITY.md` in each repository | GuidanceTest.theDisclosureIsHonestAboutTheLimits, installer and zip tests |

## The end-to-end story in one line

*"fireball right bridge"* → Vosk hears it (offline) → the language layer repairs and understands it (Part 1) → the Brain finds Fireball in your hand, waits until you have 4 elixir, turns "right bridge" into a pixel position (Part 2) → a drag is sent to the phone or to BlueStacks (Parts 2 and 3) → the assistant confirms or explains (Part 3).

## What was added beyond the minimum

- It asks before it acts when unsure, and never plays a card it is not confident about.
- It works without direct control (a voice assistant that explains, when the accessibility service is off).
- Towers: the game has no way to select a tower, so the app says so and places the card near the tower instead of pretending.
- A PC edition that plays inside BlueStacks.
- Three independently buildable repositories, each with its own tests and CI.

## Honest status

Everything that *decides* something is unit-tested (310 tests across the three repositories). Hardware-facing code (microphone, accessibility service, screenshots, adb to a real BlueStacks) is written and type-checked but has **not yet been verified on real devices**; update this section after your own tests.
