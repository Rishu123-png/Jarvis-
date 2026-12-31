package com.jarvis.assistant.automation

/**
 * Who is calling, reduced to what the screening decision actually needs.
 *
 * Pure data on purpose: the app-side screening service fills this in from the phone
 * (number, contact lookup, starred flag) and [CallPolicy] — which lives here in the
 * engine, with the rest of the rules — decides. That split is what makes the decision
 * provable on a JVM instead of only observable on a ringing phone.
 *
 * [spamScore] is 0..100 (0 = certainly human, 100 = certainly junk), computed by
 * [CallPolicy.spamScore] or supplied by a caller-id source. It is a hint, never a
 * verdict on its own: a contact is never rejected for score alone.
 */
data class CallerInfo(
    /** Normalised digits as dialled; empty when the network withholds the number. */
    val number: String = "",
    /** Contact display name, when the number belongs to the address book. */
    val displayName: String = "",
    val isContact: Boolean = false,
    /** Starred/favourite contacts bypass every rule — family is never machine-handled. */
    val isStarred: Boolean = false,
    /** Emergency numbers (112 and friends) always bypass, unconditionally. */
    val isEmergency: Boolean = false,
    val spamScore: Int = 0,
)

/** What should happen to a ringing call. Ordered by how final it is. */
enum class CallDecisionKind {
    /** Let it ring normally. JARVIS stays out of the way. */
    BYPASS_RING,

    /** Cut it silently: junk. No ring, no missed-call nag. */
    REJECT_SPAM,

    /** Ring normally, but JARVIS says who it is and the call is logged. */
    ANNOUNCE_AND_RING,

    /** Reject, then text the caller the decline message (or draft it for one tap). */
    DECLINE_WITH_MESSAGE,

    /**
     * JARVIS answers and talks. Reserved for the talk tier (Phase 3): the policy can
     * already reach this verdict so the shape is pinned by tests, but the screening
     * service maps it to [ANNOUNCE_AND_RING] until the audio path ships.
     */
    TAKE_MESSAGE,
}

/** One screening verdict, with the words JARVIS would say attached where they belong. */
data class CallDecision(
    val kind: CallDecisionKind,
    /** Short machine-readable reason, for the log and the dashboard counts. */
    val reason: String,
    /** Spoken announcement text ("Rahul Sharma is calling (contact)"). */
    val announceText: String = "",
    /** Text sent/drafted to the caller when declining. */
    val declineText: String = "",
)

/**
 * The call-secretary rules, as one pure function.
 *
 * Deliberately boring and ordered: emergency first, then the operator's own switch,
 * then the family bypass, then spam, then focus hours, then the default. Every branch
 * is pinned by `CallPolicyTest` — a screening mistake here is a phone call answered
 * wrongly in front of a human, so the rules get boring on purpose.
 */
object CallPolicy {

    /** Default decline text. Discloses the machine in the first sentence, always. */
    const val DEFAULT_DECLINE_TEXT =
        "Namaste, main JARVIS hoon — is number ke assistant. Abhi available nahi hain; " +
            "aapka message main unhe pahuncha dunga."

    /** Talk tiers: 0 = secretary off, 1 = screening only, 2 = answer and talk (Phase 3). */
    const val TIER_SCREEN = 1
    const val TIER_TALK = 2

    /** At or above this, an unknown caller is treated as junk. */
    const val SPAM_REJECT_SCORE = 50

    fun decide(
        caller: CallerInfo,
        secretaryEnabled: Boolean,
        focusWindowActive: Boolean = false,
        talkTier: Int = TIER_SCREEN,
    ): CallDecision {
        // Emergency numbers are never machine-handled, whatever every other flag says.
        if (caller.isEmergency) {
            return CallDecision(CallDecisionKind.BYPASS_RING, "emergency number")
        }
        if (!secretaryEnabled) {
            return CallDecision(CallDecisionKind.BYPASS_RING, "secretary off")
        }
        // Starred contacts (family) always ring through to the human.
        if (caller.isStarred) {
            return CallDecision(CallDecisionKind.BYPASS_RING, "starred contact")
        }
        val score = caller.spamScore.coerceIn(0, 100)
        if (!caller.isContact && score >= SPAM_REJECT_SCORE) {
            return CallDecision(CallDecisionKind.REJECT_SPAM, "spam score $score")
        }
        if (focusWindowActive) {
            // Focus hours: contacts still reach the human (announced), strangers get the
            // decline text. Talking on the operator's behalf is reserved for the talk
            // tier — and even then only for people already in the address book.
            return if (caller.isContact) {
                if (talkTier >= TIER_TALK) {
                    CallDecision(
                        CallDecisionKind.TAKE_MESSAGE,
                        "contact during focus, talk tier",
                        announceText = describe(caller),
                    )
                } else {
                    CallDecision(
                        CallDecisionKind.ANNOUNCE_AND_RING,
                        "contact during focus",
                        announceText = describe(caller),
                    )
                }
            } else {
                CallDecision(
                    CallDecisionKind.DECLINE_WITH_MESSAGE,
                    "unknown caller during focus",
                    announceText = describe(caller),
                    declineText = DEFAULT_DECLINE_TEXT,
                )
            }
        }
        return CallDecision(
            CallDecisionKind.ANNOUNCE_AND_RING,
            "default screening",
            announceText = describe(caller),
        )
    }

    /** One plain sentence naming the caller — what the announcement actually speaks. */
    fun describe(caller: CallerInfo): String {
        val who = when {
            caller.displayName.isNotBlank() -> caller.displayName
            caller.number.isNotBlank() -> caller.number
            else -> "Unknown number"
        }
        val kind = when {
            caller.isStarred -> "starred contact"
            caller.isContact -> "contact"
            caller.number.isBlank() -> "withheld number"
            else -> "unknown number"
        }
        return "$who is calling ($kind)"
    }

    /**
     * A small, honest spam heuristic — pattern and frequency only, no crowd database.
     *
     * Contacts are always 0 (the address book is the operator's own verdict). A withheld
     * number starts suspicious; the same unknown number calling again and again inside a
     * short window crosses the reject line. This is a floor, not a spam oracle: a real
     * caller-id source can overwrite it with [CallerInfo.spamScore] directly.
     */
    fun spamScore(number: String, isContact: Boolean, recentCalls: Int): Int {
        if (isContact) return 0
        val digits = number.filter { it.isDigit() }
        var score = 30
        if (digits.isEmpty()) score += 40 // withheld numbers earn no benefit of the doubt
        score += when {
            recentCalls >= 5 -> 55
            recentCalls >= 3 -> 30
            recentCalls >= 2 -> 10
            else -> 0
        }
        return score.coerceIn(0, 100)
    }
}
