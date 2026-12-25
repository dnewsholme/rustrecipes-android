package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Test

class SharePayloadFormatterTest {

    @Test
    fun buildShareBody_combinesTextAndUrlWithoutDuplication() {
        assertEquals("", SharePayloadFormatter.buildShareBody("  ", ""))
        assertEquals("Bread\nFlour", SharePayloadFormatter.buildShareBody("Bread\nFlour", ""))
        assertEquals("https://recipes.example.com/r/1", SharePayloadFormatter.buildShareBody("", "https://recipes.example.com/r/1"))
        assertEquals(
            "Check this out\nhttps://recipes.example.com/r/1",
            SharePayloadFormatter.buildShareBody("Check this out", "https://recipes.example.com/r/1")
        )
        assertEquals(
            "See https://recipes.example.com/r/1",
            SharePayloadFormatter.buildShareBody("See https://recipes.example.com/r/1", "https://recipes.example.com/r/1")
        )
    }

    @Test
    fun buildChooserTitle_defaultsWhenBlank() {
        assertEquals("Share", SharePayloadFormatter.buildChooserTitle("   "))
        assertEquals("Share Recipe", SharePayloadFormatter.buildChooserTitle("Share Recipe"))
    }
}
