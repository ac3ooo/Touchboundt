package com.touchboundary.app.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class TouchProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val isLandscape: Boolean = false,
    val top: Float = 0.22f,
    val left: Float = 0.08f,
    val bottom: Float = 0.90f,
    val right: Float = 0.92f,
    val blockNotificationShade: Boolean = true,
    val edgePalmGuard: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val showBlockedTint: Boolean = true
) {
    fun clamped(): TouchProfile {
        val minSpan = 0.12f
        val safeTop = min(max(top, 0f), 1f - minSpan)
        val safeBottom = min(max(bottom, safeTop + minSpan), 1f)
        val safeLeft = min(max(left, 0f), 1f - minSpan)
        val safeRight = min(max(right, safeLeft + minSpan), 1f)
        return copy(top = safeTop, left = safeLeft, bottom = safeBottom, right = safeRight)
    }

    fun effectiveBounds(): FloatArray {
        val inset = if (edgePalmGuard) 0.04f else 0f
        val c = clamped()
        val eTop = max(c.top, inset)
        val eLeft = max(c.left, inset)
        val eBottom = min(c.bottom, 1f - inset)
        val eRight = min(c.right, 1f - inset)
        return floatArrayOf(eLeft, eTop, max(eRight, eLeft + 0.10f), max(eBottom, eTop + 0.10f))
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("isLandscape", isLandscape)
        put("top", top.toDouble())
        put("left", left.toDouble())
        put("bottom", bottom.toDouble())
        put("right", right.toDouble())
        put("blockNotificationShade", blockNotificationShade)
        put("edgePalmGuard", edgePalmGuard)
        put("hapticsEnabled", hapticsEnabled)
        put("showBlockedTint", showBlockedTint)
    }

    companion object {
        fun fromJson(obj: JSONObject): TouchProfile = TouchProfile(
            id = obj.optString("id", UUID.randomUUID().toString()),
            name = obj.optString("name", "Profile"),
            isLandscape = obj.optBoolean("isLandscape", false),
            top = obj.optDouble("top", 0.22).toFloat(),
            left = obj.optDouble("left", 0.08).toFloat(),
            bottom = obj.optDouble("bottom", 0.90).toFloat(),
            right = obj.optDouble("right", 0.92).toFloat(),
            blockNotificationShade = obj.optBoolean("blockNotificationShade", true),
            edgePalmGuard = obj.optBoolean("edgePalmGuard", true),
            hapticsEnabled = obj.optBoolean("hapticsEnabled", true),
            showBlockedTint = obj.optBoolean("showBlockedTint", true)
        ).clamped()

        fun defaults(): List<TouchProfile> = listOf(
            TouchProfile(
                id = "bgmi",
                name = "BGMI",
                isLandscape = true,
                top = 0.22f,
                left = 0.05f,
                bottom = 0.93f,
                right = 0.95f
            ),
            TouchProfile(
                id = "youtube",
                name = "YouTube",
                isLandscape = false,
                top = 0.35f,
                left = 0.03f,
                bottom = 0.92f,
                right = 0.97f,
                edgePalmGuard = false
            )
        )
    }
}

class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadProfiles(): MutableList<TouchProfile> {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw.isNullOrBlank()) return TouchProfile.defaults().toMutableList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<TouchProfile>()
            for (i in 0 until arr.length()) {
                list.add(TouchProfile.fromJson(arr.getJSONObject(i)))
            }
            if (list.isEmpty()) TouchProfile.defaults().toMutableList() else list
        } catch (_: Exception) {
            TouchProfile.defaults().toMutableList()
        }
    }

    fun saveProfiles(profiles: List<TouchProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun loadSelectedId(profiles: List<TouchProfile>): String {
        val saved = prefs.getString(KEY_SELECTED, null)
        return if (saved != null && profiles.any { it.id == saved }) saved else profiles.first().id
    }

    fun saveSelectedId(id: String) {
        prefs.edit().putString(KEY_SELECTED, id).apply()
    }

    companion object {
        private const val PREFS_NAME = "touchboundary_store"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_SELECTED = "selected_profile_id"
    }
}
