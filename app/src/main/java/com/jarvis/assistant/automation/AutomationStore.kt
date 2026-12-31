package com.jarvis.assistant.automation

import android.content.Context
import com.jarvis.assistant.data.JarvisLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One historical run, kept so the operator can see what fired and what it did. */
data class RunRecord(
    val id: String,
    val workflowId: String,
    val workflowName: String,
    val at: Long,
    val succeeded: Int,
    val failed: Int,
    val skipped: Int,
    val stopped: Boolean,
    val triggerLabel: String,
) {
    val ok: Boolean get() = failed == 0 && !stopped

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("workflowId", workflowId)
        put("workflowName", workflowName)
        put("at", at)
        put("succeeded", succeeded)
        put("failed", failed)
        put("skipped", skipped)
        put("stopped", stopped)
        put("triggerLabel", triggerLabel)
    }

    companion object {
        fun fromJson(obj: JSONObject): RunRecord? {
            val id = obj.optString("id").ifBlank { return null }
            return RunRecord(
                id = id,
                workflowId = obj.optString("workflowId"),
                workflowName = obj.optString("workflowName", "Routine"),
                at = obj.optLong("at"),
                succeeded = obj.optInt("succeeded"),
                failed = obj.optInt("failed"),
                skipped = obj.optInt("skipped"),
                stopped = obj.optBoolean("stopped"),
                triggerLabel = obj.optString("triggerLabel", "Manual"),
            )
        }
    }
}

/**
 * Persistence for routines and run history.
 *
 * Stored as JSON in SharedPreferences: routines are small, and pulling in a database or a
 * serialization plugin for a handful of records is not worth the dependency.
 *
 * The stored blob carries a schema number. Version 1 (a flat list of steps, no triggers) is
 * migrated on read rather than discarded, so an update can never wipe routines the operator built.
 */
object AutomationStore {

    private const val PREFS = "jarvis_automation"
    private const val KEY_ROUTINES = "routines"
    private const val KEY_SCHEMA = "schema"
    private const val KEY_SEEDED = "seeded_v1"
    private const val KEY_CALL_PRESETS = "call_presets_v1"

    /** Presets that arrived after the first seed, added to older installs exactly once. */
    private val CALL_PRESET_IDS = setOf("preset-call-unknown", "preset-call-family")
    private const val KEY_HISTORY = "history"
    private const val KEY_ROUTINES_CORRUPT = "routines_corrupt_backup"
    private const val MAX_HISTORY = 50

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // -----------------------------------------------------------------------------------------
    // Routines
    // -----------------------------------------------------------------------------------------

    fun load(context: Context): List<Workflow> {
        val store = prefs(context)
        if (!store.getBoolean(KEY_SEEDED, false)) {
            save(context, presets())
            store.edit().putBoolean(KEY_SEEDED, true).commit()
        }

        val raw = store.getString(KEY_ROUTINES, null) ?: return presets()
        return try {
            val array = JSONArray(raw)
            // An empty array is a real state now — the operator deleted everything — and must not
            // be conflated with corruption by resurrecting the presets.
            if (array.length() == 0) return emptyList()
            val loaded = buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    Workflow.fromJson(obj)?.let { add(it) }
                }
            }
            if (loaded.size < array.length()) quarantine(context, raw)

            // Routines stored by an older build never met the call-secretary presets — those ids
            // did not exist then, so their absence cannot mean "the operator deleted them". Add
            // the missing ones exactly once; older presets the operator did delete stay deleted.
            var merged = loaded
            var addedPresets = false
            if (store.getInt(KEY_CALL_PRESETS, 0) < 1) {
                store.edit().putInt(KEY_CALL_PRESETS, 1).commit()
                val known = loaded.mapTo(HashSet()) { it.id }
                val additions = presets().filter {
                    it.id in CALL_PRESET_IDS && it.id !in known
                }
                if (additions.isNotEmpty()) {
                    merged = loaded + additions
                    addedPresets = true
                }
            }

