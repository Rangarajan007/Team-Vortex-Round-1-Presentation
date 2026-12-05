# Accessibility — Part 2 of 3

Voice is the input, which is the accessibility feature of the whole project: Clash Royale needs fast, precise taps, and this part lets the player skip the parts that need looking and counting. Part 3 carries the screens and their accessibility details.

## What this part contributes

| Feature | Where |
|---|---|
| **The player does not have to count elixir or name a slot.** The Brain reads the elixir bar and the four cards from the screen and **waits until the card is affordable**, so *"hog rider left bridge"* is enough. | `core/Brain.kt`, `vision/` |
| **Placing by words, not by pixels.** "Left bridge", "enemy tower", "behind the king tower" become exact screen positions after one-time calibration. | `core/Geometry.kt` |
| **Never guesses.** If the hand cannot be read the Brain says so; a card that is not in the hand is rejected; a wait for elixir that would be too long is refused. A voice user who cannot see a mistake coming is told, not surprised. | `core/Brain.kt` (tested) |
| **Plain-words problems on the PC edition.** A failing screenshot, a missing adb or a missing voice model is reported in plain language, and **Doctor.bat** lists what the app can see. | `desktop/`, `launcher/Doctor.bat` |

## Not done, honestly

The Swing window of the PC edition has not been tested with a screen reader, and its calibration needs a mouse.
