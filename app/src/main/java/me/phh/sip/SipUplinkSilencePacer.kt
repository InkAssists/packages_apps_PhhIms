//SPDX-License-Identifier: GPL-2.0
package me.phh.sip

import android.os.SystemProperties
import android.telephony.Rlog
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object SipUplinkSilencePacer {
    fun sendUntilCallStarted(
        logTag: String,
        callStarted: AtomicBoolean,
        callStopped: AtomicBoolean,
        callGeneration: AtomicInteger,
        generation: Int,
        nextSequenceNumber: () -> Int,
        nextTimestamp: () -> Int,
        totalPacketsSent: () -> Int,
        sendPacket: (sequenceNumber: Int, timestamp: Int) -> Boolean,
        cleanupOnExit: () -> Unit,
    ): Boolean {
        val allowEarlyRtpFailure = SystemProperties.get("ro.product.system.name") == "lineage_m32dd"
        var earlyRtpFailed = false
        while (true) {
            if (callStopped.get() || callGeneration.get() != generation) {
                Rlog.d(
                    logTag,
                    "Silence loop exiting early: callStopped=${callStopped.get()}, " +
                        "genMismatch=${callGeneration.get() != generation}"
                )
                cleanupOnExit()
                return false
            }
            if (callStarted.get()) break

            Thread.sleep(20)
            if (callStopped.get() || callGeneration.get() != generation || callStarted.get()) continue
            if (earlyRtpFailed) continue

            val sequenceNumber = nextSequenceNumber()
            val timestamp = nextTimestamp()

            try {
                if (!sendPacket(sequenceNumber, timestamp)) {
                    throw IOException("RTP send failed")
                }
            } catch (e: Exception) {
                if (allowEarlyRtpFailure) {
                    // Early media is optional. Keep waiting for answer or teardown, without retrying the failed send.
                    Rlog.w(logTag, "m32dd: early RTP send failed; waiting for call start without silence RTP", e)
                    earlyRtpFailed = true
                    continue
                }
                Rlog.w(logTag, "Silence RTP send failed, stopping encode thread: ${e.message}", e)
                cleanupOnExit()
                return false
            }
        }

        Rlog.d(logTag, "Silence loop exited after ${totalPacketsSent()} packets, starting real encoding")
        return true
    }
}
