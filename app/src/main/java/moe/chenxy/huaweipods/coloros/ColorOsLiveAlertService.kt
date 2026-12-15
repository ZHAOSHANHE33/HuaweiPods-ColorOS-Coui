package moe.chenxy.huaweipods.coloros

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import moe.chenxy.huaweipods.config.ConfigManager

/**
 * 流体云短暂提示的前台保活与定时收起。
 *
 * 连接提示与断开提示都只停留几秒：Receiver 传入 promptUntil 时间戳，本服务到点后
 * 收起通知并停止；收到新的提示会重置计时。蓝牙状态事件全部由
 * ColorOsLiveAlertReceiver 驱动，这里不再轮询，避免轮询误收正在退场的断开提示。
 */
class ColorOsLiveAlertService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var promptKind: String? = null
    private val timeoutRunnable = Runnable { onPromptTimeout() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val config = ConfigManager.refreshFromPrefs(
            getSharedPreferences(ConfigManager.PREFS_NAME, MODE_PRIVATE),
        )
        if (!config.colorOsLiveAlertEnabled) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val notification = intent?.getParcelableExtra(
            EXTRA_NOTIFICATION,
            Notification::class.java,
        ) ?: run {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        promptKind = intent.getStringExtra(EXTRA_PROMPT_KIND)
        val promptUntil = intent.getLongExtra(EXTRA_PROMPT_UNTIL, 0L)
        notification.visibility = colorOsLiveAlertVisibility(config.lockscreenNotificationEnabled)
        try {
            startForeground(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // 独立包首次运行尚未授予蓝牙权限时退回普通通知，仍按提示时长收起。
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
        mainHandler.removeCallbacks(timeoutRunnable)
        val remaining = if (promptUntil > 0L) {
            (promptUntil - SystemClock.elapsedRealtime()).coerceAtLeast(MIN_TIMEOUT_MS)
        } else {
            ColorOsLiveAlertPrompt.CONNECT_DURATION_MS
        }
        mainHandler.postDelayed(timeoutRunnable, remaining)
        return START_NOT_STICKY
    }

    private fun onPromptTimeout() {
        val statePrefs = getSharedPreferences(ColorOsLiveAlertPrompt.STATE_PREFS, MODE_PRIVATE)
        val kind = statePrefs.getString(ColorOsLiveAlertPrompt.KEY_KIND, null)
        val until = statePrefs.getLong(ColorOsLiveAlertPrompt.KEY_UNTIL, 0L)
        val remaining = until - SystemClock.elapsedRealtime()
        if (remaining > MIN_TIMEOUT_MS) {
            // 期间有新的提示事件（电量刷新 / 重连 / 断开）顺延了窗口，按最新截止时间重新排期。
            mainHandler.postDelayed(timeoutRunnable, remaining)
            return
        }
        if (kind == ColorOsLiveAlertPrompt.KIND_DISCONNECTED) {
            markColorOsLiveAlertDisconnected(this, SystemClock.elapsedRealtime())
            ColorOsLiveAlertPrompt.clearCardSnapshot(statePrefs)
        }
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        ColorOsLiveAlertBridgeService.reportClosed()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_NOTIFICATION = "coloros_live_alert_notification"
        const val EXTRA_DEVICE_ADDRESS = "coloros_live_alert_device_address"
        const val EXTRA_PROMPT_KIND = "coloros_live_alert_prompt_kind"
        const val EXTRA_PROMPT_UNTIL = "coloros_live_alert_prompt_until"
        const val NOTIFICATION_ID = 10005
        private const val MIN_TIMEOUT_MS = 200L
        private const val TAG = "HuaweiPods-LiveAlert"
    }
}
