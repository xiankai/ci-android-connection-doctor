package io.github.xiankai.ciconnectiondoctor.asha

enum class Headline {
    PickProcessor,
    HandedOff,
    HandingOff,
    CochlearAppHolding,
    BluetoothOff,
    NeedsConnectTap,
    HelperStopped,
    SoundOn,
    Reconnecting,
    WaitingForProcessor,
    SoundOff,
    Checking,
}

enum class HomeAction { PickProcessor, BringSoundBack, RetryHandOff, TurnOnBluetooth, OpenProcessorPage, StartHelper, FixNow }

data class HomeStatus(
    val headline: Headline,
    val action: HomeAction? = null,
    val offerHandOff: Boolean = false,
    val otherDeviceHint: Boolean = false,
)

data class HomeInputs(
    val processorPicked: Boolean,
    val helperReady: Boolean,
    val helperConnecting: Boolean = false,
    val guardRunning: Boolean = false,
    val mode: Mode = Mode.Auto,
    val phase: Phase? = null,
    val guardSnapshot: LinkSnapshot? = null,
    val publicLink: PublicLinkState? = null,
    val guideStep: GuideStep? = null,
    val pausedByGuard: Boolean = false,
    val guardFoundNoLink: Boolean = false,
    val handOffCheck: HandOffCheck? = null,
)

object Home {

    fun status(inputs: HomeInputs): HomeStatus = with(inputs) {
        val status = headline()
        status.copy(
            offerHandOff = canHandOff,
            otherDeviceHint = status.headline == Headline.WaitingForProcessor && guardFoundNoLink,
        )
    }

    private fun HomeInputs.headline(): HomeStatus {
        val startHelperIfNeeded = HomeAction.StartHelper.takeUnless { helperReady }
        return when {
            !processorPicked -> HomeStatus(Headline.PickProcessor, HomeAction.PickProcessor)
            mode == Mode.HandedOff -> handedOff(startHelperIfNeeded)
            bluetoothOff -> HomeStatus(Headline.BluetoothOff, HomeAction.TurnOnBluetooth)
            guideStep == GuideStep.ConnectStreaming -> HomeStatus(Headline.NeedsConnectTap, HomeAction.OpenProcessorPage)
            guideStep != null -> HomeStatus(Headline.HelperStopped, HomeAction.StartHelper)
            soundOn -> HomeStatus(Headline.SoundOn, startHelperIfNeeded)
            !helperReady && (guardRunning || pausedByGuard) -> HomeStatus(Headline.HelperStopped, HomeAction.StartHelper)
            linkUp == false -> HomeStatus(Headline.WaitingForProcessor, startHelperIfNeeded)
            guardHasReading -> HomeStatus(Headline.Reconnecting)
            linkUp == true -> HomeStatus(Headline.SoundOff, startHelperIfNeeded ?: HomeAction.FixNow)
            else -> HomeStatus(Headline.Checking)
        }
    }

    private fun HomeInputs.handedOff(startHelperIfNeeded: HomeAction?): HomeStatus = when {
        checkedHandOff == HandOffCheck.CochlearAppHolding -> HomeStatus(Headline.CochlearAppHolding, startHelperIfNeeded ?: HomeAction.RetryHandOff)
        startHelperIfNeeded != null -> HomeStatus(Headline.HandedOff, startHelperIfNeeded)
        checkedHandOff == HandOffCheck.Checking -> HomeStatus(Headline.HandingOff, HomeAction.BringSoundBack)
        else -> HomeStatus(Headline.HandedOff, HomeAction.BringSoundBack)
    }

    private val HomeInputs.checkedHandOff: HandOffCheck?
        get() = handOffCheck.takeIf { guardRunning }

    private val HomeInputs.canHandOff: Boolean
        get() = processorPicked && helperReady && !helperConnecting && mode == Mode.Auto

    private val HomeInputs.guardHasReading: Boolean
        get() = guardRunning && phase != null && guardSnapshot != null

    private val HomeInputs.bluetoothOff: Boolean
        get() = publicLink?.adapterOn == false || guardHasReading && guardSnapshot?.adapterOn == false

    private val HomeInputs.soundOn: Boolean
        get() = if (guardHasReading) phase is Phase.Healthy else publicLink?.asha == AshaState.Connected

    private val HomeInputs.linkUp: Boolean?
        get() = if (guardHasReading) guardSnapshot?.linkUp else publicLink?.linkUp
}
