package com.example.dhepreviewer.data

import android.content.Context
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.ui.theme.AppThemeMode
import com.example.dhepreviewer.ui.theme.CanvasBgMode
import org.json.JSONArray
import org.json.JSONObject

data class RecentDesignEntry(
    val uri: String,
    val fileName: String,
    val openedAtMillis: Long,
    val normalStitchCount: Int,
    val colorCount: Int,
    val widthMm: Float,
    val heightMm: Float
)

class StudioPreferences(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadThemeMode(): AppThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.name)
        return AppThemeMode.entries.firstOrNull { it.name == raw } ?: AppThemeMode.SYSTEM
    }

    fun saveThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    fun loadCanvasBgMode(): CanvasBgMode {
        val raw = prefs.getString(KEY_CANVAS_BG_MODE, CanvasBgMode.AUTO.name)
        return CanvasBgMode.entries.firstOrNull { it.name == raw } ?: CanvasBgMode.AUTO
    }

    fun saveCanvasBgMode(mode: CanvasBgMode) {
        prefs.edit().putString(KEY_CANVAS_BG_MODE, mode.name).apply()
    }

    fun loadRecents(): List<RecentDesignEntry> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val uri = obj.optString("uri")
                    val name = obj.optString("fileName")
                    if (uri.isBlank() || name.isBlank()) continue
                    add(
                        RecentDesignEntry(
                            uri = uri,
                            fileName = name,
                            openedAtMillis = obj.optLong("openedAtMillis", 0L),
                            normalStitchCount = obj.optInt("normalStitchCount", 0),
                            colorCount = obj.optInt("colorCount", 0),
                            widthMm = obj.optDouble("widthMm", 0.0).toFloat(),
                            heightMm = obj.optDouble("heightMm", 0.0).toFloat()
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordOpened(uri: String, design: DheDesign): List<RecentDesignEntry> {
        val entry = RecentDesignEntry(
            uri = uri,
            fileName = design.fileName,
            openedAtMillis = System.currentTimeMillis(),
            normalStitchCount = design.normalStitchCount,
            colorCount = design.colorCount,
            widthMm = design.bounds.widthMm,
            heightMm = design.bounds.heightMm
        )
        val updated = (listOf(entry) + loadRecents().filterNot { it.uri == uri })
            .take(MAX_RECENTS)
        persistRecents(updated)
        return updated
    }

    fun removeRecent(uri: String): List<RecentDesignEntry> {
        val updated = loadRecents().filterNot { it.uri == uri }
        persistRecents(updated)
        return updated
    }

    fun clearRecents(): List<RecentDesignEntry> {
        prefs.edit().remove(KEY_RECENTS).apply()
        return emptyList()
    }

    private fun persistRecents(entries: List<RecentDesignEntry>) {
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(
                JSONObject().apply {
                    put("uri", entry.uri)
                    put("fileName", entry.fileName)
                    put("openedAtMillis", entry.openedAtMillis)
                    put("normalStitchCount", entry.normalStitchCount)
                    put("colorCount", entry.colorCount)
                    put("widthMm", entry.widthMm.toDouble())
                    put("heightMm", entry.heightMm.toDouble())
                }
            )
        }
        prefs.edit().putString(KEY_RECENTS, arr.toString()).apply()
    }

    private companion object {
        const val PREFS_NAME = "dhe_studio_prefs"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_CANVAS_BG_MODE = "canvas_bg_mode"
        const val KEY_RECENTS = "recent_designs"
        const val MAX_RECENTS = 15
    }
}
