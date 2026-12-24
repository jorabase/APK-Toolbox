package io.github.bl3xand.apkcloner.sources.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** How a download ended, as the download manager lists it. */
enum class DownloadOutcome { COMPLETED, PAUSED, CANCELLED }

/**
 * One finished, paused or cancelled download. [filePath] is where the kept file is, when one
 * was kept: a completed APK in the sources cache (the system may reclaim it, so the manager
 * checks it is still there before offering to install it) or a release file saved into the
 * public Downloads folder. [sizeBytes] is the file's size, or for a pause/cancel how much had
 * arrived when it stopped.
 */
data class DownloadRecord(
    val appId: String,
    val name: String,
    val sizeBytes: Long,
    val atMs: Long,
    val outcome: DownloadOutcome,
    val filePath: String? = null,
)

/**
 * The small persistent list behind the download manager's history: newest first, capped, in
 * its own preferences file so it survives restarts without touching the sources settings.
 * A paused/cancelled record for an app is replaced when that app later completes (and the
 * other way round), so one app never shows as both waiting and done.
 */
object DownloadHistory {
    private const val PREFS = "download_history"
    private const val KEY = "records"
    private const val MAX_RECORDS = 50

    private val _records = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val records: StateFlow<List<DownloadRecord>> = _records
    private var loaded = false

    @Synchronized
    fun load(context: Context): List<DownloadRecord> {
        if (!loaded) {
            loaded = true
            val raw = prefs(context).getString(KEY, null)
            _records.value = if (raw.isNullOrEmpty()) emptyList() else runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { i ->
                    val o = array.optJSONObject(i) ?: return@mapNotNull null
                    DownloadRecord(
                        appId = o.optString("id"),
                        name = o.optString("name"),
                        sizeBytes = o.optLong("size"),
                        atMs = o.optLong("at"),
                        outcome = runCatching { DownloadOutcome.valueOf(o.optString("outcome")) }
                            .getOrDefault(DownloadOutcome.COMPLETED),
                        filePath = o.optString("path").takeIf { it.isNotEmpty() },
                    ).takeIf { it.appId.isNotEmpty() }
                }
            }.getOrDefault(emptyList())
        }
        return _records.value
    }

    @Synchronized
    fun record(context: Context, record: DownloadRecord) {
        load(context)
        // A waiting (paused/cancelled) record is superseded by whatever happens next for the
        // app; completed records stay, except an exact repeat of the same kept file.
        val kept = _records.value.filterNot {
            it.appId == record.appId && (it.outcome != DownloadOutcome.COMPLETED ||
                (record.outcome == DownloadOutcome.COMPLETED && record.filePath != null && it.filePath == record.filePath))
        }
        _records.value = (listOf(record) + kept).take(MAX_RECORDS)
        save(context)
    }

    @Synchronized
    fun remove(context: Context, appId: String, atMs: Long) {
        load(context)
        _records.value = _records.value.filterNot { it.appId == appId && it.atMs == atMs }
        save(context)
    }

    @Synchronized
    fun clearFinished(context: Context) {
        load(context)
        _records.value = _records.value.filter { it.outcome != DownloadOutcome.COMPLETED }
        save(context)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun save(context: Context) {
        val array = JSONArray()
        _records.value.forEach { r ->
            array.put(
                JSONObject()
                    .put("id", r.appId).put("name", r.name).put("size", r.sizeBytes)
                    .put("at", r.atMs).put("outcome", r.outcome.name).put("path", r.filePath ?: ""),
            )
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
    }
}
