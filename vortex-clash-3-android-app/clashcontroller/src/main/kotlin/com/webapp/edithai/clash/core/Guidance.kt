package com.webapp.edithai.clash.core

/** Where the microphone permission stands, including the "denied for good" case that needs the system settings. */
enum class MicPermission {
    GRANTED, NOT_ASKED, DENIED, DENIED_FOR_GOOD;

    companion object {
        /**
         * Android never says "denied for good" directly: after the player refuses (twice on most phones) the system
         * stops showing the dialog and [showRationale] becomes false although we did ask before.
         */
        fun of(granted: Boolean, askedBefore: Boolean, showRationale: Boolean): MicPermission = when {
            granted -> GRANTED
            !askedBefore -> NOT_ASKED
            showRationale -> DENIED
            else -> DENIED_FOR_GOOD
        }
    }
}

/** What the phone can do right now. Everything the setup guidance needs, as plain values. */
data class SetupInputs(
    val mic: MicPermission,
    val accessibilityOn: Boolean,
    val voiceEngineReady: Boolean,
    val deckSize: Int,
    val calibrated: Boolean,
    val sdk: Int,
)

enum class StepId { MICROPHONE, MICROPHONE_SETTINGS, ACCESSIBILITY, VOICE_PACK, DECK, CALIBRATION, READY }

class SetupStep(val id: StepId, val title: String, val body: String, val action: String?)

/** How much the assistant can do with the phone as it is set up now. */
enum class ControlMode(val label: String) {
    NO_MICROPHONE("Cannot listen"),
    VOICE_ONLY("Voice assistant only"),
    FULL("Voice and taps"),
}

object SetupGuide {
    fun mode(i: SetupInputs): ControlMode = when {
        i.mic != MicPermission.GRANTED -> ControlMode.NO_MICROPHONE
        i.accessibilityOn && i.calibrated -> ControlMode.FULL
        else -> ControlMode.VOICE_ONLY
    }

    /** The single next thing to do. The microphone comes first: without it nothing else matters. */
    fun next(i: SetupInputs): SetupStep = when {
        i.mic == MicPermission.NOT_ASKED || i.mic == MicPermission.DENIED -> SetupStep(
            StepId.MICROPHONE, "Allow the microphone",
            if (i.mic == MicPermission.DENIED) "Without the microphone the assistant cannot hear you. Android will ask again."
            else "The assistant needs the microphone to hear your commands. Android will ask once.",
            "Allow microphone",
        )
        i.mic == MicPermission.DENIED_FOR_GOOD -> SetupStep(
            StepId.MICROPHONE_SETTINGS, "Turn the microphone on in Settings",
            "Android will not ask again. Open the app settings, choose Permissions, then Microphone, then Allow.",
            "Open app settings",
        )
        !i.accessibilityOn -> SetupStep(
            StepId.ACCESSIBILITY, "Optional: allow taps with the accessibility service",
            "Without it the assistant still hears and explains commands, but it cannot tap Clash Royale for you.",
            "Open accessibility settings",
        )
        !i.voiceEngineReady -> SetupStep(
            StepId.VOICE_PACK, "Install the offline voice pack",
            "It works without internet and is more reliable than the phone's own recogniser. One download, about 40 MB.",
            "Go to voice settings",
        )
        i.deckSize != 8 -> SetupStep(
            StepId.DECK, "Save your 8-card deck",
            "Type the eight cards you play. The assistant listens for these names first, which makes it more accurate.",
            "Go to my deck",
        )
        !i.calibrated -> SetupStep(
            StepId.CALIBRATION, "Calibrate once",
            "Start a Training Camp battle, then press the button and drag the markers onto the bridges and cards.",
            "Calibrate",
        )
        else -> SetupStep(StepId.READY, "Ready", "Press the microphone button and say a command.", null)
    }

    /** Honest statements about what does not work with the current setup, shown on the Assistant screen. */
    fun limitations(i: SetupInputs): List<String> = buildList {
        if (i.mic != MicPermission.GRANTED) add("The microphone is not allowed, so nothing can be heard.")
        if (!i.accessibilityOn) add("The accessibility service is off: commands are understood and read back, but nothing is tapped.")
        else if (!i.calibrated) add("Calibration is missing: the assistant does not know where your cards and the arena are.")
        if (i.sdk < 30) add("Android 10 or older cannot read your hand: select cards by slot, for example \"select slot two\".")
    }
}

/** What the accessibility service does and does not do, shown before the player turns it on. */
object Disclosure {
    val accessibility: List<String> = listOf(
        "It only works while Clash Royale is in front. It is limited to that one app.",
        "It performs the taps and swipes you ask for by voice: tapping a card, or dragging it onto the arena.",
        "On Android 11 or newer it takes screenshots of Clash Royale to read your four cards and the elixir bar.",
        "It ignores every other app, never reads text, messages or notifications, and sends nothing over the internet.",
        "It cannot see inside the game: it knows nothing about towers or troops. A \"tower\" in a command is only a place on the screen.",
        "Clash Royale's rules may forbid automation. Use a secondary account.",
    )
}
