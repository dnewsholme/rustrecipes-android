package uk.co.dnewsholme.rustrecipes

/**
 * Pure selector for choosing the strongest Combustion / MeatNet BLE device (Probe, Repeater,
 * Display, Booster, etc.) when reconnecting after a dropped or stalled link.
 * Kept free of Android framework dependencies for fast JVM unit testing.
 */
object CombustionCandidateSelector {

    const val COMBUSTION_COMPANY_ID = 0x09C7
    const val PRODUCT_PROBE = 0x01
    const val PRODUCT_REPEATER = 0x02
    const val PRODUCT_GRILL_GAUGE = 0x03
    const val PRODUCT_DISPLAY = 0x04
    const val PRODUCT_BOOSTER = 0x05
    const val PRODUCT_ENGINE = 0x06
    const val MEATNET_TIE_BREAKER_DBM = 3

    data class Candidate(
        val address: String,
        val name: String,
        val deviceLabel: String,
        val rssi: Int,
        val isDirectProbe: Boolean,
        val isMeatNetNode: Boolean,
        val hasProbeData: Boolean,
        val probeSerial: String?
    )

    fun parseManufacturerData(
        address: String,
        deviceName: String?,
        rssi: Int,
        mfgBytes: ByteArray
    ): Candidate? {
        if (mfgBytes.isEmpty()) return null
        val productType = mfgBytes[0].toInt() and 0xFF
        val label = when (productType) {
            PRODUCT_PROBE -> "Probe"
            PRODUCT_REPEATER -> "Repeater"
            PRODUCT_GRILL_GAUGE -> "Grill Gauge"
            PRODUCT_DISPLAY -> "Display"
            PRODUCT_BOOSTER -> "Booster"
            PRODUCT_ENGINE -> "Engine"
            else -> return null
        }

        val isDirectProbe = productType == PRODUCT_PROBE
        val isMeatNetNode = productType == PRODUCT_DISPLAY ||
            productType == PRODUCT_BOOSTER ||
            productType == PRODUCT_REPEATER ||
            productType == PRODUCT_GRILL_GAUGE ||
            productType == PRODUCT_ENGINE
        val hasProbeData = productType == PRODUCT_PROBE || productType == PRODUCT_REPEATER

        val probeSerial = if (hasProbeData && mfgBytes.size >= 5) {
            val num = (mfgBytes[1].toLong() and 0xFFL) or
                ((mfgBytes[2].toLong() and 0xFFL) shl 8) or
                ((mfgBytes[3].toLong() and 0xFFL) shl 16) or
                ((mfgBytes[4].toLong() and 0xFFL) shl 24)
            String.format(java.util.Locale.US, "%08X", num)
        } else {
            null
        }

        val cleanName = deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: label
        return Candidate(
            address = address,
            name = cleanName,
            deviceLabel = label,
            rssi = rssi,
            isDirectProbe = isDirectProbe,
            isMeatNetNode = isMeatNetNode,
            hasProbeData = hasProbeData,
            probeSerial = probeSerial
        )
    }

    fun mergeCandidate(existing: Candidate?, incoming: Candidate): Candidate {
        if (existing == null) return incoming
        val smoothedRssi = (existing.rssi + incoming.rssi) / 2
        val preferredLabel = when {
            incoming.deviceLabel == "Booster" || incoming.deviceLabel == "Display" || incoming.deviceLabel == "Probe" ->
                incoming.deviceLabel
            else -> existing.deviceLabel
        }
        val preferredName = when {
            incoming.name.isNotBlank() && incoming.name != incoming.deviceLabel -> incoming.name
            existing.name.isNotBlank() && existing.name != existing.deviceLabel -> existing.name
            else -> preferredLabel
        }
        return Candidate(
            address = incoming.address,
            name = preferredName,
            deviceLabel = preferredLabel,
            rssi = smoothedRssi,
            isDirectProbe = existing.isDirectProbe || incoming.isDirectProbe,
            isMeatNetNode = existing.isMeatNetNode || incoming.isMeatNetNode,
            hasProbeData = existing.hasProbeData || incoming.hasProbeData,
            probeSerial = incoming.probeSerial ?: existing.probeSerial
        )
    }

    fun pickBest(
        candidates: Collection<Candidate>,
        targetProbeSerial: String? = null
    ): Candidate? {
        if (candidates.isEmpty()) return null
        val target = targetProbeSerial?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val serialPool = if (target != null) {
            val matching = candidates.filter { it.probeSerial.equals(target, ignoreCase = true) }
            if (matching.isNotEmpty()) {
                matching
            } else {
                candidates.filter { it.probeSerial == null || it.probeSerial.equals(target, ignoreCase = true) }
                    .ifEmpty { candidates }
            }
        } else {
            candidates
        }

        val pool = serialPool.filter { it.hasProbeData }.ifEmpty { serialPool }
        return pool.maxByOrNull { c ->
            c.rssi + if (c.isMeatNetNode && c.hasProbeData) MEATNET_TIE_BREAKER_DBM else 0
        }
    }
}
