package uk.co.dnewsholme.rustrecipes

/**
 * Pure parser for Combustion Inc. MeatNet / probe UART alarm-silence signals and
 * ProbeStatus alarm state fields. Kept free of Android framework dependencies for
 * fast JVM unit testing.
 */
object CombustionAlarmSignalParser {

    const val PROBE_STATUS_CHAR_UUID = "00000101-caab-3792-3d44-97ae51c1407a"
    const val UART_TX_CHAR_UUID = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
    const val MSG_SILENCE_ALARMS = 0x0C
    const val MSG_PROBE_STATUS = 0x45

    private const val SYNC_0 = 0xCA
    private const val SYNC_1 = 0xFE
    private const val ALARM_SENSOR_ENTRIES = 22
    private const val ALARM_FLAG_ALARMING = 0x04

    data class ProbeAlarmSnapshot(
        val predictionMode: Int,
        val anyHighLowAlarming: Boolean?
    )

    /** CRC-16-CCITT (polynomial 0x1021, initial value 0xFFFF). */
    fun crc16Ccitt(data: ByteArray, offset: Int, length: Int): Int {
        var crc = 0xFFFF
        val end = (offset + length).coerceAtMost(data.size)
        for (i in offset until end) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }

    private fun readUInt16LE(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
    }

    /**
     * Returns true if [bytes] contains a valid CRC-checked MeatNet NodeSilenceAlarmsRequest (0x0C)
     * or direct Probe SilenceProbeAlarmsRequest (0x0C, 6-byte frame).
     */
    fun containsSilenceAlarmsFrame(bytes: ByteArray): Boolean {
        var pos = 0
        while (pos + 6 <= bytes.size) {
            if ((bytes[pos].toInt() and 0xFF) != SYNC_0 || (bytes[pos + 1].toInt() and 0xFF) != SYNC_1) {
                break
            }
            val typeRaw = bytes[pos + 4].toInt() and 0xFF
            val isResponse = (typeRaw and 0x80) != 0
            if (isResponse) {
                if (pos + 15 > bytes.size) break
                val payloadLen = bytes[pos + 14].toInt() and 0xFF
                if (pos + 15 + payloadLen > bytes.size) break
                pos += 15 + payloadLen
                continue
            }

            // Direct probe SilenceProbeAlarmsRequest: [CA, FE, crcLo, crcHi, 0x0C, 0x00]
            if (typeRaw == MSG_SILENCE_ALARMS && (bytes[pos + 5].toInt() and 0xFF) == 0) {
                val expectedCrc = readUInt16LE(bytes, pos + 2)
                if (crc16Ccitt(bytes, pos + 4, 2) == expectedCrc) {
                    return true
                }
            }

            if (pos + 10 > bytes.size) break
            val payloadLen = bytes[pos + 9].toInt() and 0xFF
            if (pos + 10 + payloadLen > bytes.size) break
            val expectedCrc = readUInt16LE(bytes, pos + 2)
            val actualCrc = crc16Ccitt(bytes, pos + 4, 6 + payloadLen)
            if (actualCrc != expectedCrc) break
            if (typeRaw == MSG_SILENCE_ALARMS && payloadLen >= 16) {
                return true
            }
            pos += 10 + payloadLen
        }
        return false
    }

    /**
     * Extracts prediction mode and (when payload is long enough) high/low alarm state
     * from either direct Probe Status (00000101) or MeatNet NodeProbeStatusRequest (0x45 on 6e400003).
     */
    fun extractProbeAlarmState(charUuid: String, bytes: ByteArray): ProbeAlarmSnapshot? {
        if (charUuid.equals(PROBE_STATUS_CHAR_UUID, ignoreCase = true)) {
            if (bytes.size < 30) return null
            val probeMode = bytes[21].toInt() and 0x03
            if (probeMode == 1) return null // Instant Read
            val predictionMode = (bytes[23].toInt() ushr 4) and 0x03
            val anyAlarming = if (bytes.size >= 94) {
                (0 until ALARM_SENSOR_ENTRIES).any { idx ->
                    (bytes[50 + idx * 2].toInt() and ALARM_FLAG_ALARMING) != 0
                }
            } else {
                null
            }
            return ProbeAlarmSnapshot(
                predictionMode = predictionMode,
                anyHighLowAlarming = anyAlarming
            )
        }

        if (charUuid.equals(UART_TX_CHAR_UUID, ignoreCase = true)) {
            var pos = 0
            while (pos + 10 <= bytes.size) {
                if ((bytes[pos].toInt() and 0xFF) != SYNC_0 || (bytes[pos + 1].toInt() and 0xFF) != SYNC_1) {
                    break
                }
                val typeRaw = bytes[pos + 4].toInt() and 0xFF
                val isResponse = (typeRaw and 0x80) != 0
                if (isResponse) {
                    if (pos + 15 > bytes.size) break
                    val payloadLen = bytes[pos + 14].toInt() and 0xFF
                    if (pos + 15 + payloadLen > bytes.size) break
                    pos += 15 + payloadLen
                    continue
                }
                val payloadLen = bytes[pos + 9].toInt() and 0xFF
                if (pos + 10 + payloadLen > bytes.size) break
                if (typeRaw == MSG_PROBE_STATUS && payloadLen >= 34) {
                    val s = pos + 10 + 4 // skip 4-byte LE probe serial
                    val probeMode = bytes[s + 21].toInt() and 0x03
                    if (probeMode != 1) {
                        val predictionMode = (bytes[s + 23].toInt() ushr 4) and 0x03
                        // MeatNet 0x45 inserts 1 hopCount byte at s+48 -> overheat s+49 -> prefs s+50 -> alarms s+51..s+94
                        val anyAlarming = if (payloadLen >= 99) {
                            (0 until ALARM_SENSOR_ENTRIES).any { idx ->
                                (bytes[s + 51 + idx * 2].toInt() and ALARM_FLAG_ALARMING) != 0
                            }
                        } else {
                            null
                        }
                        return ProbeAlarmSnapshot(
                            predictionMode = predictionMode,
                            anyHighLowAlarming = anyAlarming
                        )
                    }
                }
                pos += 10 + payloadLen
            }
        }

        return null
    }
}
