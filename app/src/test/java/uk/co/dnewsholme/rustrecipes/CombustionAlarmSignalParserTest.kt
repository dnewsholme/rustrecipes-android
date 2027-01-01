package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CombustionAlarmSignalParserTest {

    private fun buildNodeRequest(msgType: Int, payload: ByteArray, reqId: Int = 0x12345678): ByteArray {
        val body = ByteArray(6 + payload.size)
        body[0] = (msgType and 0xFF).toByte()
        body[1] = (reqId and 0xFF).toByte()
        body[2] = ((reqId ushr 8) and 0xFF).toByte()
        body[3] = ((reqId ushr 16) and 0xFF).toByte()
        body[4] = ((reqId ushr 24) and 0xFF).toByte()
        body[5] = (payload.size and 0xFF).toByte()
        System.arraycopy(payload, 0, body, 6, payload.size)

        val crc = CombustionAlarmSignalParser.crc16Ccitt(body, 0, body.size)
        val frame = ByteArray(4 + body.size)
        frame[0] = 0xCA.toByte()
        frame[1] = 0xFE.toByte()
        frame[2] = (crc and 0xFF).toByte()
        frame[3] = ((crc ushr 8) and 0xFF).toByte()
        System.arraycopy(body, 0, frame, 4, body.size)
        return frame
    }

    private fun buildDirectSilenceProbeAlarms(): ByteArray {
        val body = byteArrayOf(0x0C, 0x00)
        val crc = CombustionAlarmSignalParser.crc16Ccitt(body, 0, body.size)
        return byteArrayOf(
            0xCA.toByte(),
            0xFE.toByte(),
            (crc and 0xFF).toByte(),
            ((crc ushr 8) and 0xFF).toByte(),
            body[0],
            body[1]
        )
    }

    @Test
    fun detectsGlobalAndTargetedMeatNetSilenceAlarms() {
        val globalPayload = ByteArray(16).apply {
            this[0] = 1 // global = true
            this[1] = 0 // product type unknown
        }
        assertTrue(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(buildNodeRequest(0x0C, globalPayload)))

        val targetedPayload = ByteArray(16).apply {
            this[0] = 0 // global = false
            this[1] = 1 // PROBE
            this[2] = 0x17
            this[3] = 0xA7.toByte()
            this[4] = 0x00
            this[5] = 0x10
        }
        assertTrue(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(buildNodeRequest(0x0C, targetedPayload)))
    }

    @Test
    fun detectsConcatenatedProbeStatusAndSilenceAlarms() {
        val statusFrame = buildNodeRequest(0x45, ByteArray(34))
        val silenceFrame = buildNodeRequest(0x0C, ByteArray(16).apply { this[0] = 1 })
        val combined = statusFrame + silenceFrame
        assertTrue(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(combined))
    }

    @Test
    fun detectsDirectProbeSilenceFrame() {
        assertTrue(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(buildDirectSilenceProbeAlarms()))
    }

    @Test
    fun rejectsBadCrcUnrelatedAndTruncatedFrames() {
        val valid = buildNodeRequest(0x0C, ByteArray(16).apply { this[0] = 1 })
        val badCrc = valid.copyOf().apply { this[2] = (this[2].toInt() xor 0xFF).toByte() }
        assertFalse(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(badCrc))

        val statusOnly = buildNodeRequest(0x45, ByteArray(34))
        assertFalse(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(statusOnly))

        val truncated = valid.copyOf(12)
        assertFalse(CombustionAlarmSignalParser.containsSilenceAlarmsFrame(truncated))
    }

    @Test
    fun extractsProbeAlarmStateFromDirectAndMeatNetPayloads() {
        val direct = ByteArray(94)
        direct[21] = 0x00 // normal mode
        direct[23] = (2 shl 4).toByte() // prediction mode = 2 (Removal & Resting)
        direct[50] = 0x07 // set | tripped | alarming
        val directSnap = CombustionAlarmSignalParser.extractProbeAlarmState(
            CombustionAlarmSignalParser.PROBE_STATUS_CHAR_UUID,
            direct
        )
        assertNotNull(directSnap)
        assertEquals(2, directSnap!!.predictionMode)
        assertEquals(true, directSnap.anyHighLowAlarming)

        direct[50] = 0x03 // set | tripped (alarm silenced)
        direct[23] = 0x00 // prediction mode = 0
        val directCleared = CombustionAlarmSignalParser.extractProbeAlarmState(
            CombustionAlarmSignalParser.PROBE_STATUS_CHAR_UUID,
            direct
        )
        assertNotNull(directCleared)
        assertEquals(0, directCleared!!.predictionMode)
        assertEquals(false, directCleared.anyHighLowAlarming)

        // Instant Read returns null
        direct[21] = 0x01
        assertNull(
            CombustionAlarmSignalParser.extractProbeAlarmState(
                CombustionAlarmSignalParser.PROBE_STATUS_CHAR_UUID,
                direct
            )
        )

        // MeatNet 0x45 payload (4 serial + 51 header/foodsafe/hop/overheat/prefs + 44 alarms = 99 bytes)
        val meatNetPayload = ByteArray(99)
        meatNetPayload[4 + 21] = 0x00
        meatNetPayload[4 + 23] = (1 shl 4).toByte()
        meatNetPayload[4 + 51] = 0x04 // alarming
        val meatNetFrame = buildNodeRequest(0x45, meatNetPayload)
        val meatNetSnap = CombustionAlarmSignalParser.extractProbeAlarmState(
            CombustionAlarmSignalParser.UART_TX_CHAR_UUID,
            meatNetFrame
        )
        assertNotNull(meatNetSnap)
        assertEquals(1, meatNetSnap!!.predictionMode)
        assertEquals(true, meatNetSnap.anyHighLowAlarming)
    }
}
