package com.jarvis.assistant.data

import android.util.Log
import com.jarvis.assistant.BuildConfig

/**
 * The one place failures are allowed to go quiet.
 *
 * Most of JARVIS is written to swallow: a memory that cannot be written must never break the
 * reply the operator is waiting for, and that instinct is right. But swallowed silently, a
 * failure is undiagnosable — there is no log anywhere, so "it stopped working" has no evidence
 * attached. This sink keeps the behaviour and removes the blindness:
 *
 *  - in debug builds, every [warn] also goes to logcat under a `jarvis.` tag;
 *  - in every build, the last [MAX_EVENTS] failures are kept in memory (tag, message, time —
 *    never payloads, never anything the operator said) so a future diagnostics surface can show
 *    *that* something failed, and roughly when, without a log file of private data existing.
 *
 * Call sites stay exactly as forgiving as they were; they just stop being silent about it.
 */
object JarvisLog {

    private const val MAX_EVENTS = 50

    data class Event(val at: Long, val tag: String, val detail: String)

    private val events = ArrayDeque<Event>()

    /** Records a swallowed failure. Cheap enough to call from catch blocks; never throws. */
    fun warn(tag: String, detail: String, failure: Throwable? = null) {
        try {
            val line = if (failure != null) {
                "$detail (${failure.javaClass.simpleName}: ${failure.message?.take(120).orEmpty()})"
            } else {
                detail
            }
            synchronized(events) {
                events.addLast(Event(System.currentTimeMillis(), tag, line.take(240)))
                while (events.size > MAX_EVENTS) events.removeFirst()
            }
            if (BuildConfig.DEBUG) {
                Log.w("jarvis.$tag", line, failure)
            }
        } catch (t: Throwable) {
            // Logging must never become the failure it was reporting.
        }
    }

    /** The most recent swallowed failures, newest last. For diagnostics; never persisted. */
    fun recent(): List<Event> = synchronized(events) { events.toList() }

    /** For tests and for a future "clear diagnostics" control. */
    fun clear() = synchronized(events) { events.clear() }
}
