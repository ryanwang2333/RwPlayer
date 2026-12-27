package io.github.ryanwang2333.rw_player.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import io.github.ryanwang2333.rw_player.R

/**
 * 外部播放器拉起期间的本地代理保活前台服务。
 * - 严格声明 `foregroundServiceType="mediaPlayback"`（严禁 `dataSync` / `mediaProcessing`）；
 * - 持有 `PARTIAL_WAKE_LOCK` + `WifiLock`；
 * - 内置 5 分钟无活动自动释放保护，避免外部播放器异常退出后长期持锁。
 */
class ProxyKeepAliveService : Service() {
    companion object {
        private const val TAG = "ProxyKeepAliveService"
        private const val CHANNEL_ID = "rwplayer_proxy_keep_alive"
        private const val NOTIFICATION_ID = 0x525701
        private const val IDLE_TIMEOUT_MS = 5 * 60 * 1000L

        const val ACTION_START = "io.github.ryanwang2333.rw_player.proxy.START"
        const val EXTRA_MEMORY_TIER = "memoryTier"
        const val EXTRA_MANAGE_NATIVE_PROXY = "manageNativeProxy"

        @Volatile
        private var instance: ProxyKeepAliveService? = null

        fun start(
            context: Context,
            memoryTier: String? = null,
            manageNativeProxy: Boolean = false,
        ) {
            val intent = Intent(context, ProxyKeepAliveService::class.java).apply {
                action = ACTION_START
                if (!memoryTier.isNullOrBlank()) {
                    putExtra(EXTRA_MEMORY_TIER, memoryTier)
                }
                putExtra(EXTRA_MANAGE_NATIVE_PROXY, manageNativeProxy)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start ProxyKeepAliveService: ${e.message}", e)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ProxyKeepAliveService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Failed to stop ProxyKeepAliveService: ${e.message}", e)
            }
        }

        fun touchActivity() {
            instance?.resetIdleTimer()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var managingNativeProxy: Boolean = false

    private val idleStopRunnable = Runnable {
        if (managingNativeProxy) {
            CoreProxyNative.stop()
            managingNativeProxy = false
        }
        releaseLocks()
        stopForegroundCompat()
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manageProxy = intent?.getBooleanExtra(EXTRA_MANAGE_NATIVE_PROXY, false) == true
        if (manageProxy) {
            managingNativeProxy = true
            val tier = intent.getStringExtra(EXTRA_MEMORY_TIER).orEmpty().ifBlank { "standard" }
            if (!CoreProxyNative.isRunning()) {
                Thread(
                    { CoreProxyNative.startForMemoryTier(tier) },
                    "rw-core-proxy-service-start",
                ).apply {
                    isDaemon = true
                    start()
                }
            }
        }

        enterForeground()
        acquireLocks()
        resetIdleTimer()
        return START_NOT_STICKY
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "RwPlayer 本地流代理保活",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "外部播放器播放期间保持本地 127.0.0.1 分片代理不断连"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("RwPlayer 正在为外部播放器供流")
            .setContentText("播放结束返回后将自动释放")
            .setSmallIcon(R.drawable.ic_stat_rwplayer)
            .setOngoing(true)
            .build()
    }

    private fun enterForeground() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "enterForeground failed: ${e.message}", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "RwPlayer:ProxyKeepAliveWakeLock",
            )?.apply {
                setReferenceCounted(false)
                acquire(IDLE_TIMEOUT_MS)
            }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(wifiMode, "RwPlayer:ProxyKeepAliveWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun resetIdleTimer() {
        mainHandler.removeCallbacks(idleStopRunnable)
        mainHandler.postDelayed(idleStopRunnable, IDLE_TIMEOUT_MS)
        runCatching { wakeLock?.acquire(IDLE_TIMEOUT_MS) }
            .onFailure { Log.w(TAG, "Failed to renew wakeLock: ${it.message}") }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            Log.w(TAG, "enterForeground failed: ${e.message}", e)
        }
        wakeLock = null

        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            Log.w(TAG, "enterForeground failed: ${e.message}", e)
        }
        wifiLock = null
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                stopForeground(true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "enterForeground failed: ${e.message}", e)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        if (managingNativeProxy) {
            CoreProxyNative.stop()
            managingNativeProxy = false
        }
        releaseLocks()
        stopForegroundCompat()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }
}
