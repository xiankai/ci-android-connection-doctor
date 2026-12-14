package io.github.xiankai.ciconnectiondoctor.asha

data class RecoveryTiming(
    val ashaDropGraceMs: Long = 2_000,
    val dormantLinkStableMs: Long = 8_000,
    val pausedLinkStableMs: Long = 5_000,
    val verifyMs: Long = 5_000,
    val healthyConfirmMs: Long = 10_000,
    val pauseRetryMs: Long = 1_000,
    val noLinkWarningMs: Long = 20_000,
    val nudgeDelayMs: Long = 1_000,
    val cochlearRestartsPerRecovery: Int = 1,
    val noLinkGiveUpMs: Long = 60_000,
    val handOffClearMs: Long = 5_000,
    val handOffRetryMs: Long = 2_000,
    val handOffRetries: Int = 2,
)

enum class Mode { Auto, HandedOff }

enum class HandOffCheck { Checking, Clear, CochlearAppHolding }

sealed interface Phase {
    data class Healthy(val sinceMs: Long, val confirmed: Boolean = false) : Phase
    data class Watching(val sinceMs: Long) : Phase
    data class Paused(val sinceMs: Long, val lastPauseRequestMs: Long, val warnedNoLink: Boolean = false) : Phase
    data class Verifying(val sinceMs: Long) : Phase
    data object HandedOff : Phase
}

class RecoveryCoordinator(private val timing: RecoveryTiming = RecoveryTiming()) {

    var mode: Mode = Mode.Auto
        private set

    var phase: Phase? = null
        private set

    var recoveries: Int = 0
        private set

    var gaveUp: Boolean = false
        private set

    var handOffCheck: HandOffCheck? = null
        private set

    private class HandOffWatch(var retriesLeft: Int, var lastActionMs: Long?, var clearSinceMs: Long? = null)

    private var handOffWatch: HandOffWatch? = null

    private var linkUpSinceMs: Long? = null
    private var lastLinkDropMs: Long? = null
    private var adapterWasOff = false
    private var nudgeArmed = false
    private var restartsLeft = timing.cochlearRestartsPerRecovery
    private var resumeAttempted = false
    private var restartEvenWithLink = false
    private var recoveryPending = false
    private var noLinkSinceMs: Long? = null

    fun reset() {
        phase = Phase.HandedOff.takeIf { mode == Mode.HandedOff }
        watchHandOff(retries = 0, actionMs = null)
        linkUpSinceMs = null
        lastLinkDropMs = null
        adapterWasOff = false
        nudgeArmed = false
        newRecovery(restartEvenWithLink = false)
        recoveryPending = false
        noLinkSinceMs = null
    }

    private fun newRecovery(restartEvenWithLink: Boolean) {
        restartsLeft = timing.cochlearRestartsPerRecovery
        resumeAttempted = false
        this.restartEvenWithLink = restartEvenWithLink
        gaveUp = false
    }

    fun isDone(nowMs: Long): Boolean {
        if (mode != Mode.Auto) return false
        if (gaveUp) return true
        val current = phase
        if (current is Phase.Healthy && current.confirmed) return true
        val since = noLinkSinceMs ?: return false
        return nowMs - since >= timing.noLinkGiveUpMs
    }

    fun handOff(nowMs: Long): Decision {
        mode = Mode.HandedOff
        phase = Phase.HandedOff
        watchHandOff(retries = timing.handOffRetries, actionMs = nowMs)
        return Decision(
            listOf(Command.SetAshaAllowed(false), Command.RestrictCochlearApp, Command.StopCochlearApp),
            listOf("Handed off: ASHA paused, the Cochlear app kept out of the background and stopped so another device can take the processor"),
        )
    }

