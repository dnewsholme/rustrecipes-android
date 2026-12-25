package uk.co.dnewsholme.rustrecipes

/**
 * Pure helper formatting outbound native Android Sharesheet payloads.
 */
object SharePayloadFormatter {
    fun buildShareBody(text: String, url: String): String {
        val cleanText = text.trim()
        val cleanUrl = url.trim()
        return when {
            cleanText.isEmpty() && cleanUrl.isEmpty() -> ""
            cleanUrl.isEmpty() -> cleanText
            cleanText.isEmpty() -> cleanUrl
            cleanText.contains(cleanUrl) -> cleanText
            else -> "$cleanText\n$cleanUrl"
        }
    }

    fun buildChooserTitle(title: String): String = title.trim().ifBlank { "Share" }
}
