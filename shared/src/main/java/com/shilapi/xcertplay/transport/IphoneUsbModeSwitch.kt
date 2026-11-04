package com.shilapi.xcertplay.transport

/**
 * Asks the iPhone for a USB mode that exposes the CDC-NCM function wired CarPlay runs over.
 *
 * The Apple vendor requests are the ones usbmuxd documents: `0x45` reads the current mode
 * (4-byte reply) and `0x52` selects one (value 0, index = mode, 1-byte reply). The iPhone
 * accepts by answering, then disconnects and re-enumerates with the extra configuration.
 *
 * Mode 4 (USB Ethernet + CDC-NCM) is the one LIVI uses. usbmuxd records it as iOS 16.0 or later
 * (libimobiledevice/usbmuxd df80b73). iOS 12 and 15 refuse it even while unlocked and answer
 * the mode query with 3 bytes instead of 4 (upstream #455, #509).
 *
 * Experiment: only after that short reply, this also asks for mode 3 (CDC-NCM), which usbmuxd
 * switched an iPhone 7 Plus into (usbmuxd f8be60c). A newer iPhone that refuses mode 4, for
 * example because it is locked, gives a full reply and keeps the plain refusal.
 */
internal class IphoneUsbModeSwitch(
    private val transfer: VendorRequest,
    private val onDiagnostic: (String) -> Unit,
    private val describeConfigurations: () -> String,
    private val elapsedMillis: () -> Long,
    private val sleep: (Long) -> Unit,
) {
    /** Device-to-host vendor request with UsbDeviceConnection.controlTransfer's return contract. */
    fun interface VendorRequest {
        fun transfer(request: Int, index: Int, buffer: ByteArray, timeoutMillis: Int): Int
    }

    sealed class Result {
        /** The iPhone accepted [mode]; close the connection and wait for re-enumeration. */
        data class Accepted(val mode: Int) : Result()

        /** Every request was refused; [message] keeps the "CarPlay configuration request" prefix. */
        data class Refused(val message: String) : Result()
    }

    private class Attempts(val transferred: Int, val reply: Int?, val slowestMillis: Long, val count: Int) {
        /** Android returns -1 for a STALL and for a timeout alike; only the duration tells them apart. */
        fun outcome(): String = if (slowestMillis < TIMEOUT_MILLIS / 2) {
            "refused immediately, slowest ${slowestMillis}ms"
        } else {
            "no reply, slowest ${slowestMillis}ms"
        }
    }

    fun request(): Result {
        val mode4 = select(MODE_USB_ETHERNET_CDC_NCM, MODE_4_ATTEMPTS)
        // Unchanged acceptance for iOS 16 and later: one byte answered.
        if (mode4.transferred == SELECT_REPLY_LENGTH) return Result.Accepted(MODE_USB_ETHERNET_CDC_NCM)

        val reply = ByteArray(MODE_REPLY_LENGTH)
        val read = transfer.transfer(GET_MODE_REQUEST, 0, reply, TIMEOUT_MILLIS)
        val current = describeMode(read, reply)
        val legacyReply = read in 1 until MODE_REPLY_LENGTH
        onDiagnostic(
            "USB mode query read=$read current=$current legacyReply=$legacyReply " +
                "configurations=${runCatching(describeConfigurations).getOrElse { "unreadable(${it.javaClass.simpleName})" }}",
        )

        var mode3: Attempts? = null
        if (legacyReply) {
            onDiagnostic("USB mode 4 refused with a legacy mode reply; trying mode 3 (CDC-NCM) experiment")
            mode3 = select(MODE_CDC_NCM, 1)
            // usbmuxd treats a non-zero reply byte as "staying in the current mode".
            if (mode3.transferred == SELECT_REPLY_LENGTH && mode3.reply == 0) {
                onDiagnostic("USB mode 3 accepted; waiting for the iPhone to re-enumerate")
                return Result.Accepted(MODE_CDC_NCM)
            }
        }
        return Result.Refused(
            buildString {
                append("CarPlay configuration request transferred ${mode4.transferred} of $SELECT_REPLY_LENGTH bytes ")
                append("(after ${mode4.count} attempts, ${mode4.outcome()}); USB mode=$current")
                mode3?.let {
                    append("; mode 3 transferred ${it.transferred}")
                    it.reply?.let { reply -> append(" reply=$reply") }
                    append(" (${it.outcome()})")
                }
            },
        )
    }

    private fun select(mode: Int, maxAttempts: Int): Attempts {
        val reply = ByteArray(SELECT_REPLY_LENGTH)
        var transferred = -1
        var slowest = 0L
        var count = 0
        for (attempt in 1..maxAttempts) {
            val started = elapsedMillis()
            transferred = transfer.transfer(SET_MODE_REQUEST, mode, reply, TIMEOUT_MILLIS)
            val elapsed = elapsedMillis() - started
            slowest = maxOf(slowest, elapsed)
            count = attempt
            onDiagnostic(
                "USB mode $mode request attempt=$attempt/$maxAttempts transferred=$transferred" +
                    (if (transferred == SELECT_REPLY_LENGTH) " reply=${reply[0].toInt() and 0xff}" else "") +
                    " elapsedMs=$elapsed",
            )
            if (transferred == SELECT_REPLY_LENGTH) break
            if (attempt < maxAttempts) {
                try {
                    sleep(RETRY_DELAY_MILLIS * attempt)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        val replyByte = if (transferred == SELECT_REPLY_LENGTH) reply[0].toInt() and 0xff else null
        return Attempts(transferred, replyByte, slowest, count)
    }

    companion object {
        const val GET_MODE_REQUEST = 0x45
        const val SET_MODE_REQUEST = 0x52
        const val MODE_CDC_NCM = 3
        const val MODE_USB_ETHERNET_CDC_NCM = 4
        const val TIMEOUT_MILLIS = 1_000
        private const val MODE_REPLY_LENGTH = 4
        private const val SELECT_REPLY_LENGTH = 1
        private const val MODE_4_ATTEMPTS = 3
        private const val RETRY_DELAY_MILLIS = 200L

        /** usbmuxd reads 3:3:3:0 in the initial mode and 5:3:3:0 once a mode is set. */
        internal fun describeMode(read: Int, reply: ByteArray): String {
            val bytes = reply.copyOf(read.coerceIn(0, reply.size)).joinToString(":") { (it.toInt() and 0xff).toString() }
            return when (read) {
                reply.size -> bytes
                in 1 until reply.size -> "$bytes (short:$read)"
                else -> "unreadable($read)"
            }
        }
    }
}
