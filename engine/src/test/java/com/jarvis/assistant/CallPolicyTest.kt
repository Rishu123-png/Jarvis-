package com.jarvis.assistant

import com.jarvis.assistant.automation.ActionType
import com.jarvis.assistant.automation.CallDecisionKind
import com.jarvis.assistant.automation.CallPolicy
import com.jarvis.assistant.automation.CallerInfo
import com.jarvis.assistant.automation.ConditionType
import com.jarvis.assistant.automation.TriggerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The call-secretary rules, pinned down where a mistake is impossible to undo:
 * a wrong verdict here is a real phone call answered wrongly in front of a human.
 */
class CallPolicyTest {

    private fun contact(
        name: String = "Rahul Sharma",
        number: String = "9811048210",
        starred: Boolean = false,
    ) = CallerInfo(
        number = number,
        displayName = name,
        isContact = true,
        isStarred = starred,
    )

    private fun unknown(number: String = "9000011122", score: Int = 10) = CallerInfo(
        number = number,
        isContact = false,
        spamScore = score,
    )

    @Test
    fun emergencyAlwaysBypasses() {
        val caller = CallerInfo(number = "112", isEmergency = true, spamScore = 100)
        val decision = CallPolicy.decide(caller, secretaryEnabled = true, focusWindowActive = true)
        assertEquals(CallDecisionKind.BYPASS_RING, decision.kind)
    }

    @Test
    fun secretaryOffBypassesEverything() {
        val decision = CallPolicy.decide(unknown(score = 99), secretaryEnabled = false)
        assertEquals(CallDecisionKind.BYPASS_RING, decision.kind)
        assertEquals("secretary off", decision.reason)
    }

    @Test
    fun starredFamilyAlwaysBypasses() {
        val decision = CallPolicy.decide(
            contact(starred = true),
            secretaryEnabled = true,
            focusWindowActive = true,
            talkTier = CallPolicy.TIER_TALK,
        )
        assertEquals(CallDecisionKind.BYPASS_RING, decision.kind)
    }

    @Test
    fun withheldUnknownIsRejectedAsSpam() {
        val caller = CallerInfo(number = "", isContact = false, spamScore = 70)
        val decision = CallPolicy.decide(caller, secretaryEnabled = true)
        assertEquals(CallDecisionKind.REJECT_SPAM, decision.kind)
        assertTrue(decision.reason.contains("spam"))
    }

    @Test
    fun likelySpamUnknownIsRejected() {
        val decision = CallPolicy.decide(unknown(score = 55), secretaryEnabled = true)
        assertEquals(CallDecisionKind.REJECT_SPAM, decision.kind)
    }

    @Test
    fun cleanUnknownRingsWithAnnouncement() {
        val decision = CallPolicy.decide(unknown(score = 10), secretaryEnabled = true)
        assertEquals(CallDecisionKind.ANNOUNCE_AND_RING, decision.kind)
        assertTrue(decision.announceText.contains("9000011122"))
    }

    @Test
    fun contactAnnouncementUsesTheName() {
        val decision = CallPolicy.decide(contact(), secretaryEnabled = true)
        assertEquals(CallDecisionKind.ANNOUNCE_AND_RING, decision.kind)
        assertTrue(decision.announceText.startsWith("Rahul Sharma"))
    }

    @Test
    fun contactDuringFocusStillRingsAtScreenTier() {
        val decision = CallPolicy.decide(contact(), secretaryEnabled = true, focusWindowActive = true)
        assertEquals(CallDecisionKind.ANNOUNCE_AND_RING, decision.kind)
    }

    @Test
    fun unknownDuringFocusIsDeclinedWithMessage() {
        val decision = CallPolicy.decide(unknown(score = 10), secretaryEnabled = true, focusWindowActive = true)
        assertEquals(CallDecisionKind.DECLINE_WITH_MESSAGE, decision.kind)
        assertEquals(CallPolicy.DEFAULT_DECLINE_TEXT, decision.declineText)
    }

    @Test
    fun talkTierLetsJarvisTakeContactCallsInFocus() {
        val decision = CallPolicy.decide(
            contact(),
            secretaryEnabled = true,
            focusWindowActive = true,
            talkTier = CallPolicy.TIER_TALK,
        )
        assertEquals(CallDecisionKind.TAKE_MESSAGE, decision.kind)
    }

    @Test
    fun talkTierNeverTakesUnknownCallers() {
        val decision = CallPolicy.decide(
            unknown(score = 10),
            secretaryEnabled = true,
            focusWindowActive = true,
            talkTier = CallPolicy.TIER_TALK,
        )
        assertEquals(CallDecisionKind.DECLINE_WITH_MESSAGE, decision.kind)
    }

    @Test
    fun talkTierRespectsTheMasterSwitch() {
        val decision = CallPolicy.decide(
            contact(),
            secretaryEnabled = false,
            focusWindowActive = true,
            talkTier = CallPolicy.TIER_TALK,
        )
        assertEquals(CallDecisionKind.BYPASS_RING, decision.kind)
    }

    @Test
    fun describePrefersNameThenNumberThenUnknown() {
        assertTrue(CallPolicy.describe(contact()).startsWith("Rahul Sharma"))
        assertTrue(CallPolicy.describe(unknown()).startsWith("9000011122"))
        assertTrue(CallPolicy.describe(CallerInfo()).startsWith("Unknown number"))
    }

    @Test
    fun spamScoreIsZeroForContacts() {
        assertEquals(0, CallPolicy.spamScore("9811048210", isContact = true, recentCalls = 12))
    }

    @Test
    fun spamScoreIsHighForWithheldNumbers() {
        val score = CallPolicy.spamScore("", isContact = false, recentCalls = 0)
        assertTrue(score >= CallPolicy.SPAM_REJECT_SCORE)
    }

    @Test
    fun spamScoreCrossesTheLineForRepeatCallers() {
        val score = CallPolicy.spamScore("9000011122", isContact = false, recentCalls = 3)
        assertTrue(score >= CallPolicy.SPAM_REJECT_SCORE)
    }

    @Test
    fun spamScoreStaysLowForAOneOffUnknown() {
        val score = CallPolicy.spamScore("9000011122", isContact = false, recentCalls = 1)
        assertTrue(score < CallPolicy.SPAM_REJECT_SCORE)
    }

    @Test
    fun callCatalogAdditionsResolve() {
        assertEquals(TriggerKind.INCOMING_CALL, TriggerKind.fromId("incoming_call"))
        assertEquals(ConditionType.CALLER_KIND, ConditionType.fromId("caller_kind"))
        assertEquals(ConditionType.CALLER_MATCHES, ConditionType.fromId("caller_is"))
        assertTrue(ConditionType.CALLER_KIND.needsValue)
        assertTrue(ConditionType.CALLER_MATCHES.needsValue)
        assertEquals(ActionType.ANNOUNCE_CALLER, ActionType.fromId("announce_caller"))
        assertEquals(ActionType.DECLINE_CALL, ActionType.fromId("decline_call"))
        assertEquals(ActionType.DECLINE_WITH_MESSAGE, ActionType.fromId("decline_sms"))
        assertTrue(TriggerKind.INCOMING_CALL.isCall)
    }
}
