package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.transport.IphoneUsbModeSwitch.Companion.GET_MODE_REQUEST
import com.shilapi.xcertplay.transport.IphoneUsbModeSwitch.Companion.SET_MODE_REQUEST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IphoneUsbModeSwitchTest {
    /** One scripted reply: the transfer result, the bytes the iPhone writes, and how long it takes. */
    private data class Reply(val transferred: Int, val bytes: List<Int> = emptyList(), val millis: Long = 3)

    private class ScriptedIphone(vararg script: Pair<Pair<Int, Int>, Reply>) {
        private val pending = script.toMutableList()
        val requests = mutableListOf<Pair<Int, Int>>()
        val sleeps = mutableListOf<Long>()
        val diagnostics = mutableListOf<String>()
        var configurationReads = 0
        var now = 0L

        fun switch() = IphoneUsbModeSwitch(
            transfer = { request, index, buffer, _ ->
                requests += request to index
                val next = pending.removeAt(0)
                assertEquals("unexpected request order", next.first, request to index)
                next.second.bytes.forEachIndexed { i, value -> buffer[i] = value.toByte() }
                now += next.second.millis
                next.second.transferred
            },
            onDiagnostic = { diagnostics += it },
            describeConfigurations = { configurationReads++; "1[0/0:6.1.1x3] 3[0/0:6.1.1x3,1/0:ff.fe.2x2]" },
            elapsedMillis = { now },
            sleep = { sleeps += it; now += it },
        )

        fun assertScriptConsumed() = assertTrue("unused replies: $pending", pending.isEmpty())
    }

    private val mode4 = SET_MODE_REQUEST to 4
    private val mode3 = SET_MODE_REQUEST to 3
    private val query = GET_MODE_REQUEST to 0
    private val refused = Reply(-1)

    @Test fun iOS16AndLaterAcceptMode4WithoutAnyModeQuery() {
        val iphone = ScriptedIphone(mode4 to Reply(1, listOf(0)))
        assertEquals(IphoneUsbModeSwitch.Result.Accepted(4), iphone.switch().request())
        assertEquals(listOf(mode4), iphone.requests)
        assertEquals(emptyList<Long>(), iphone.sleeps)
        assertEquals(0, iphone.configurationReads)
    }

    @Test fun mode4IsRetriedWithTheExistingBackoff() {
        val iphone = ScriptedIphone(mode4 to refused, mode4 to refused, mode4 to Reply(1, listOf(0)))
        assertEquals(IphoneUsbModeSwitch.Result.Accepted(4), iphone.switch().request())
        assertEquals(listOf(200L, 400L), iphone.sleeps)
        iphone.assertScriptConsumed()
    }

    @Test fun legacyShortModeReplyTriesMode3AndAcceptsAZeroReply() {
        val iphone = ScriptedIphone(
            mode4 to refused, mode4 to refused, mode4 to refused,
            query to Reply(3, listOf(3, 3, 3)),
            mode3 to Reply(1, listOf(0)),
        )
        assertEquals(IphoneUsbModeSwitch.Result.Accepted(3), iphone.switch().request())
        assertEquals(listOf(mode4, mode4, mode4, query, mode3), iphone.requests)
        assertTrue(iphone.diagnostics.any { it.contains("current=3:3:3 (short:3)") && it.contains("legacyReply=true") })
        assertTrue(iphone.diagnostics.any { it.contains("configurations=1[0/0:6.1.1x3]") })
        assertTrue(iphone.diagnostics.any { it.contains("USB mode 3 accepted") })
        assertEquals(1, iphone.configurationReads)
    }

    @Test fun fullModeReplyFromANewerIphoneNeverTriesMode3() {
        val iphone = ScriptedIphone(
            mode4 to refused, mode4 to refused, mode4 to refused,
            query to Reply(4, listOf(3, 3, 3, 0)),
        )
        val result = iphone.switch().request() as IphoneUsbModeSwitch.Result.Refused
        assertEquals(listOf(mode4, mode4, mode4, query), iphone.requests)
        assertEquals(
            "CarPlay configuration request transferred -1 of 1 bytes " +
                "(after 3 attempts, refused immediately, slowest 3ms); USB mode=3:3:3:0",
            result.message,
        )
        assertFalse(result.message.contains("Trust"))
        assertFalse(result.message.contains("cable"))
    }

    @Test fun unreadableModeReplyNeverTriesMode3() {
        val iphone = ScriptedIphone(mode4 to refused, mode4 to refused, mode4 to refused, query to refused)
        val result = iphone.switch().request() as IphoneUsbModeSwitch.Result.Refused
        assertTrue(result.message.endsWith("USB mode=unreadable(-1)"))
        iphone.assertScriptConsumed()
    }

    @Test fun mode3RefusalIsReportedBesideMode4() {
        val iphone = ScriptedIphone(
            mode4 to refused, mode4 to refused, mode4 to refused,
            query to Reply(3, listOf(3, 3, 3)),
            mode3 to refused,
        )
        val result = iphone.switch().request() as IphoneUsbModeSwitch.Result.Refused
        assertTrue(result.message.startsWith("CarPlay configuration request transferred -1 of 1 bytes"))
        assertTrue(result.message.endsWith("USB mode=3:3:3 (short:3); mode 3 transferred -1 (refused immediately, slowest 3ms)"))
    }

    @Test fun nonZeroMode3ReplyMeansTheIphoneStaysInItsCurrentMode() {
        val iphone = ScriptedIphone(
            mode4 to refused, mode4 to refused, mode4 to refused,
            query to Reply(3, listOf(3, 3, 3)),
            mode3 to Reply(1, listOf(1)),
        )
        val result = iphone.switch().request() as IphoneUsbModeSwitch.Result.Refused
        assertTrue(result.message.endsWith("; mode 3 transferred 1 reply=1 (refused immediately, slowest 3ms)"))
    }

    @Test fun timeoutsAreNotReportedAsAnImmediateRefusal() {
        val timeout = Reply(-1, millis = 1_000)
        val iphone = ScriptedIphone(mode4 to timeout, mode4 to timeout, mode4 to timeout, query to timeout)
        val result = iphone.switch().request() as IphoneUsbModeSwitch.Result.Refused
        assertTrue(result.message.contains("(after 3 attempts, no reply, slowest 1000ms)"))
    }

    @Test fun interruptedBackoffStopsRetrying() {
        val requests = mutableListOf<Pair<Int, Int>>()
        val switch = IphoneUsbModeSwitch(
            transfer = { request, index, _, _ ->
                requests += request to index
                -1
            },
            onDiagnostic = {},
            describeConfigurations = { "" },
            elapsedMillis = { 0L },
            sleep = { throw InterruptedException() },
        )
        try {
            val result = switch.request() as IphoneUsbModeSwitch.Result.Refused
            assertTrue(result.message.contains("(after 1 attempts,"))
            assertEquals(listOf(mode4, query), requests)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun modeDescriptionsMatchUpstreamDiagnostics() {
        val reply = byteArrayOf(5, 3, 3, 0)
        assertEquals("5:3:3:0", IphoneUsbModeSwitch.describeMode(4, reply))
        assertEquals("5:3:3 (short:3)", IphoneUsbModeSwitch.describeMode(3, reply))
        assertEquals("unreadable(0)", IphoneUsbModeSwitch.describeMode(0, reply))
        assertEquals("unreadable(-1)", IphoneUsbModeSwitch.describeMode(-1, reply))
    }
}
