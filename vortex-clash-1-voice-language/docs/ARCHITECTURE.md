# Architecture — Part 1: Voice and Language

Part 1 is the base layer. It has no Android and no game code; it turns **text from a speech recogniser** into **structured commands**, and it can run the recogniser itself on a PC.

## Data flow

```mermaid
flowchart TD
    subgraph listening["Listening (voice/)"]
        MIC["Microphones<br/>16 kHz, 16-bit, mono"] --> ENG["VoskDesktopEngine"]
        GR["VoiceGrammar<br/>deck cards + command words"] --> ENG
        ENG --> JL["JsonLite<br/>reads Vosk JSON"]
    end
    JL -->|"partial / final text"| ASM["StreamAssembler"]
    subgraph understanding["Understanding (core/)"]
        ASM --> TOK["Text.tokenize"]
        TOK --> VC["VoiceCorrector"]
        VC --> MP{"MetaParser"}
        MP -->|"assistant command"| MC["MetaCommand"]
        MP -->|"game sentence"| CP["CommandParser"]
        CP --> CM["CardMatcher + CardDictionary"]
        CP --> TG["TargetVocab / TowerIntents"]
        CM --> ITEMS["PlayItem · OrphanTarget · ControlItem"]
        TG --> ITEMS
    end
    ITEMS --> NEXT["Part 2 (Brain) and Part 3 (Assistant)"]
    MC --> NEXT
```

## Design decisions

**The deck is the strongest hint.** With only eight candidate cards, a loose match is still reliable; against the whole catalog it would not be. `CardMatcher` therefore matches loosely inside the deck and strictly outside it.

**Recognising a card never plays it.** `CardDictionary` only answers "which card did the player mean, and how sure are we?". Selecting and playing are decided later (Parts 2 and 3), where elixir, the hand and the player's confirmation are known.

**A loose match must not swallow a place word.** A fuzzy card match may not use up a word like "right" or "bridge", otherwise "mega right bridge" would lose its place. The matcher keeps a set of reserved words; there is a regression test for this.

**Honest tower handling.** Clash Royale cannot select a tower and no app can order troops to target one. `TowerIntent` records which tower was *meant* and converts it into a place to put a card.

**Smart listening.** The recogniser is given the words the player is likely to say (`VoiceGrammar`), not the whole language. If the model does not know one of the deck's card words, a few real dictionary words that sound like it are added, and `VoiceCorrector` maps them back.

**Everything except `voice/` is plain Kotlin.** No Android, no Swing, no file system beyond the voice-model installer, so the whole understanding chain is unit-tested on the JVM.

## Package map

| Package | Contents |
|---|---|
| `core` | Language and card logic, the voice-model installer, diagnostics, `SentenceExplainer` |
| `voice` | Microphone and Vosk for the JVM (used by the demo and by Part 2) |
| `demo` | The command-line demo |
