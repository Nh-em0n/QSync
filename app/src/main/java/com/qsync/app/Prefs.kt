package com.qsync.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class Prefs(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs: SharedPreferences = try {
        EncryptedSharedPreferences.create(
            context,
            "qsync_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        // Fallback for devices where encrypted prefs fail (e.g., corrupted keystore)
        context.getSharedPreferences("qsync_prefs_fallback", Context.MODE_PRIVATE)
    }

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(value) = prefs.edit().putString("token", value).apply()

    var username: String
        get() = prefs.getString("username", "") ?: ""
        set(value) = prefs.edit().putString("username", value).apply()

    var repoName: String
        get() = prefs.getString("repo_name", "") ?: ""
        set(value) = prefs.edit().putString("repo_name", value).apply()

    var repoOwner: String
        get() = prefs.getString("repo_owner", "") ?: ""
        set(value) = prefs.edit().putString("repo_owner", value).apply()

    var branch: String
        get() = prefs.getString("branch", "main") ?: "main"
        set(value) = prefs.edit().putString("branch", value).apply()

    var lastScanMillis: Long
        get() = prefs.getLong("last_scan", 0L)
        set(value) = prefs.edit().putLong("last_scan", value).apply()

    fun isLoggedIn(): Boolean = token.isNotBlank() && username.isNotBlank()
    fun hasRepo(): Boolean = repoName.isNotBlank() && repoOwner.isNotBlank()

    fun clearAuth() {
        token = ""
        username = ""
    }

    fun clearRepo() {
        repoName = ""
        repoOwner = ""
        branch = "main"
    }

    fun getSyncedMap(): MutableMap<String, String> {
        val raw = prefs.getString("synced_map", "") ?: ""
        if (raw.isBlank()) return mutableMapOf()
        // Stored as simple lines: localKey\tremoteSha
        return raw.lines()
            .filter { it.contains('\t') }
            .associate {
                val idx = it.indexOf('\t')
                it.substring(0, idx) to it.substring(idx + 1)
            }.toMutableMap()
    }

    fun saveSyncedMap(map: Map<String, String>) {
        val raw = map.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        prefs.edit().putString("synced_map", raw).apply()
    }

    fun markSynced(localKey: String, remoteSha: String) {
        val map = getSyncedMap()
        map[localKey] = remoteSha
        saveSyncedMap(map)
    }

    fun isSynced(localKey: String): Boolean = getSyncedMap().containsKey(localKey)
}