    fun backToPhone(nowMs: Long): Decision {
        mode = Mode.Auto
        watchHandOff(retries = 0, actionMs = null)
        noLinkSinceMs = null
        nudgeArmed = true
        newRecovery(restartEvenWithLink = true)
        val paused = pause(nowMs, "Back to phone: restarting the Cochlear app's link before resuming ASHA")
        return paused.copy(commands = listOf(Command.ReleaseCochlearApp) + paused.commands)
    }

    private fun watchHandOff(retries: Int, actionMs: Long?) {
        val handedOff = mode == Mode.HandedOff
        handOffCheck = HandOffCheck.Checking.takeIf { handedOff }
        handOffWatch = HandOffWatch(retries, actionMs).takeIf { handedOff }
    }

    fun onStop(snapshot: LinkSnapshot): Decision {
        if (mode == Mode.HandedOff || snapshot.ashaAllowed) return Decision.NONE
        return Decision(listOf(Command.SetAshaAllowed(true)), listOf("Stopping: ASHA allowed again"))
    }

    fun step(snapshot: LinkSnapshot, nowMs: Long): Decision {
        noLinkSinceMs = if (snapshot.adapterOn && !snapshot.linkUp) noLinkSinceMs ?: nowMs else null
        if (!snapshot.adapterOn) {
            trackLink(false, nowMs)
            adapterWasOff = true
            return Decision.NONE
        }
        if (adapterWasOff) {
            adapterWasOff = false
            nudgeArmed = true
            newRecovery(restartEvenWithLink = true)
        }
        if (phase == null) nudgeArmed = true
        trackLink(snapshot.linkUp, nowMs)
        if (mode == Mode.HandedOff) {
            val repause = listOf(Command.SetAshaAllowed(false)).takeIf { snapshot.ashaAllowed }.orEmpty()
            val check = snapshot.cochlearAppHolds?.let { checkHandOff(it, nowMs) } ?: Decision.NONE
            return Decision(repause + check.commands, check.events)
        }
        if (gaveUp) return Decision.NONE
        return when (val current = phase) {
            null -> start(snapshot, nowMs)
            is Phase.Healthy -> healthy(current, snapshot, nowMs)
            is Phase.Watching -> watching(current, snapshot, nowMs)
            is Phase.Paused -> paused(current, snapshot, nowMs)
            is Phase.Verifying -> verifying(current, snapshot, nowMs)
            Phase.HandedOff -> Decision.NONE
        }
    }

    private fun checkHandOff(cochlearAppHolds: Boolean, nowMs: Long): Decision {
        val watch = handOffWatch ?: return Decision.NONE
        if (!cochlearAppHolds) return cochlearAppLetGo(watch, nowMs)
        watch.clearSinceMs = null
        val lastActionMs = watch.lastActionMs
        if (lastActionMs != null && nowMs - lastActionMs < timing.handOffRetryMs) return Decision.NONE
        if (lastActionMs != null && watch.retriesLeft > 0) {
            watch.retriesLeft--
            watch.lastActionMs = nowMs
            return retryHandOff(lastRetry = watch.retriesLeft == 0)
        }
        if (handOffCheck == HandOffCheck.CochlearAppHolding) return Decision.NONE
        val tookItBack = handOffCheck == HandOffCheck.Clear
        handOffCheck = HandOffCheck.CochlearAppHolding
        val event = if (tookItBack) {
            "The Cochlear app took the processor back; another device can't use it until it lets go"
        } else {
            "The Cochlear app is still holding the processor; another device can't take it"
        }
        return Decision(events = listOf(event))
    }

    private fun retryHandOff(lastRetry: Boolean): Decision = if (lastRetry) {
        Decision(
            listOf(Command.RevokeCochlearBluetooth, Command.StopCochlearApp),
            listOf("The Cochlear app re-attached to the processor again; taking its Bluetooth permission until sound comes back to the phone"),
        )
    } else {
        Decision(
            listOf(Command.StopCochlearApp),
            listOf("The Cochlear app came back and re-attached to the processor; stopping it again"),
        )
    }

