package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun parse_recognizesNavigationAndRepeatCommands() {
        assertEquals(VoiceCommandParser.VoiceCommand.NextStep, VoiceCommandParser.parse("next step"))
        assertEquals(VoiceCommandParser.VoiceCommand.NextStep, VoiceCommandParser.parse("Continue"))
        assertEquals(VoiceCommandParser.VoiceCommand.PrevStep, VoiceCommandParser.parse("previous step"))
        assertEquals(VoiceCommandParser.VoiceCommand.PrevStep, VoiceCommandParser.parse("go back"))
        assertEquals(VoiceCommandParser.VoiceCommand.RepeatStep, VoiceCommandParser.parse("repeat that"))
        assertEquals(VoiceCommandParser.VoiceCommand.RepeatStep, VoiceCommandParser.parse("read step again"))
    }

    @Test
    fun parse_recognizesTimerCommandsAndValidatesRange() {
        assertEquals(VoiceCommandParser.VoiceCommand.StartTimer(5), VoiceCommandParser.parse("timer for 5 minutes"))
        assertEquals(VoiceCommandParser.VoiceCommand.StartTimer(10), VoiceCommandParser.parse("start timer 10"))
        assertEquals(VoiceCommandParser.VoiceCommand.None, VoiceCommandParser.parse("timer for 0 minutes"))
        assertEquals(VoiceCommandParser.VoiceCommand.None, VoiceCommandParser.parse("timer for 999 minutes"))
    }

    @Test
    fun parse_returnsNoneForUnrelatedOrBlankSpeech() {
        assertEquals(VoiceCommandParser.VoiceCommand.None, VoiceCommandParser.parse(""))
        assertEquals(VoiceCommandParser.VoiceCommand.None, VoiceCommandParser.parse("chop the onions finely"))
    }
}