            // Routines saved before fingerprints existed get one once, not on every read. Only the
            // blank ones are stamped and written back: re-stamping a routine whose stored hash
            // disagrees with its steps would silently bless exactly the drift the fingerprint
            // exists to catch, so existing fingerprints are preserved byte-for-byte here.
            if (merged.any { it.fingerprint.isBlank() }) {
                val restamped = merged.map { if (it.fingerprint.isBlank()) it.stamped() else it }
                write(context, restamped)
                restamped
            } else {
                if (addedPresets) write(context, merged)
                merged
            }
        } catch (t: Throwable) {
            // A corrupt blob must not brick the module — but it must not be silently replaced by
            // presets either: the next save would then overwrite the operator's routines with
            // starter ones and there would be no way back. Quarantine the raw text and say, by
            // returning nothing, that there is nothing to run until it is looked at.
            JarvisLog.warn("routines", "Stored routines could not be read; quarantined", t)
            quarantine(context, raw)
            emptyList()
        }
    }

    /**
     * Keeps the first corrupt blob untouched under a side key. Stored in the same preferences, so
     * it travels in an archive export (as an ordinary string value) and survives the repair.
     */
    private fun quarantine(context: Context, raw: String) {
        try {
            val store = prefs(context)
            if (store.getString(KEY_ROUTINES_CORRUPT, null) == null) {
                store.edit().putString(KEY_ROUTINES_CORRUPT, raw).commit()
            }
        } catch (t: Throwable) {
            // Even the quarantine can fail; loading must still not brick the module.
            JarvisLog.warn("routines", "Quarantining corrupt routines failed too", t)
        }
    }

    fun save(context: Context, workflows: List<Workflow>) {
        // Stamped at the moment of writing: from here on, the stored hash describes exactly what
        // the engine will load back, so a later disagreement means the data changed on its own.
        // This is the editor's path — deliberately editing a routine re-stamps it here.
        write(context, workflows.map { it.stamped() })
    }

    /** Writes [workflows] exactly as given, synchronously: a routine saved is a routine kept. */
    private fun write(context: Context, workflows: List<Workflow>) {
        val array = JSONArray()
        workflows.forEach { array.put(it.toJson()) }
        prefs(context).edit()
            .putString(KEY_ROUTINES, array.toString())
            .putInt(KEY_SCHEMA, Workflow.SCHEMA)
            .commit()
    }

    fun upsert(context: Context, workflow: Workflow) {
        val all = load(context).toMutableList()
        val index = all.indexOfFirst { it.id == workflow.id }
        if (index >= 0) all[index] = workflow else all.add(workflow)
        save(context, all)
    }

    fun delete(context: Context, workflowId: String) {
        save(context, load(context).filterNot { it.id == workflowId })
    }

    fun setEnabled(context: Context, workflowId: String, enabled: Boolean) {
        val all = load(context).map {
            if (it.id == workflowId) it.copy(enabled = enabled) else it
        }
        save(context, all)
    }

    fun newWorkflow(): Workflow = Workflow(
        id = UUID.randomUUID().toString(),
        name = "New routine",
        steps = emptyList(),
    )

    // -----------------------------------------------------------------------------------------
    // History
    // -----------------------------------------------------------------------------------------

    fun recordRun(context: Context, finished: RunState.Finished) {
        if (finished.workflowId.isBlank()) return
        RunHistory.record(
            context,
            RunRecord(
                id = UUID.randomUUID().toString(),
                workflowId = finished.workflowId,
                workflowName = finished.workflowName,
                at = System.currentTimeMillis(),
                succeeded = finished.succeeded,
                failed = finished.failed,
                skipped = finished.skipped,
                stopped = finished.stopped,
                triggerLabel = finished.triggerLabel,
            ),
        )
    }

    /**
     * The newest runs, newest first.
     *
     * The records themselves live in the database now ([RunHistory]); this is the one entry point the
     * screens call, kept so nothing above this layer had to change.
     */
    fun history(context: Context): List<RunRecord> = RunHistory.recent(context, MAX_HISTORY)

    fun clearHistory(context: Context) = RunHistory.clear(context)

    /** The pre-Room preference, read once by [RunHistory] when it imports. */
    internal fun legacyHistory(context: Context): String? = prefs(context).getString(KEY_HISTORY, null)

    internal fun forgetLegacyHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    // -----------------------------------------------------------------------------------------
    // Presets
    // -----------------------------------------------------------------------------------------

    /**
     * Starter routines.
     *
     * Deliberately small and useful: each one uses only actions a normal app is allowed to perform,
     * so they work before any special access is granted. The two condition-based ones demonstrate
     * branching without needing a single permission.
     */
    fun presets(): List<Workflow> = listOf(
        Workflow(
            id = "preset-night",
            name = "NIGHT MODE",
            builtIn = true,
            trigger = RoutineTrigger(TriggerKind.DAILY, "23:00"),
            steps = listOf(
                WorkflowStep(ActionType.TORCH_OFF),
                WorkflowStep(ActionType.SET_VOLUME, "25"),
                WorkflowStep(ActionType.DISMISS_NOTIFICATIONS),
            ),
        ),
        Workflow(
            id = "preset-focus",
            name = "FOCUS BLOCK",
            builtIn = true,
            steps = listOf(
                WorkflowStep(ActionType.SET_VOLUME, "10"),
                WorkflowStep(ActionType.DISMISS_NOTIFICATIONS),
                WorkflowStep(ActionType.OPEN_PANEL, "dnd"),
                WorkflowStep(ActionType.SET_TIMER, "1500"),
            ),
        ),
        Workflow(
            id = "preset-low-battery",
            name = "LOW BATTERY DISCIPLINE",
            builtIn = true,
            trigger = RoutineTrigger(TriggerKind.BATTERY_LOW, "20"),
            steps = listOf(
                WorkflowStep(ActionType.TORCH_OFF),
                WorkflowStep(ActionType.SET_VOLUME, "30"),
                WorkflowStep(
                    action = ActionType.SAY,
                    param = "Battery is low. I have dimmed things down.",
                ),
            ),
        ),
        Workflow(
            id = "preset-arrival",
            name = "ON WI-FI · SETTLE IN",
            builtIn = true,
            trigger = RoutineTrigger(TriggerKind.WIFI_CONNECTED),
            steps = listOf(
                WorkflowStep(
                    action = ActionType.IF_BLOCK,
                    condition = Condition(ConditionType.CHARGING),
                    children = listOf(WorkflowStep(ActionType.SET_VOLUME, "60")),
                    elseChildren = listOf(WorkflowStep(ActionType.SET_VOLUME, "35")),
                ),
                WorkflowStep(ActionType.DISMISS_NOTIFICATIONS),
            ),
        ),
        Workflow(
            id = "preset-call-unknown",
            name = "ANNOUNCE · UNKNOWN CALLERS",
            builtIn = true,
            trigger = RoutineTrigger(TriggerKind.INCOMING_CALL),
            steps = listOf(
                WorkflowStep(
                    action = ActionType.ANNOUNCE_CALLER,
                    condition = Condition(ConditionType.CALLER_KIND, "unknown"),
                ),
            ),
        ),
        Workflow(
            id = "preset-call-family",
            name = "ANNOUNCE · FAMILY",
            builtIn = true,
            trigger = RoutineTrigger(TriggerKind.INCOMING_CALL),
            steps = listOf(
                WorkflowStep(
                    action = ActionType.ANNOUNCE_CALLER,
                    condition = Condition(ConditionType.CALLER_KIND, "starred"),
                ),
            ),
        ),
    )
}
