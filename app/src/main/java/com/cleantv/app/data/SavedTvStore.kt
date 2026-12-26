package com.cleantv.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class SavedTvStore(context: Context) {

    private val prefs = context.getSharedPreferences("clean_tv_prefs", Context.MODE_PRIVATE)

    fun getSavedTvs(): List<TvDevice> {
        val raw = prefs.getString(KEY_SAVED_TVS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        TvDevice(
                            host = obj.getString("host"),
                            port = obj.optInt("port", 5555),
                            name = obj.optString("name", "Android TV"),
                            isSaved = true
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveTv(device: TvDevice) {
        val current = getSavedTvs().filterNot { it.host == device.host && it.port == device.port }.toMutableList()
        current.add(0, device.copy(isSaved = true))
        val trimmed = current.take(5)
        val arr = JSONArray()
        trimmed.forEach { d ->
            arr.put(
                JSONObject().apply {
                    put("host", d.host)
                    put("port", d.port)
                    put("name", d.name)
                }
            )
        }
        prefs.edit().putString(KEY_SAVED_TVS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_SAVED_TVS = "saved_tvs"
    }
}
