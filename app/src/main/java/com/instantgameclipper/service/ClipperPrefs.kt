package com.instantgameclipper.service

import android.content.Context

object ClipperPrefs {
    private const val PREFS_NAME = "clipper_prefs"
    private const val KEY_CLIP_DURATION_SEC = "clip_duration_sec"
    private const val KEY_SHARE_AFTER_SAVE = "share_after_save"

    val CLIP_DURATION_OPTIONS = listOf(30, 60, 90, 120)
    const val DEFAULT_CLIP_DURATION_SEC = 30
    const val BUFFER_MARGIN_SEC = 10
    const val DEFAULT_SHARE_AFTER_SAVE = false

    fun getClipDurationSec(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getInt(KEY_CLIP_DURATION_SEC, DEFAULT_CLIP_DURATION_SEC)
        return if (saved in CLIP_DURATION_OPTIONS) saved else DEFAULT_CLIP_DURATION_SEC
    }

    fun setClipDurationSec(context: Context, seconds: Int) {
        val value = if (seconds in CLIP_DURATION_OPTIONS) seconds else DEFAULT_CLIP_DURATION_SEC
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CLIP_DURATION_SEC, value)
            .apply()
    }

    fun getShareAfterSave(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SHARE_AFTER_SAVE, DEFAULT_SHARE_AFTER_SAVE)
    }

    fun setShareAfterSave(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHARE_AFTER_SAVE, enabled)
            .apply()
    }
}
