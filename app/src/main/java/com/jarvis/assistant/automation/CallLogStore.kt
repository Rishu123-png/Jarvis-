package com.jarvis.assistant.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * One screened call, exactly as the secretary recorded it.
 *
 * [decision] is the [CallDecisionKind] name; [reason] is the policy's own words for why, so
 * the notebook can always answer "why did it do that?" after the fact.
 */
data class CallSummary(
    val at: Long,
    val number: String,
    val name: String,
    val kind: String,
    val decision: String,
    val reason: String,
)

/** The decision in words a person would say — the notebook never shows enum names. */
fun CallSummary.decisionLabel(): String = when (decision) {
    "BYPASS_RING" -> "rung through"
    "ANNOUNCE_AND_RING" -> "rung · announced"
    "REJECT_SPAM" -> "rejected · spam"
    "DECLINE_WITH_MESSAGE" -> "declined · texted back"
    "TAKE_MESSAGE" -> "answered by JARVIS"
    else -> decision.lowercase()
}

/**
 * The secretary's notebook: every screened call, newest first, capped.
 *
 * One small JSON array in its own preferences file. Corruption reads as an empty notebook
 * rather than a crash — losing the log must never lose the phone's ability to ring. The
 * spam heuristic counts repeat callers from here, so these entries are evidence, not vanity.
 * Nothing here leaves the device; there is no cloud copy of who called you.
 */
object CallLogStore {

    private const val FILE = "call_log"
    private const val KEY = "entries"
    private const val MAX_ENTRIES = 60

    fun append(context: Context, summary: CallSummary) {
        try {
            val array = readArray(context)
            array.put(
                JSONObject()
                    .put("t", summary.at)
                    .put("n", summary.number)
                    .put("name", summary.name)
                    .put("k", summary.kind)
                    .put("d", summary.decision)
                    .put("r", summary.reason),
            )
            while (array.length() > MAX_ENTRIES) array.remove(0)
            prefs(context).edit().putString(KEY, array.toString()).apply()
        } catch (t: Throwable) {
            // A notebook that fails to write must never fail the call screening around it.
        }
    }

    /** Newest first. */
    fun load(context: Context): List<CallSummary> {
        val array = readArray(context)
        val out = ArrayList<CallSummary>(array.length())
        for (i in array.length() - 1 downTo 0) {
            val obj = array.optJSONObject(i) ?: continue
            out.add(
                CallSummary(
                    at = obj.optLong("t", 0L),
                    number = obj.optString("n", ""),
                    name = obj.optString("name", ""),
                    kind = obj.optString("k", "unknown"),
                    decision = obj.optString("d", ""),
                    reason = obj.optString("r", ""),
                ),
            )
        }
        return out
    }

    fun last(context: Context): CallSummary? = load(context).firstOrNull()

    /** How often this number has called inside [withinMs] — the repeat-caller evidence. */
    fun recentCount(
        context: Context,
        number: String,
        withinMs: Long,
        now: Long = System.currentTimeMillis(),
    ): Int {
        val digits = number.filter { it.isDigit() }
        if (digits.isEmpty()) return 0
        val from = now - withinMs
        return load(context).count { entry ->
            entry.at >= from && entry.number.filter { c -> c.isDigit() } == digits
        }
    }

    private fun readArray(context: Context): JSONArray {
        val raw = prefs(context).getString(KEY, null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (t: Throwable) {
            JSONArray()
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
