package io.github.xiankai.ciconnectiondoctor.asha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CochlearHoldTest {

    private val processor = "54:B7:E5:11:1D:EC"

    private fun dump(clients: String) = """
        |  Device: XX:XX:XX:XX:DA:E9 [Persist on Disk] {
        |    connection_counter: 176
        |  }
        |
        |Profile: GattService
        |  Registered App:
        |    Client:
        |$clients
        |    Server:
        |      app_if: 50, appName: android.uid.bluetooth:1002, transport: AUTO
        |        Connection(connId=50, XX:XX:XX:XX:1D:EC, LE, appId=50)
        |
        |  GATT Advertiser Map:
        |    Last Advertising:
        |      com.cochlear.clientremote
        |        Connection(connId=9, XX:XX:XX:XX:1D:EC, LE, appId=9)
        |stack::gatt    2026-12-14 13:34:36.344 xx:xx:xx:xx:1d:ec, BT_TRANSPORT_LE, state: GATT_CH_OPEN, ACL holders app_id: com.cochlear.clientremote (205)
    """.trimMargin()

    @Test
    fun aCochlearClientConnectedToTheProcessorHoldsIt() {
        val clients = """
            |      app_if: 2, appName: com.cochlear.clientremote, transport: LE
            |        Connection(connId=2, XX:XX:XX:XX:1D:EC, LE, appId=2)
        """.trimMargin()
        assertTrue(CochlearHold.holdsLink(dump(clients), processor))
    }

    @Test
    fun aCochlearClientWithoutAConnectionDoesNotHoldIt() {
        val clients = "      app_if: 2, appName: com.cochlear.clientremote, transport: LE"
        assertFalse(CochlearHold.holdsLink(dump(clients), processor))
    }

    @Test
    fun aCochlearClientConnectedElsewhereDoesNotHoldIt() {
        val clients = """
            |      app_if: 2, appName: com.cochlear.clientremote, transport: LE
            |        Connection(connId=2, XX:XX:XX:XX:AA:BB, LE, appId=2)
        """.trimMargin()
        assertFalse(CochlearHold.holdsLink(dump(clients), processor))
    }

    @Test
    fun anotherAppsClientOrTheSystemServerDoesNotCount() {
        val clients = """
            |      app_if: 3, appName: com.even.sg, transport: LE
            |        Connection(connId=3, XX:XX:XX:XX:1D:EC, LE, appId=3)
        """.trimMargin()
        assertFalse(CochlearHold.holdsLink(dump(clients), processor))
    }

    @Test
    fun noRegisteredClientsDoesNotHoldIt() {
        assertFalse(CochlearHold.holdsLink(dump(""), processor))
        assertFalse(CochlearHold.holdsLink("", processor))
    }

    @Test
    fun theAddressMatchIgnoresCase() {
        val clients = """
            |      app_if: 2, appName: com.cochlear.clientremote, transport: LE
            |        Connection(connId=2, xx:xx:xx:xx:1d:ec, LE, appId=2)
        """.trimMargin()
        assertTrue(CochlearHold.holdsLink(dump(clients), processor.lowercase()))
    }

    @Test
    fun anUnsetBackgroundOpReadsAsDefault() {
        assertEquals("default", CochlearHold.backgroundMode("No operations.\nDefault mode: allow\n"))
    }

    @Test
    fun aSetBackgroundOpReadsItsMode() {
        assertEquals("ignore", CochlearHold.backgroundMode("RUN_ANY_IN_BACKGROUND: ignore; time=+3m2s ago\n"))
        assertEquals("allow", CochlearHold.backgroundMode("RUN_ANY_IN_BACKGROUND: allow\n"))
    }
}
