package com.webapp.edithai.clash.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.webapp.edithai.clash.core.AssistantState
import com.webapp.edithai.clash.core.CardStatus
import com.webapp.edithai.clash.core.CommandGuide
import com.webapp.edithai.clash.core.ControlMode
import com.webapp.edithai.clash.core.ListeningState
import com.webapp.edithai.clash.core.MessageKind
import com.webapp.edithai.clash.core.Phase
import com.webapp.edithai.clash.core.SetupGuide
import com.webapp.edithai.clash.core.StepId
import com.webapp.edithai.clash.service.ClashRuntime

/** Everything a screen can ask the Activity to do (open settings, ask for a permission, start the microphone). */
internal class Actions(
    val toggleMic: () -> Unit,
    val askMic: () -> Unit,
    val openAppSettings: () -> Unit,
    val openAccessibility: () -> Unit,
    val openClash: () -> Unit,
    val calibrate: () -> Unit,
    val pickPackZip: () -> Unit,
    val goToSetup: () -> Unit,
)

/** Runs the button for a setup step. */
internal fun Actions.perform(step: StepId) = when (step) {
    StepId.MICROPHONE -> askMic()
    StepId.MICROPHONE_SETTINGS -> openAppSettings()
    StepId.ACCESSIBILITY -> openAccessibility()
    StepId.VOICE_PACK, StepId.DECK -> goToSetup()
    StepId.CALIBRATION -> calibrate()
    StepId.READY -> Unit
}

/** The main screen: the big microphone, what was heard, what it was understood as, and what happened. */
@Composable
internal fun AssistantScreen(vm: ClashViewModel, actions: Actions) {
    val a by vm.assistant.collectAsStateWithLifecycle()
    val d by vm.device.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    var showAllHistory by rememberSaveable { mutableStateOf(false) }
    var commandsOpen by rememberSaveable { mutableStateOf(false) }
    // "Show available commands" (spoken) opens the list
    LaunchedEffect(a.commandsRequested) { if (a.commandsRequested > 0) commandsOpen = true }

    val mode = SetupGuide.mode(d.setup)
    val step = SetupGuide.next(d.setup)

    Column(Modifier.verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 20.dp)) {
        Header(mode)
        Gap(8)
        MicControl(a, actions.toggleMic)
        Gap(14)
        StatusMessage(a)
        a.prompt?.let { Gap(12); PromptCard(it.title, it.options, it.yesNo) }
        Gap(12)
        HeardCard(a)
        Gap(12)
        ControlRow(a, commandsOpen) { commandsOpen = !commandsOpen }
        Gap(12)
        RecognitionCards(a)
        if (step.id != StepId.READY) { Gap(12); NextStep(step.title, step.body, step.action) { actions.perform(step.id) } }
        Gap(12)
        HistoryCard(a, showAllHistory) { showAllHistory = !showAllHistory }
        Gap(12)
        CommandsCard(commandsOpen) { commandsOpen = !commandsOpen }
        Gap(12)
        LimitsCard(SetupGuide.limitations(d.setup))
        Gap(24)
    }
}

@Composable
private fun Header(mode: ControlMode) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("CLASH ROYALE", color = Glass.Soft, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Text("Voice assistant", color = Glass.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        val c = when (mode) { ControlMode.FULL -> Glass.Ok; ControlMode.VOICE_ONLY -> Glass.Warn; ControlMode.NO_MICROPHONE -> Glass.Bad }
        Pill(mode.label, c)
    }
}

/** The large microphone button. Its colour is the phase: violet listening, amber working, green done, red problem, grey off. */
@Composable
private fun MicControl(a: AssistantState, onClick: () -> Unit) {
    val on = a.listening != ListeningState.OFF
    val c = if (a.listening == ListeningState.PAUSED) Glass.Warn else Glass.of(a.phase, on)
    val label = when {
        !on -> "Tap to start listening"
        a.listening == ListeningState.PAUSED -> "Paused. Say \"resume controller\""
        a.phase == Phase.PROCESSING -> "Working..."
        a.phase == Phase.SUCCESS -> "Done"
        a.phase == Phase.ERROR -> "Something went wrong"
        else -> "Listening"
    }
    val description = if (on) "Microphone is on. Tap to stop listening." else "Microphone is off. Tap to start listening."
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(210.dp).clip(CircleShape).background(Brush.radialGradient(listOf(c.copy(alpha = 0.34f), Color.Transparent))),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(150.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(c, c.copy(alpha = 0.55f))))
                    .border(2.dp, Color(0x66FFFFFF), CircleShape)
                    .semantics { contentDescription = description }
                    .clickable(role = Role.Button, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) { MicIcon(Color.White, Modifier.size(64.dp)) }
        }
        Text(label, color = Glass.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StatusMessage(a: AssistantState) {
    GlassCard(accent = Glass.of(a.messageKind).copy(alpha = 0.7f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(Glass.of(a.messageKind))
            Text(
                when (a.messageKind) { MessageKind.SUCCESS -> "Done"; MessageKind.WARNING -> "Check this"; MessageKind.ERROR -> "Problem"; MessageKind.INFO -> "Status" },
                Modifier.padding(start = 10.dp), color = Glass.Muted2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        Gap(6)
        Body(a.message)
    }
}

/** A question the assistant is waiting for: answer by voice or with these buttons. */
@Composable
private fun PromptCard(title: String, options: List<String>, yesNo: Boolean) {
    GlassCard(accent = Glass.Warn.copy(alpha = 0.8f)) {
        Heading(title)
        Caption("Answer out loud, or tap.")
        Gap(10)
        if (yesNo) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Yes", { ClashRuntime.typeCommand("yes") }, Modifier.weight(1f))
                SecondaryButton("No", { ClashRuntime.typeCommand("no") }, Modifier.weight(1f))
            }
        } else {
            options.forEachIndexed { i, name ->
                SecondaryButton("${i + 1}.  $name", { ClashRuntime.typeCommand(name) })
                if (i < options.lastIndex) Gap(8)
            }
        }
    }
}

@Composable
private fun HeardCard(a: AssistantState) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubHeading("Heard", Modifier.weight(1f))
            if (a.heard.isNotBlank()) Pill(if (a.heardFinal) "final" else "listening", if (a.heardFinal) Glass.Ok else Glass.Soft)
        }
        Gap(6)
        if (a.heard.isBlank()) Body("Nothing heard yet. Try \"show available commands\".", color = Glass.Muted)
        else Text("“${a.heard}”", color = Glass.Text, fontSize = 19.sp, fontWeight = FontWeight.Medium, lineHeight = 26.sp)
        a.understood?.let { Gap(6); Caption("Understood as: “$it”", color = Glass.Soft) }
        a.confidence?.let {
            val pct = (it * 100).toInt()
            Gap(8)
            Pill("Confidence $pct%", if (it >= 0.65f) Glass.Ok else if (it >= 0.35f) Glass.Warn else Glass.Bad)
        }
    }
}

