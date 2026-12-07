package studio.oferceramics.addpiece

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

data class AppSettings(
    val anthropicKey: String = "",
    val githubToken: String = "",
    val repo: String = DEFAULT_REPO,
    val branch: String = "main",
) {
    val canAnalyze get() = anthropicKey.isNotBlank()
    val canPublish get() = githubToken.isNotBlank() && repo.isNotBlank() && branch.isNotBlank()

    companion object { const val DEFAULT_REPO = "ofersandbox/ofer-xyz" }
}

/**
 * Keys live only on this phone, encrypted with a key held in Android's
 * hardware-backed keystore. They are never written to the repository, and the
 * app is excluded from backups (allowBackup=false).
 */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "settings",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun load() = AppSettings(
        anthropicKey = prefs.getString("anthropicKey", "") ?: "",
        githubToken = prefs.getString("githubToken", "") ?: "",
        repo = prefs.getString("repo", AppSettings.DEFAULT_REPO) ?: AppSettings.DEFAULT_REPO,
        branch = prefs.getString("branch", "main") ?: "main",
    )

    fun save(s: AppSettings) {
        prefs.edit()
            .putString("anthropicKey", s.anthropicKey.trim())
            .putString("githubToken", s.githubToken.trim())
            .putString("repo", s.repo.trim())
            .putString("branch", s.branch.trim())
            .apply()
    }
}
