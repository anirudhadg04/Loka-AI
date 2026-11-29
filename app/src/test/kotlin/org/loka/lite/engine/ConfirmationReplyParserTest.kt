package org.loka.lite.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import org.loka.lite.speech.AssistantLanguage

class ConfirmationReplyParserTest {
    @Test
    fun acceptsClearLocalizedYesAndNoReplies() {
        assertEquals(ConfirmationReply.CONFIRM, ConfirmationReplyParser.parse("Yes!"))
        assertEquals(ConfirmationReply.CONFIRM, ConfirmationReplyParser.parse("हां"))
        assertEquals(ConfirmationReply.CONFIRM, ConfirmationReplyParser.parse("ಹೌದು"))
        assertEquals(ConfirmationReply.CONFIRM, ConfirmationReplyParser.parse("ஆம்"))
        assertEquals(ConfirmationReply.CANCEL, ConfirmationReplyParser.parse("No, thanks."))
        assertEquals(ConfirmationReply.CANCEL, ConfirmationReplyParser.parse("don't delete"))
        assertEquals(ConfirmationReply.CANCEL, ConfirmationReplyParser.parse("ಬೇಡ"))
    }

    @Test
    fun doesNotTreatACommandOrAmbiguousPhraseAsApproval() {
        assertEquals(ConfirmationReply.UNKNOWN, ConfirmationReplyParser.parse("yes, clear all notes"))
        assertEquals(ConfirmationReply.UNKNOWN, ConfirmationReplyParser.parse("okay delete it"))
        assertEquals(ConfirmationReply.UNKNOWN, ConfirmationReplyParser.parse("I don't want to delete that"))
    }

    @Test
    fun confirmedDeleteReplyReportsOutcomeInsteadOfRepeatingThePrompt() {
        assertEquals(
            "Deleted 2 notes.",
            ResponseFormatter.deleteConfirmed(
                count = 2,
                isReminder = false,
                mix = LanguageMix.ENGLISH,
                assistantLanguage = AssistantLanguage.ENGLISH,
                mirrorMixedLanguage = false
            )
        )
        assertEquals(
            "No matching reminders found to delete.",
            ResponseFormatter.deleteConfirmed(
                count = 0,
                isReminder = true,
                mix = LanguageMix.ENGLISH,
                assistantLanguage = AssistantLanguage.ENGLISH,
                mirrorMixedLanguage = false
            )
        )
        assertEquals(
            "2 नोट हटा दिए।",
            ResponseFormatter.deleteConfirmed(
                count = 2,
                isReminder = false,
                mix = LanguageMix.ENGLISH,
                assistantLanguage = AssistantLanguage.HINDI,
                mirrorMixedLanguage = false
            )
        )
    }
}
