package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SharedImageScalerTest {

    @Test
    fun computeSampleSize_scalesDownOversizedImagesByPowersOfTwo() {
        assertEquals(1, SharedImageScaler.computeSampleSize(800, 600, 1600))
        assertEquals(1, SharedImageScaler.computeSampleSize(1600, 1200, 1600))
        assertEquals(2, SharedImageScaler.computeSampleSize(3200, 2400, 1600))
        assertEquals(4, SharedImageScaler.computeSampleSize(6000, 4000, 1600))
        assertEquals(1, SharedImageScaler.computeSampleSize(0, 0, 1600))
    }

    @Test
    fun prepareForBridge_returnsSmallPayloadUnchanged() {
        val raw = byteArrayOf(1, 2, 3, 4)
        val (out, mime) = SharedImageScaler.prepareForBridge(raw, "image/png")
        assertSame(raw, out)
        assertEquals("image/png", mime)
    }

    @Test
    fun prepareForBridge_fallsBackGracefullyOnNonImageLargeBytes() {
        val raw = ByteArray(SharedImageScaler.MAX_RAW_BYTES + 10) { 0x42 }
        val (out, mime) = SharedImageScaler.prepareForBridge(raw, "image/jpeg")
        assertSame(raw, out)
        assertEquals("image/jpeg", mime)
    }
}
