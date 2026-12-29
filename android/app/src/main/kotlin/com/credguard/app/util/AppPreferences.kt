package com.credguard.app.util

import androidx.core.content.edit
import android.content.Context
import com.credguard.app.ui.designsystem.ThemeTraits
import org.json.JSONObject

data class AppUiPreferences(
    val appearance: ThemeTraits = ThemeTraits(),
    val eventBufferSize: Int = DEFAULT_EVENT_BUFFER_SIZE,
    val daemonLogLines: Int = DEFAULT_DAEMON_LOG_LINES,
    val defaultHideSuppressed: Boolean = false,
    val reconcileHistoricalAllowlist: Boolean = true,
    val showSplashAnimation: Boolean = true,
    val autoRefreshOnResume: Boolean = true,
) {
    companion object {
        const val MIN_EVENT_BUFFER_SIZE = 100
        const val MAX_EVENT_BUFFER_SIZE = 20_000
        const val DEFAULT_EVENT_BUFFER_SIZE = 1_000

        const val MIN_DAEMON_LOG_LINES = 50
        const val MAX_DAEMON_LOG_LINES = 5_000
        const val DEFAULT_DAEMON_LOG_LINES = 200

        val EVENT_BUFFER_PRESETS = listOf(200, 500, 1_000, 2_000, 5_000)
        val DAEMON_LOG_PRESETS = listOf(100, 200, 500, 1_000)
    }
}

object AppPreferences {
    private const val PREF_NAME = "credguard_ui_prefs"
    private const val KEY_EVENT_BUFFER_SIZE = "event_buffer_size"
    private const val KEY_DAEMON_LOG_LINES = "daemon_log_lines"
    private const val KEY_DEFAULT_HIDE_SUPPRESSED = "default_hide_suppressed"
    private const val KEY_RECONCILE_HISTORICAL = "reconcile_historical_allowlist"
    private const val KEY_SHOW_SPLASH = "show_splash_animation"
    private const val KEY_AUTO_REFRESH_RESUME = "auto_refresh_on_resume"

    fun load(context: Context): AppUiPreferences {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val eventBuf = prefs.getInt(KEY_EVENT_BUFFER_SIZE, AppUiPreferences.DEFAULT_EVENT_BUFFER_SIZE)
            .coerceIn(AppUiPreferences.MIN_EVENT_BUFFER_SIZE, AppUiPreferences.MAX_EVENT_BUFFER_SIZE)
        val daemonLines = prefs.getInt(KEY_DAEMON_LOG_LINES, AppUiPreferences.DEFAULT_DAEMON_LOG_LINES)
            .coerceIn(AppUiPreferences.MIN_DAEMON_LOG_LINES, AppUiPreferences.MAX_DAEMON_LOG_LINES)
        return AppUiPreferences(
            appearance = runCatching {
                ThemeTraits.decode(JSONObject(prefs.getString("appearance", null) ?: return@runCatching ThemeTraits()))
            }.getOrDefault(ThemeTraits()),
            eventBufferSize = eventBuf,
            daemonLogLines = daemonLines,
            defaultHideSuppressed = prefs.getBoolean(KEY_DEFAULT_HIDE_SUPPRESSED, false),
            reconcileHistoricalAllowlist = prefs.getBoolean(KEY_RECONCILE_HISTORICAL, true),
            showSplashAnimation = prefs.getBoolean(KEY_SHOW_SPLASH, true),
            autoRefreshOnResume = prefs.getBoolean(KEY_AUTO_REFRESH_RESUME, true),
        )
    }

    fun save(context: Context, prefsData: AppUiPreferences) {
        val safeBuf = prefsData.eventBufferSize
            .coerceIn(AppUiPreferences.MIN_EVENT_BUFFER_SIZE, AppUiPreferences.MAX_EVENT_BUFFER_SIZE)
        val safeDaemon = prefsData.daemonLogLines
            .coerceIn(AppUiPreferences.MIN_DAEMON_LOG_LINES, AppUiPreferences.MAX_DAEMON_LOG_LINES)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit {
                putString("appearance", prefsData.appearance.json().toString())
                putInt(KEY_EVENT_BUFFER_SIZE, safeBuf)
                putInt(KEY_DAEMON_LOG_LINES, safeDaemon)
                putBoolean(KEY_DEFAULT_HIDE_SUPPRESSED, prefsData.defaultHideSuppressed)
                putBoolean(KEY_RECONCILE_HISTORICAL, prefsData.reconcileHistoricalAllowlist)
                putBoolean(KEY_SHOW_SPLASH, prefsData.showSplashAnimation)
                putBoolean(KEY_AUTO_REFRESH_RESUME, prefsData.autoRefreshOnResume)
            }
    }
}
