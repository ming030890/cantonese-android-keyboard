package com.madeinhk.cantonesevoicekeyboard

import android.content.Context
import android.net.Uri

object DebugAudioSettings {
    private const val PREFS_NAME = "developer_options"
    private const val KEY_STORE_DEBUG_AUDIO = "store_debug_audio"
    private const val KEY_SYNC_FOLDER_URI = "sync_folder_uri"
    private const val KEY_COLLECT_AUDIO_LAN = "collect_audio_lan"
    private const val KEY_LAN_COLLECTOR_URL = "lan_collector_url"
    const val DEFAULT_LAN_COLLECTOR_URL = "http://192.168.1.243:8765"

    fun isStoreDebugAudioEnabled(context: Context): Boolean =
        BuildConfig.INTERNAL_TOOLS &&
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_STORE_DEBUG_AUDIO, false)

    fun setStoreDebugAudioEnabled(context: Context, enabled: Boolean) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_STORE_DEBUG_AUDIO, enabled)
            .apply()
    }

    fun isCollectAudioToLanEnabled(context: Context): Boolean =
        BuildConfig.INTERNAL_TRACK &&
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_COLLECT_AUDIO_LAN, false)

    fun setCollectAudioToLanEnabled(context: Context, enabled: Boolean) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_COLLECT_AUDIO_LAN, enabled)
            .apply()
    }

    fun getLanCollectorUrl(context: Context): String =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAN_COLLECTOR_URL, DEFAULT_LAN_COLLECTOR_URL)
            ?.trim()
            ?.ifBlank { DEFAULT_LAN_COLLECTOR_URL }
            ?: DEFAULT_LAN_COLLECTOR_URL

    fun setLanCollectorUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/').ifBlank { DEFAULT_LAN_COLLECTOR_URL }
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAN_COLLECTOR_URL, cleaned)
            .apply()
    }

    fun getSyncFolderUri(context: Context): Uri? =
        if (!BuildConfig.INTERNAL_TOOLS) null else
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SYNC_FOLDER_URI, null)
            ?.let(Uri::parse)

    fun setSyncFolderUri(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SYNC_FOLDER_URI, uri.toString())
            .apply()
    }
}
