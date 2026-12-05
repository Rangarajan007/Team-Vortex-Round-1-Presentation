# vendor/

Read-only copies of the parts of the project that this repository builds on. They are here so this repository **builds and passes its tests on its own**, with no submodules and nothing else to clone.

| Folder | Owned by | What it is |
|---|---|---|
| `voice-language/` | ``vortex-clash-1-voice-language` (Part 1)` | Card dictionary, word repair, command grammar, assistant commands, and the Vosk microphone code (`core/`, `voice/`). The `demo/` command-line tool is not copied. |

**Do not edit these files.** A fix belongs in the repository that owns the code. Then bring it in:

```bash
python tools/sync_vendor.py voice-language ../vortex-clash-1-voice-language
```

Add `--check` to only report whether the copy is up to date (exit code 1 if it is not).

Gradle adds these folders as extra source folders (see `build.gradle.kts`), so the vendored code is compiled together with this repository's own code.
