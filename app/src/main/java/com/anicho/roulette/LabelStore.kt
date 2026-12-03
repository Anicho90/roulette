package com.anicho.roulette

import android.content.Context
import org.json.JSONArray

object LabelStore {
    const val MIN = 2
    const val MAX = 40
    private const val PREFS = "roulette"
    private const val KEY = "labels"

    fun load(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return listOf("꽝", "커피", "다시", "치킨", "꽝", "피자")
        return try {
            val arr = JSONArray(raw)
            val list = (0 until arr.length()).map { arr.getString(it) }
            if (list.size in MIN..MAX) list else (1..6).map { it.toString() }
        } catch (e: Exception) {
            (1..6).map { it.toString() }
        }
    }

    fun save(context: Context, labels: List<String>) {
        val arr = JSONArray()
        labels.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString()).apply()
    }
}
