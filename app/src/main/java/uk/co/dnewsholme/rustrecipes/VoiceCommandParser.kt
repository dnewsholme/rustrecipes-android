package uk.co.dnewsholme.rustrecipes

/**
 * Pure JVM parser for hands-free Cook Mode voice commands.
 */
object VoiceCommandParser {
    sealed class VoiceCommand {
        data object NextStep : VoiceCommand()
        data object PrevStep : VoiceCommand()
        data object RepeatStep : VoiceCommand()
        data class StartTimer(val minutes: Int) : VoiceCommand()
        data object None : VoiceCommand()
    }

    private val TIMER_REGEX = Regex("""timer\s+(?:for\s+)?(\d+)\s*(?:min|mins|minute|minutes)?""")

    fun parse(rawTranscript: String): VoiceCommand {
        val text = rawTranscript.trim().lowercase()
        if (text.isEmpty()) return VoiceCommand.None

        val timerMatch = TIMER_REGEX.find(text)
        if (timerMatch != null) {
            val mins = timerMatch.groupValues[1].toIntOrNull()
            if (mins != null && mins in 1..720) {
                return VoiceCommand.StartTimer(mins)
            }
        }

        return when {
            text.contains("next") || text.contains("forward") || text.contains("continue") ->
                VoiceCommand.NextStep
            text.contains("previous") || text.contains("go back") || text.contains("back") ->
                VoiceCommand.PrevStep
            text.contains("repeat") || text.contains("read") || text.contains("say that again") || text.contains("again") ->
                VoiceCommand.RepeatStep
            else -> VoiceCommand.None
        }
    }
}
