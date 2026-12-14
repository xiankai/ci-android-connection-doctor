package io.github.xiankai.ciconnectiondoctor.asha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandOffCheckTest {

    private fun handedOffLink(holds: Boolean?) =
        LinkSnapshot(linkUp = true, asha = AshaState.Disconnected, ashaAllowed = false, cochlearAppHolds = holds)

    private fun RecoveryCoordinator.read(holds: Boolean?, nowMs: Long) = step(handedOffLink(holds), nowMs)

    private fun handedOff() = RecoveryCoordinator().apply { handOff(0) }

    @Test
    fun handOffRestrictsTheCochlearAppBeforeStoppingIt() {
        val commands = RecoveryCoordinator().handOff(0).commands
        assertEquals(listOf(Command.SetAshaAllowed(false), Command.RestrictCochlearApp, Command.StopCochlearApp), commands)
    }

    @Test
    fun handOffStartsAsChecking() {
        assertEquals(HandOffCheck.Checking, handedOff().handOffCheck)
    }

    @Test
    fun noReadingKeepsChecking() {
        val coordinator = handedOff()
        (0L..60_000L step 1_000).forEach { coordinator.read(null, it) }
        assertEquals(HandOffCheck.Checking, coordinator.handOffCheck)
    }

    @Test
    fun handOffIsConfirmedOnceTheCochlearAppStaysOffForTheClearWindow() {
        val coordinator = handedOff()
        coordinator.read(false, 1_000)
        coordinator.read(false, 5_000)
        assertEquals(HandOffCheck.Checking, coordinator.handOffCheck)
        val confirmed = coordinator.read(false, 6_000)
        assertEquals(HandOffCheck.Clear, coordinator.handOffCheck)
        assertEquals(1, confirmed.events.size)
    }

    @Test
    fun aRespawnRestartsTheClearWindow() {
        val coordinator = handedOff()
        coordinator.read(false, 250)
        coordinator.read(true, 1_250)
        coordinator.read(false, 3_000)
        coordinator.read(false, 7_000)
        assertEquals(HandOffCheck.Checking, coordinator.handOffCheck)
        coordinator.read(false, 8_000)
        assertEquals(HandOffCheck.Clear, coordinator.handOffCheck)
    }

    @Test
    fun aRespawnIsStoppedAgainThenLosesItsBluetoothPermission() {
        val coordinator = handedOff()
        assertEquals(emptyList<Command>(), coordinator.read(true, 1_000).commands)
        assertEquals(listOf(Command.StopCochlearApp), coordinator.read(true, 2_000).commands)
        assertEquals(emptyList<Command>(), coordinator.read(true, 3_000).commands)
        assertEquals(listOf(Command.RevokeCochlearBluetooth, Command.StopCochlearApp), coordinator.read(true, 4_000).commands)
        assertEquals(HandOffCheck.Checking, coordinator.handOffCheck)
    }

    @Test
    fun theCochlearAppStillHoldingAfterEveryRetryIsReportedOnce() {
        val coordinator = handedOff()
        listOf(2_000L, 4_000L).forEach { coordinator.read(true, it) }
        val reported = coordinator.read(true, 6_000)
        assertEquals(HandOffCheck.CochlearAppHolding, coordinator.handOffCheck)
        assertEquals(emptyList<Command>(), reported.commands)
        assertEquals(1, reported.events.size)
        assertEquals(Decision.NONE, coordinator.read(true, 9_000))
    }

    @Test
    fun aHoldingCochlearAppThatLetsGoClearsTheHandOff() {
        val coordinator = handedOff()
        listOf(2_000L, 4_000L, 6_000L).forEach { coordinator.read(true, it) }
        coordinator.read(false, 9_000)
        coordinator.read(false, 14_000)
        assertEquals(HandOffCheck.Clear, coordinator.handOffCheck)
    }

    @Test
    fun openingTheCochlearAppAfterAConfirmedHandOffIsReportedNotStopped() {
        val coordinator = handedOff()
        coordinator.read(false, 1_000)
        coordinator.read(false, 6_000)
        val tookBack = coordinator.read(true, 60_000)
        assertEquals(HandOffCheck.CochlearAppHolding, coordinator.handOffCheck)
        assertEquals(emptyList<Command>(), tookBack.commands)
    }

    @Test
    fun tryingAgainRetriesAfresh() {
        val coordinator = handedOff()
        listOf(2_000L, 4_000L, 6_000L).forEach { coordinator.read(true, it) }
        coordinator.handOff(10_000)
        assertEquals(HandOffCheck.Checking, coordinator.handOffCheck)
        assertEquals(listOf(Command.StopCochlearApp), coordinator.read(true, 12_000).commands)
    }

    @Test
    fun aGuardRestartWhileHandedOffOnlyReports() {
        val coordinator = handedOff()
        coordinator.reset()
        assertEquals(HandOffCheck.Checking, coordinator.handOffCheck)
        assertEquals(emptyList<Command>(), coordinator.read(true, 1_000).commands)
        assertEquals(HandOffCheck.CochlearAppHolding, coordinator.handOffCheck)
    }

    @Test
    fun ashaIsStillRepausedAlongsideTheCheck() {
        val coordinator = handedOff()
        val reallowed = handedOffLink(holds = true).copy(ashaAllowed = true)
        assertEquals(listOf(Command.SetAshaAllowed(false), Command.StopCochlearApp), coordinator.step(reallowed, 2_000).commands)
    }

    @Test
    fun backToPhoneReleasesTheCochlearAppFirstAndEndsTheCheck() {
        val coordinator = handedOff()
        val back = coordinator.backToPhone(1_000)
        assertEquals(Command.ReleaseCochlearApp, back.commands.first())
        assertTrue(Command.SetAshaAllowed(false) in back.commands)
        assertNull(coordinator.handOffCheck)
    }

    @Test
    fun autoModeHasNoHandOffCheck() {
        val coordinator = RecoveryCoordinator()
        coordinator.step(LinkSnapshot(linkUp = true, asha = AshaState.Connected, ashaAllowed = true, cochlearAppHolds = true), 0)
        assertNull(coordinator.handOffCheck)
    }

    @Test
    fun noLinkDuringAHandOffDoesNotCountAgainstBringingSoundBack() {
        val coordinator = handedOff()
        val noLink = LinkSnapshot(linkUp = false, asha = AshaState.Disconnected, ashaAllowed = false)
        (0L..60_000L step 1_000).forEach { coordinator.step(noLink, it) }
        coordinator.backToPhone(65_000)
        coordinator.step(noLink, 66_000)
        assertFalse(coordinator.isDone(84_000))
        assertTrue(coordinator.isDone(126_000))
    }
}
