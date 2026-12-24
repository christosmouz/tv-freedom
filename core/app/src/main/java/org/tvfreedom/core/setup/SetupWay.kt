package org.tvfreedom.core.setup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The pages of setup, in order. Saved by name, so setup carries on where it was after a restart.
 * Phone, the square to scan, is not one of the questions: any page can lead to it and back.
 */
enum class SetupStep { Welcome, Phone, Look, Control, Apps, Privacy, Done }

/** Where setup is being done right now. The TV shows more of itself while a phone does the choosing. */
enum class Lead { Tv, Phone }

/** The way through setup. There is one, whether the TV's remote or a phone moves along it, and both can at any moment. */
class SetupWay(
    /** Someone who runs setup again on a TV that is already theirs is not asked for that once more. */
    controlled: Boolean,
    saved: SetupStep,
    private val save: (SetupStep) -> Unit,
    private val leave: () -> Unit,
) {
    val steps: List<SetupStep> = SetupStep.entries.filter { it != SetupStep.Phone && !(it == SetupStep.Control && controlled && saved != it) }

    /** The pages that ask something. Each is one piece of the line at the top. */
    val questions: List<SetupStep> = steps - SetupStep.Welcome - SetupStep.Done

    var step by mutableStateOf(if (saved in steps || saved == SetupStep.Phone) saved else SetupStep.Welcome)
        private set
    var lead by mutableStateOf(Lead.Tv)

    /** Set during a side trip to another page: where it ends. */
    var returnTo by mutableStateOf<SetupStep?>(null)
        private set

    fun go(to: SetupStep) {
        step = to
        save(to)
    }

    fun trip(to: SetupStep) {
        if (to == step) return
        returnTo = returnTo ?: step
        go(to)
    }

    fun next(by: Lead) {
        lead = by
        val end = returnTo
        returnTo = null
        val to = end ?: steps.firstOrNull { it > step } ?: SetupStep.Done
        // A phone has nothing to read on the last page: it turns into the remote there and then.
        if (to == SetupStep.Done && end == null && by == Lead.Phone) leave() else go(to)
    }

    fun back(by: Lead) {
        lead = by
        val end = returnTo
        returnTo = null
        go(end ?: steps.lastOrNull { it < step } ?: SetupStep.Welcome)
    }

    /** A phone was let in. Where the TV was waiting for one, that was the way on. */
    fun phoneJoined() {
        lead = Lead.Phone
        val end = returnTo
        when {
            step == SetupStep.Phone && end != null -> { returnTo = null; go(end) }
            step == SetupStep.Welcome || step == SetupStep.Phone -> { returnTo = null; go(SetupStep.Look) }
        }
    }
}
