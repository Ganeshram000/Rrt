package com.sheru.ai.util

import android.content.Context

object SheruPrefs {
    private const val PREF_NAME = "sheru_prefs"
    private const val KEY_LOCK_LISTEN = "lock_screen_listen"
    private const val KEY_AUTO_LANG = "auto_lang"
    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_WA_AUTO_SEND = "wa_auto_send"
    private const val KEY_NOTIF_READER = "notif_reader_enabled"
    private const val KEY_FORCE_OFFLINE_VOSK = "force_offline_vosk"

    fun isLockScreenListenEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_LOCK_LISTEN, true)

    fun setLockScreenListenEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LOCK_LISTEN, enabled).apply()
    }

    fun isAutoLang(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_LANG, true)

    fun setAutoLang(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_LANG, enabled).apply()
    }

    fun isWhatsAppAutoSendEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_WA_AUTO_SEND, true)

    fun setWhatsAppAutoSendEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WA_AUTO_SEND, enabled).apply()
    }

    fun isNotificationReaderEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_NOTIF_READER, true)

    fun setNotificationReaderEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_NOTIF_READER, enabled).apply()
    }

    fun isOfflineVoskPreferred(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_FORCE_OFFLINE_VOSK, false)

    fun setOfflineVoskPreferred(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FORCE_OFFLINE_VOSK, enabled).apply()
    }

    fun getApiKey(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_API_KEY, "") ?: ""

    fun setApiKey(ctx: Context, key: String) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_API_KEY, key.trim()).apply()
    }
}
