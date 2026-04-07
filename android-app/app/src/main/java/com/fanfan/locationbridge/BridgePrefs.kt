package ai.openclaw.locationbridge

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.google.gson.Gson

object BridgePrefs {
    private const val PREFS_NAME = "location_bridge_prefs"
    private const val KEY_CONFIG = "config"
    private const val KEY_LAST_LOCATION = "last_location"
    private const val KEY_LAST_UPLOAD_WALL_MS = "last_upload_wall_ms"
    private const val KEY_LAST_STATUS = "last_status"
    private const val KEY_SERVICE_ENABLED = "service_enabled"
    private val gson = Gson()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun defaultDeviceId(context: Context): String {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.takeLast(6)
            ?.lowercase()
            ?: "device"
        val brand = Build.BRAND.orEmpty().replace(" ", "").lowercase()
        val model = Build.MODEL.orEmpty().replace(" ", "-")
        return "${brand}-${model}-$androidId"
    }

    fun defaultConfig(context: Context): BridgeConfig = BridgeConfig(
        baseUrl = BuildConfig.DEFAULT_BASE_URL,
        token = BuildConfig.DEFAULT_TOKEN,
        deviceId = defaultDeviceId(context),
    )

    fun loadConfig(context: Context): BridgeConfig {
        val raw = prefs(context).getString(KEY_CONFIG, null)
        val saved = raw?.let { runCatching { gson.fromJson(it, BridgeConfig::class.java) }.getOrNull() }
        val defaults = defaultConfig(context)
        return if (saved == null) {
            defaults
        } else {
            defaults.copy(
                baseUrl = saved.baseUrl.ifBlank { defaults.baseUrl },
                token = saved.token.ifBlank { defaults.token },
                deviceId = saved.deviceId.ifBlank { defaults.deviceId },
            )
        }
    }

    fun saveConfig(context: Context, config: BridgeConfig) {
        prefs(context).edit().putString(KEY_CONFIG, gson.toJson(config)).apply()
    }

    fun loadLastLocation(context: Context): BridgeLocation? {
        val raw = prefs(context).getString(KEY_LAST_LOCATION, null) ?: return null
        return runCatching { gson.fromJson(raw, BridgeLocation::class.java) }.getOrNull()
    }

    fun saveLastLocation(context: Context, location: BridgeLocation) {
        prefs(context).edit().putString(KEY_LAST_LOCATION, gson.toJson(location)).apply()
    }

    fun getLastUploadWallMs(context: Context): Long = prefs(context).getLong(KEY_LAST_UPLOAD_WALL_MS, 0L)

    fun setLastUploadWallMs(context: Context, value: Long) {
        prefs(context).edit().putLong(KEY_LAST_UPLOAD_WALL_MS, value).apply()
    }

    fun getLastStatus(context: Context): String = prefs(context).getString(KEY_LAST_STATUS, "未启动") ?: "未启动"

    fun setLastStatus(context: Context, status: String) {
        prefs(context).edit().putString(KEY_LAST_STATUS, status).apply()
    }

    fun isServiceEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_SERVICE_ENABLED, false)

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
    }
}