    private fun cochlearAppLetGo(watch: HandOffWatch, nowMs: Long): Decision {
        val clearSinceMs = watch.clearSinceMs ?: nowMs.also { watch.clearSinceMs = it }
        if (handOffCheck == HandOffCheck.Clear || nowMs - clearSinceMs < timing.handOffClearMs) return Decision.NONE
        val wasHolding = handOffCheck == HandOffCheck.CochlearAppHolding
        handOffCheck = HandOffCheck.Clear
        watch.retriesLeft = 0
        val event = if (wasHolding) {
            "The Cochlear app let go of the processor; another device can take it"
        } else {
            "The Cochlear app stayed off the processor for ${timing.handOffClearMs / 1000} s; hand-off confirmed"
        }
        return Decision(events = listOf(event))
    }

    private fun trackLink(linkUp: Boolean, nowMs: Long) {
        val wasUp = linkUpSinceMs != null
        if (linkUp && !wasUp) linkUpSinceMs = nowMs
        if (!linkUp && wasUp) {
            linkUpSinceMs = null
            lastLinkDropMs = nowMs
        }
    }

    private fun linkDroppedSince(sinceMs: Long): Boolean = (lastLinkDropMs ?: Long.MIN_VALUE) >= sinceMs

    private fun linkStableMs(nowMs: Long, notBeforeMs: Long = Long.MIN_VALUE): Long {
        val upSince = linkUpSinceMs ?: return 0
        return nowMs - maxOf(upSince, notBeforeMs)
    }

    private fun start(snapshot: LinkSnapshot, nowMs: Long): Decision {
        if (!snapshot.ashaAllowed) { // stack-reviewer-ignore: start only runs while phase is null, on the tick's fresh device snapshot, and always leaves phase set, so it fires once per guard run
            val next = start(snapshot.copy(ashaAllowed = true), nowMs)
            return Decision(
                listOf(Command.SetAshaAllowed(true)) + next.commands,
                listOf("ASHA was left paused by an earlier run; allowing it again") + next.events,
            )
        }
        if (snapshot.asha == AshaState.Connected) return becomeHealthy(nowMs, "ASHA already connected")
        return startWatching(snapshot, nowMs, "ASHA not connected; watching the link")
    }

    private fun healthy(current: Phase.Healthy, snapshot: LinkSnapshot, nowMs: Long): Decision {
        if (snapshot.asha == AshaState.Connected) {
            if (current.confirmed || nowMs - current.sinceMs < timing.healthyConfirmMs) return Decision.NONE
            phase = current.copy(confirmed = true)
            nudgeArmed = false
            newRecovery(restartEvenWithLink = false)
            if (!recoveryPending) return Decision.NONE
            recoveryPending = false
            recoveries++
            return Decision(events = listOf("ASHA held for ${timing.healthyConfirmMs / 1000} s; recovery confirmed"))
        }
        if (!current.confirmed) {
            nudgeArmed = true
            recoveryPending = false
        }
        return startWatching(snapshot, nowMs, "ASHA dropped; watching the link")
    }

    private fun startWatching(snapshot: LinkSnapshot, nowMs: Long, event: String): Decision {
        val watching = Phase.Watching(nowMs)
        phase = watching
        val next = watching(watching, snapshot, nowMs)
        return Decision(next.commands, listOf(event) + next.events)
    }

