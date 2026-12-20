package com.rassvet.alarm

import android.content.Context

data class AlarmConfig(
    val hour: Int = 7,
    val minute: Int = 30,
    val enabled: Boolean = false,
    val mathCount: Int = 3,
    val memoryRounds: Int = 2
)

object AlarmPrefs {
    private const val PREFS_NAME = "rassvet_alarm_prefs"
    private const val KEY_HOUR = "hour"
    private const val KEY_MINUTE = "minute"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_MATH_COUNT = "math_count"
    private const val KEY_MEMORY_ROUNDS = "memory_rounds"

    fun load(context: Context): AlarmConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AlarmConfig(
            hour = prefs.getInt(KEY_HOUR, 7).coerceIn(0, 23),
            minute = prefs.getInt(KEY_MINUTE, 30).coerceIn(0, 59),
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            mathCount = prefs.getInt(KEY_MATH_COUNT, 3).coerceIn(2, 5),
            memoryRounds = prefs.getInt(KEY_MEMORY_ROUNDS, 2).coerceIn(1, 3)
        )
    }

    fun save(context: Context, config: AlarmConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_HOUR, config.hour)
            .putInt(KEY_MINUTE, config.minute)
            .putBoolean(KEY_ENABLED, config.enabled)
            .putInt(KEY_MATH_COUNT, config.mathCount)
            .putInt(KEY_MEMORY_ROUNDS, config.memoryRounds)
            .apply()
    }
}
