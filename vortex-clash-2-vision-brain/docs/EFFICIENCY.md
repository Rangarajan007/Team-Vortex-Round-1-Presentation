# Efficiency — Part 2 of 3

Numbers below were **measured**, not estimated: JDK 21 on a 2-vCPU Linux container, JIT warmed up first, means over thousands of calls. A phone is slower than that, so read them as "the cost is tiny compared with the time between two screenshots or two spoken sentences", not as phone timings.

| What | Mean | 95th percentile |
|---|---:|---:|
| A spoken command through the Brain to a finger path (`Brain.onTranscript`, elixir and hand checks included) | 0.08 ms | 0.10 ms |
| Read the hand and the elixir from one **1080 x 2400** screenshot (`FrameProcessor.process`) | 0.44 ms | 0.66 ms |
| Run all 104 unit tests (including the end-to-end ones) | about 3 s in total | |

On a synthetic screenshot the reader returned the right four cards and 5.96 elixir for a bar drawn at 60 percent of 10, i.e. within 0.04.

`PerformanceBudgetTest` asserts on every CI run that a command stays under 5 ms and a full screenshot read under 100 ms, and that the test really tapped and really read the right hand, so the timing cannot pass by measuring nothing.

## Why it is cheap (design)

- **The reader looks only where the calibration says.** The elixir bar is sampled along the bar line (40 samples, a few pixels either side), and each hand slot is compared with at most the 8 cards of your own deck. It never scans the whole picture, which is why a 2.6-megapixel frame costs under a millisecond.
- **No game art is shipped.** Cards are recognised from templates the player enrols from their own screen, so there is no image database to load or search.
- **Elixir is estimated between reads.** The model counts up on its own and is corrected when the bar is read, so the screen does not have to be read on every command.
- **The cost on the PC is the transport, not the thinking.** Every screenshot and tap goes through `adb`, which is why the PC edition is slower than the phone app; the code that decides is a fraction of a millisecond.

## Not measured

adb screenshot latency on a real BlueStacks, Vosk's CPU use on the PC, and memory beyond the JVM heap (about 14 MB in use after the whole benchmark).
