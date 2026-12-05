# Security policy and privacy notes — Part 2 of 3

## Reporting a problem

Please use GitHub's **Report a vulnerability** (Security tab, private advisory) rather than a public issue, and include the version or commit and how to reproduce it. This is a hackathon project maintained on a best-effort basis.

## What this part does with your data

- **Audio** is processed on the PC by Vosk and never sent anywhere.
- **Screenshots** come from BlueStacks over `adb` into memory and are read there. This code does not write them to disk and does not upload them.
- **Settings** (your deck, calibration, the small card templates) are stored in one file in your user folder, `~/.clash-voice/settings.properties`. It contains no passwords, tokens or personal data.
- **Network use:** only the optional voice-model download (HTTPS, with the same checks as Part 1: staging folder, model check, path-escape refusal). `adb` talks to the emulator on your own machine.

## Commands sent to the emulator cannot be injected by speech

The only things sent to the shell are `input tap` and `input swipe` lines, **built from numbers** (`InputCommands` converts coordinates with `toInt()` and takes the swipe time and gap as numbers). The words you say never become part of a shell command. The exact command lines are asserted in `DesktopUnitTest.buildsTheExactInputCommands`.

## Other notes

- The `adb` program that is run is the one you configured, the one BlueStacks ships, or `adb` on the PATH, in that order; a missing program is reported, not guessed (tested).
- It never reads game memory, packets or any hidden API.

## Dependencies

All versions are pinned in the Gradle files. `.github/dependabot.yml` asks GitHub to open an update pull request weekly for Gradle dependencies and for the GitHub Actions used by the workflow.

| Dependency | Version | Used for |
|---|---|---|
| Vosk (`com.alphacephei:vosk`) | 0.3.45 | offline speech recognition (through the vendored Part 1 `voice` package) |
| JNA (`net.java.dev.jna:jna`) | 5.13.0 | native library loading for Vosk |
| JUnit | 4.13.2 | tests only |

## Vendored code

`vendor/` holds read-only copies of the other parts (see [vendor/README.md](vendor/README.md)). They are produced by `tools/sync_vendor.py`, which copies from a local checkout of the owning repository and has a `--check` mode that reports any difference, so a hand-edited or stale copy can be found.

## Secrets

None. The repository contains no API keys, tokens, passwords or account details. The code needs no account of any kind. `local.properties` and build output are in `.gitignore`.

## Known limitations

- Clash Royale is a trademark of Supercell, whose terms restrict automation and third-party tools. This code only acts on commands you speak, but use it on a **secondary account**; the risk is yours.
- The software is provided as is, without warranty (see `LICENSE`).
- It has not had an independent security review.