@Composable
private fun ControlRow(a: AssistantState, commandsOpen: Boolean, toggleCommands: () -> Unit) {
    val on = a.listening != ListeningState.OFF
    val paused = a.listening == ListeningState.PAUSED
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                if (paused) "Resume" else "Pause",
                { ClashRuntime.typeCommand(if (paused) "resume controller" else "pause controller") },
                Modifier.weight(1f), enabled = on,
            )
            SecondaryButton("Cancel", { ClashRuntime.typeCommand("cancel command") }, Modifier.weight(1f), enabled = on)
        }
        Gap(10)
        SecondaryButton(if (commandsOpen) "Hide available commands" else "Show available commands", toggleCommands)
    }
}

/** Card recognition and tower intent: what was understood, whether or not anything was played. */
@Composable
private fun RecognitionCards(a: AssistantState) {
    GlassCard {
        SubHeading("Card recognition")
        Gap(6)
        val c = a.card
        if (c == null) Caption("No card heard yet.")
        else {
            val color = when (c.kind) {
                CardStatus.Kind.EXACT -> Glass.Ok
                CardStatus.Kind.CLOSE, CardStatus.Kind.AMBIGUOUS -> Glass.Warn
                CardStatus.Kind.UNKNOWN -> Glass.Bad
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color)
                Text(c.cardName ?: "“${c.spoken}”", Modifier.padding(start = 10.dp), color = Glass.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            Caption(c.detail, Modifier.padding(top = 4.dp))
        }
        a.selected?.let { Gap(8); Pill("Selected: $it", Glass.Violet) }
        Caption("Recognising a card does not select or play it. \"Select\" taps it; a place plays it.", Modifier.padding(top = 8.dp))
    }
    Gap(12)
    GlassCard {
        SubHeading("Tower intent")
        Gap(6)
        val t = a.tower
        if (t == null) Caption("No tower heard. Try \"enemy left Princess Tower\".")
        else {
            Text(t.label ?: "Tower", color = Glass.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Caption(t.detail, Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun NextStep(title: String, body: String, action: String?, onClick: () -> Unit) {
    GlassCard(accent = Glass.Violet.copy(alpha = 0.8f)) {
        SubHeading("Next step")
        Gap(4)
        Heading(title)
        Gap(4)
        Body(body, color = Glass.Muted2)
        if (action != null) { Gap(12); PrimaryButton(action, onClick) }
    }
}

@Composable
private fun HistoryCard(a: AssistantState, showAll: Boolean, toggle: () -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("Command history", Modifier.weight(1f))
            if (a.history.size > 6) TextButton(onClick = toggle) { Text(if (showAll) "Fewer" else "All", color = Glass.Soft) }
        }
        if (a.history.isEmpty()) { Gap(6); Caption("Nothing yet. What you say and what happened will be listed here.") }
        a.history.take(if (showAll) 40 else 6).forEach { h ->
            Gap(10)
            Row {
                StatusDot(Glass.of(h.kind), Modifier.padding(top = 5.dp))
                Column(Modifier.padding(start = 10.dp)) {
                    Text("“${h.heard}”", color = Glass.Text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    if (h.outcome.isNotBlank()) Caption(h.outcome)
                }
            }
        }
    }
}

@Composable
private fun CommandsCard(open: Boolean, toggle: () -> Unit) {
    GlassCard {
        Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
            Heading("Available commands", Modifier.weight(1f))
            Text(if (open) "Hide" else "Show", color = Glass.Soft, fontSize = 14.sp)
        }
        if (open) {
            for (g in CommandGuide.groups) {
                Gap(14)
                SubHeading(g.title)
                Caption(g.note)
                for (e in g.examples) {
                    Gap(8)
                    Mono("“${e.say}”")
                    Caption(e.does)
                }
            }
        } else Caption("Say \"show available commands\", or tap Show.", Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun LimitsCard(limits: List<String>) {
    GlassCard {
        Heading("What this can and cannot do")
        for (l in limits) Bullet(l, Glass.Warn)
        Bullet("Towers are understood as places on the screen. Clash Royale has no way to select a tower or aim a troop at one.")
        Bullet("Cards are placed with the screen position you ask for. The game is never read or changed in any other way.")
        Bullet("The microphone listens only while the notification says so. Say \"stop listening\" or tap the microphone to turn it off.")
    }
}
