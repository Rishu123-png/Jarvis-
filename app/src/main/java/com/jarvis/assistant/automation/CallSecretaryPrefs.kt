package com.jarvis.assistant.automation

import android.content.Context
import java.time.LocalTime

/**
 * Call-secretary settings, in one small preferences file.
 *
 * The master switch defaults to **off**: nothing screens, nothing is logged, and the phone
 * behaves exactly as it did before JARVIS was installed, until the operator turns it on and
 * makes JARVIS the screening app in system settings. Both acts are the operator's.
 */
object CallSecretaryPrefs {

    private const val FILE = "call_secretary"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BLOCK_SPAM = "block_spam"
    private const val KEY_FOCUS = "focus_enabled"
    private const val KEY_FOCUS_WINDOW = "focus_window"
    private const val KEY_DECLINE_TEXT = "decline_text"

    /** The default focus hours: the night, when a stranger's call is most likely junk. */
    const val DEFAULT_FOCUS_WINDOW = "23:00-07:00"

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** When false, likely-spam scores never reject — JARVIS still announces and logs. */
    fun blockSpam(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLOCK_SPAM, true)

    fun setBlockSpam(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLOCK_SPAM, value).apply()
    }

    fun focusEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FOCUS, false)

    fun setFocusEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_FOCUS, value).apply()
    }

    fun focusWindow(context: Context): String =
        prefs(context).getString(KEY_FOCUS_WINDOW, DEFAULT_FOCUS_WINDOW)
            ?: DEFAULT_FOCUS_WINDOW

    fun setFocusWindow(context: Context, value: String) {
        prefs(context).edit().putString(KEY_FOCUS_WINDOW, value).apply()
    }

    fun declineText(context: Context): String =
        prefs(context).getString(KEY_DECLINE_TEXT, CallPolicy.DEFAULT_DECLINE_TEXT)
            ?: CallPolicy.DEFAULT_DECLINE_TEXT

    fun setDeclineText(context: Context, value: String) {
        prefs(context).edit().putString(KEY_DECLINE_TEXT, value).apply()
    }

    /**
     * True when focus hours are switched on and [now] sits inside the window.
     *
     * The window is parsed by the same [ConditionEvaluator.parseWindow] the TIME_WINDOW
     * condition uses, so "23:00-07:00" means one thing everywhere in the app. An unreadable
     * window is not focus — when in doubt, let the phone ring.
     */
    fun focusActive(context: Context, now: LocalTime = LocalTime.now()): Boolean {
        if (!focusEnabled(context)) return false
        val window = ConditionEvaluator.parseWindow(focusWindow(context)) ?: return false
        val (from, to) = window
        return if (from <= to) {
            !now.isBefore(from) && !now.isAfter(to)
        } else {
            !now.isBefore(from) || !now.isAfter(to)
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
