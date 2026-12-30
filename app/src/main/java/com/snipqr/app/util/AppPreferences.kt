package com.snipqr.app.util

import android.content.Context

object AppPreferences {
    private const val PREFS_NAME = "snip_qr_prefs"
    private const val KEY_SESSION_TIMEOUT_MINUTES = "session_timeout_minutes"

    /**
     * Minutes to keep MediaProjection warm after last snip so consecutive snips
     * require zero permission popups. 0 = stop immediately after every snip.
     */
    fun getSessionTimeoutMinutes(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SESSION_TIMEOUT_MINUTES, 30)
    }

    fun setSessionTimeoutMinutes(context: Context, minutes: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SESSION_TIMEOUT_MINUTES, minutes)
            .apply()
    }
}
