package ai.openclaw.locationbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocationBridgeService : Service() {
    companion object {
        const val ACTION_START = "ai.openclaw.locationbridge.action.START"
        const val ACTION_STOP = "ai.openclaw.locationbridge.action.STOP"
        const val ACTION_FORCE_PRECISE = "ai.openclaw.locationbridge.action.FORCE_PRECISE"

        private const val CHANNEL_ID = "location_bridge_channel"
        private const val NOTIFICATION_ID = 20260406
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val api = BridgeApi()
    private lateinit var locationEngine: LocationEngine
    private var loopJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        locationEngine = LocationEngine(this)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                BridgePrefs.setServiceEnabled(this, false)
                BridgePrefs.setLastStatus(this, "已停止")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_FORCE_PRECISE -> {
                BridgePrefs.setServiceEnabled(this, true)
                ensureForeground(BridgePrefs.getLastStatus(this))
                startLoopIfNeeded()
                serviceScope.launch {
                    val config = BridgePrefs.loadConfig(this@LocationBridgeService)
                    performLocate(config, precise = true, reason = "manual")
                }
                return START_STICKY
            }

            else -> {
                BridgePrefs.setServiceEnabled(this, true)
                ensureForeground(BridgePrefs.getLastStatus(this))
                startLoopIfNeeded()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        loopJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startLoopIfNeeded() {
        if (loopJob?.isActive == true) return
        loopJob = serviceScope.launch {
            while (isActive) {
                val config = BridgePrefs.loadConfig(this@LocationBridgeService)
                if (!config.isConfigured()) {
                    setStatus("请先填写服务地址和令牌")
                    delay(5000)
                    continue
                }
                pollCommands(config)
                maybeLightUpload(config)
                delay(BuildConfig.DEFAULT_POLL_MS)
            }
        }
    }

    private suspend fun pollCommands(config: BridgeConfig) {
        val commands = withContext(Dispatchers.IO) {
            api.pollCommands(config).getOrElse {
                setStatus("轮询失败：${it.message.orEmpty().take(80)}")
                emptyList()
            }
        }
        for (command in commands) {
            if (command.type == "locate_now") {
                performLocate(
                    config = config,
                    precise = command.mode == "precise",
                    reason = command.reason,
                    commandId = command.id,
                    timeoutMs = command.timeoutMs,
                )
            }
        }
    }

    private suspend fun maybeLightUpload(config: BridgeConfig) {
        val lastUploadWallMs = BridgePrefs.getLastUploadWallMs(this)
        val needsRefresh = lastUploadWallMs <= 0L ||
            (System.currentTimeMillis() - lastUploadWallMs) >= BuildConfig.DEFAULT_IDLE_UPLOAD_MS
        if (needsRefresh) {
            performLocate(config, precise = false, reason = "heartbeat", timeoutMs = 12000L)
        }
    }

    private suspend fun performLocate(
        config: BridgeConfig,
        precise: Boolean,
        reason: String,
        commandId: String? = null,
        timeoutMs: Long = BuildConfig.DEFAULT_PRECISE_TIMEOUT_MS,
    ) {
        if (!hasFineLocationPermission()) {
            val detail = "缺少前台定位权限"
            setStatus(detail)
            commandId?.let { completeCommand(config, it, "error", detail) }
            return
        }
        if (precise && !hasBackgroundLocationPermission()) {
            setStatus("后台定位未授权，建议系统里改成“始终允许”")
        }

        setStatus(if (precise) "正在获取精确定位…" else "正在刷新后台定位…")
        val sample = locationEngine.acquire(
            deviceId = config.deviceId,
            timeoutMs = timeoutMs,
            precise = precise,
            reason = reason,
        )
        if (sample == null) {
            val detail = "定位失败或超时"
            setStatus(detail)
            commandId?.let { completeCommand(config, it, "error", detail) }
            return
        }

        val enriched = sample.copy(batteryPct = currentBatteryPct())
        val payload = LocationUploadRequest(
            lat = enriched.lat,
            lon = enriched.lon,
            accuracy = enriched.accuracy,
            timestamp = enriched.timestamp,
            deviceId = enriched.deviceId,
            provider = enriched.provider,
            source = enriched.source,
            isMock = enriched.isMock,
            batteryPct = enriched.batteryPct,
            speedMps = enriched.speedMps,
            bearing = enriched.bearing,
            altitude = enriched.altitude,
            address = enriched.address,
            note = enriched.note,
        )
        val uploadResult = withContext(Dispatchers.IO) { api.uploadLocation(config, payload) }
        if (uploadResult.isFailure) {
            val detail = "上传失败：${uploadResult.exceptionOrNull()?.message.orEmpty().take(80)}"
            setStatus(detail)
            commandId?.let { completeCommand(config, it, "error", detail) }
            return
        }

        BridgePrefs.saveLastLocation(this, enriched)
        BridgePrefs.setLastUploadWallMs(this, System.currentTimeMillis())
        val accuracyText = enriched.accuracy?.let { "%.1fm".format(it) } ?: "未知"
        setStatus("最近定位：$accuracyText · ${enriched.provider ?: "unknown"}")
        commandId?.let { completeCommand(config, it, "done", "ok") }
    }

    private fun completeCommand(config: BridgeConfig, commandId: String, status: String, detail: String? = null) {
        serviceScope.launch(Dispatchers.IO) {
            api.completeCommand(config, commandId, status, detail)
        }
    }

    private fun setStatus(status: String) {
        BridgePrefs.setLastStatus(this, status)
        ensureForeground(status)
    }

    private fun ensureForeground(status: String) {
        startForeground(NOTIFICATION_ID, buildNotification(status))
    }

    private fun buildNotification(status: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(status.ifBlank { getString(R.string.notification_text) })
            .setStyle(NotificationCompat.BigTextStyle().bigText(status.ifBlank { getString(R.string.notification_text) }))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }
}
