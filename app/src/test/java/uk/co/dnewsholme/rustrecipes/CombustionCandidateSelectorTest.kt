package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CombustionCandidateSelectorTest {

    private fun mfg(productType: Int, serialHex: String? = null): ByteArray {
        val bytes = ByteArray(if (serialHex != null) 24 else 6)
        bytes[0] = (productType and 0xFF).toByte()
        if (serialHex != null) {
            val num = serialHex.toLong(16)
            bytes[1] = (num and 0xFFL).toByte()
            bytes[2] = ((num ushr 8) and 0xFFL).toByte()
            bytes[3] = ((num ushr 16) and 0xFFL).toByte()
            bytes[4] = ((num ushr 24) and 0xFFL).toByte()
        }
        return bytes
    }

    @Test
    fun prefersStrongerDisplayOrBoosterOverWeakerPreviousDevice() {
        val oldBooster = CombustionCandidateSelector.parseManufacturerData(
            address = "BB:BB:BB:BB:BB:01",
            deviceName = "Kitchen Booster",
            rssi = -85,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_REPEATER, "1000A717")
        )!!
        val nearDisplay = CombustionCandidateSelector.parseManufacturerData(
            address = "CC:CC:CC:CC:CC:02",
            deviceName = "Hall Display",
            rssi = -46,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_REPEATER, "1000A717")
        )!!

        val best = CombustionCandidateSelector.pickBest(listOf(oldBooster, nearDisplay), "1000A717")
        assertNotNull(best)
        assertEquals("CC:CC:CC:CC:CC:02", best!!.address)
    }

    @Test
    fun roamsToDirectProbeWhenMuchStrongerThanMeatNetNode() {
        val weakBooster = CombustionCandidateSelector.parseManufacturerData(
            address = "BB:BB:BB:BB:BB:01",
            deviceName = "Booster",
            rssi = -85,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_REPEATER, "1000A717")
        )!!
        val strongProbe = CombustionCandidateSelector.parseManufacturerData(
            address = "AA:AA:AA:AA:AA:02",
            deviceName = "Probe",
            rssi = -52,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_PROBE, "1000A717")
        )!!

        val best = CombustionCandidateSelector.pickBest(listOf(weakBooster, strongProbe), "1000A717")
        assertEquals("AA:AA:AA:AA:AA:02", best!!.address)
    }

    @Test
    fun appliesMeatNetTieBreakerAtComparableSignal() {
        val probe = CombustionCandidateSelector.parseManufacturerData(
            address = "AA:AA:AA:AA:AA:01",
            deviceName = "Probe",
            rssi = -60,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_PROBE, "1000A717")
        )!!
        val booster = CombustionCandidateSelector.parseManufacturerData(
            address = "BB:BB:BB:BB:BB:02",
            deviceName = "Booster",
            rssi = -62, // -62 + 3 = -59 > -60
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_REPEATER, "1000A717")
        )!!

        val best = CombustionCandidateSelector.pickBest(listOf(probe, booster), "1000A717")
        assertEquals("BB:BB:BB:BB:BB:02", best!!.address)
    }

    @Test
    fun filtersByTargetProbeSerialToAvoidJumpingToWrongProbe() {
        val targetProbe = CombustionCandidateSelector.parseManufacturerData(
            address = "AA:AA:AA:AA:AA:01",
            deviceName = "Target Probe",
            rssi = -70,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_PROBE, "1000A717")
        )!!
        val otherProbe = CombustionCandidateSelector.parseManufacturerData(
            address = "AA:AA:AA:AA:AA:09",
            deviceName = "Other Probe",
            rssi = -40,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_PROBE, "99999999")
        )!!

        val best = CombustionCandidateSelector.pickBest(listOf(targetProbe, otherProbe), "1000A717")
        assertEquals("AA:AA:AA:AA:AA:01", best!!.address)
    }

    @Test
    fun mergesRepeatedAdvertisementsAndSmoothsRssi() {
        val adv1 = CombustionCandidateSelector.parseManufacturerData(
            address = "BB:BB:BB:BB:BB:01",
            deviceName = "Booster",
            rssi = -80,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_BOOSTER)
        )!!
        val adv2 = CombustionCandidateSelector.parseManufacturerData(
            address = "BB:BB:BB:BB:BB:01",
            deviceName = "Repeater",
            rssi = -60,
            mfgBytes = mfg(CombustionCandidateSelector.PRODUCT_REPEATER, "1000A717")
        )!!

        val merged = CombustionCandidateSelector.mergeCandidate(adv1, adv2)
        assertEquals(-70, merged.rssi)
        assertEquals("Booster", merged.deviceLabel)
        assertEquals("1000A717", merged.probeSerial)
        assertEquals(true, merged.hasProbeData)
        assertEquals(true, merged.isMeatNetNode)
        assertNull(CombustionCandidateSelector.pickBest(emptyList()))
    }
}