    private fun watching(current: Phase.Watching, snapshot: LinkSnapshot, nowMs: Long): Decision {
        if (snapshot.asha == AshaState.Connected) return becomeHealthy(nowMs, "ASHA reconnected on its own")
        if (!snapshot.ashaAllowed) {
            phase = Phase.Paused(nowMs, nowMs)
            return Decision(events = listOf("ASHA is paused; waiting for a stable link"))
        }
        if (linkDroppedSince(current.sinceMs)) {
            return pause(nowMs, "Link dropped while ASHA was reconnecting; pausing ASHA so the Cochlear app can reconnect")
        }
        if (nowMs - current.sinceMs < timing.ashaDropGraceMs) return Decision.NONE
        if (!snapshot.linkUp) return pause(nowMs, "No link; pausing ASHA until the Cochlear app reconnects")
        if (linkStableMs(nowMs) < timing.dormantLinkStableMs) return Decision.NONE
        startVerifying(nowMs)
        return Decision(
            listOf(Command.ConnectAsha),
            listOf("Link stable without ASHA; connecting ASHA"),
        )
    }

    private fun paused(current: Phase.Paused, snapshot: LinkSnapshot, nowMs: Long): Decision {
        if (snapshot.ashaAllowed) {
            if (nowMs - current.lastPauseRequestMs < timing.pauseRetryMs) return Decision.NONE
            phase = current.copy(lastPauseRequestMs = nowMs)
            return Decision(listOf(Command.SetAshaAllowed(false)))
        }
        if (restartDue(current, snapshot, nowMs)) {
            nudgeArmed = false
            if (restartsLeft == 0) {
                gaveUp = true
                return Decision(events = listOf("Restarting the Cochlear app didn't bring streaming back; giving up"))
            }
            restartsLeft--
            restartEvenWithLink = false
            phase = current.copy(sinceMs = nowMs, warnedNoLink = false)
            return Decision(
                listOf(Command.RestartCochlearApp),
                listOf("Restarting the Cochlear app so it sets up a fresh link"),
            )
        }
        if (snapshot.linkUp && linkStableMs(nowMs, notBeforeMs = current.sinceMs) >= timing.pausedLinkStableMs) {
            startVerifying(nowMs)
            return Decision(
                listOf(Command.SetAshaAllowed(true), Command.ConnectAsha),
                listOf("Link stable with ASHA paused; resuming and connecting ASHA"),
            )
        }
        if (!snapshot.linkUp && !current.warnedNoLink && nowMs - current.sinceMs >= timing.noLinkWarningMs) {
            phase = current.copy(warnedNoLink = true)
            return Decision(events = listOf("Still no link ${timing.noLinkWarningMs / 1000} s after pausing ASHA; is the Cochlear app running?"))
        }
        return Decision.NONE
    }

    private fun restartDue(current: Phase.Paused, snapshot: LinkSnapshot, nowMs: Long): Boolean {
        if (!nudgeArmed || nowMs - current.sinceMs < timing.nudgeDelayMs) return false
        return !snapshot.linkUp || resumeAttempted || restartEvenWithLink
    }

    private fun startVerifying(nowMs: Long) {
        phase = Phase.Verifying(nowMs)
        resumeAttempted = true
    }

    private fun verifying(current: Phase.Verifying, snapshot: LinkSnapshot, nowMs: Long): Decision {
        if (snapshot.asha == AshaState.Connected) {
            recoveryPending = true
            return becomeHealthy(nowMs, "ASHA connected ${nowMs - current.sinceMs} ms after the connect request")
        }
        if (linkDroppedSince(current.sinceMs)) return failVerify(nowMs, "Link dropped while connecting ASHA; pausing again")
        if (nowMs - current.sinceMs >= timing.verifyMs) {
            return failVerify(nowMs, "ASHA did not connect within ${timing.verifyMs / 1000} s; pausing again")
        }
        return Decision.NONE
    }

    private fun failVerify(nowMs: Long, event: String): Decision {
        nudgeArmed = true
        return pause(nowMs, event)
    }

    private fun becomeHealthy(nowMs: Long, event: String): Decision {
        phase = Phase.Healthy(nowMs)
        return Decision(events = listOf(event))
    }

    private fun pause(nowMs: Long, event: String): Decision {
        phase = Phase.Paused(nowMs, nowMs)
        return Decision(listOf(Command.SetAshaAllowed(false)), listOf(event))
    }
}
