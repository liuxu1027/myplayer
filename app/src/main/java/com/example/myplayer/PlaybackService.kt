package com.example.myplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

// 后台保活：播放器仍在 Activity（PlayerScreen）里，服务只负责保活 + 通知栏控制。
// 通知栏按钮通过 PlaybackControl 回调调回 PlayerScreen（暂停/下一曲都在那边）。
object PlaybackControl {
    var title: String = ""
    var isPlaying: Boolean = false
    /** 投屏中：服务保活推流（WakeLock+WifiLock），通知显示投屏设备；
     *  播放页退出时若投屏还在，服务不随页面一起停。 */
    var castDeviceName: String = ""
    val castActive: Boolean get() = castDeviceName.isNotEmpty()
    var onTogglePause: (() -> Unit)? = null
    var onPrev: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    fun clear() {
        title = ""
        isPlaying = false
        castDeviceName = ""
        onTogglePause = null
        onPrev = null
        onNext = null
    }
}

// 播放器打开期间调一次（之后每次暂停/切歌也调，刷新通知）；退出播放器时调 stopPlaybackService
fun startOrUpdatePlaybackService(context: Context) {
    val intent = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_UPDATE)
    // 后台启动前台服务可能抛 ForegroundServiceStartNotAllowedException，保活失败不崩播放器
    runCatching {
        if (PlaybackService.isRunning) {
            context.startService(intent)
        } else {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}

fun stopPlaybackService(context: Context) {
    context.stopService(Intent(context, PlaybackService::class.java))
}

class PlaybackService : Service() {
    companion object {
        const val ACTION_UPDATE = "com.example.myplayer.action.UPDATE"
        const val ACTION_TOGGLE = "com.example.myplayer.action.TOGGLE"
        const val ACTION_PREV = "com.example.myplayer.action.PREV"
        const val ACTION_NEXT = "com.example.myplayer.action.NEXT"
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "playback"
        @Volatile
        var isRunning = false
    }

    // 通知文案跟应用内语言走，和 MainActivity 套同一个 Locale
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(wrapWithAppLocale(newBase))
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    /** 投屏推流保活：息屏/切后台后 CPU 睡眠或 WiFi 省电都会断流，
     *  进程被杀更是直接断。投屏期间持 WakeLock+WifiLock，结束释放。 */
    private fun updateCastLocks() {
        if (PlaybackControl.castActive) {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "myplayer:cast").apply {
                    setReferenceCounted(false)
                    runCatching { acquire(6 * 60 * 60 * 1000L) }
                }
            }
            if (wifiLock?.isHeld != true) {
                val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                wifiLock = wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "myplayer:cast")?.apply {
                    setReferenceCounted(false)
                    runCatching { acquire() }
                }
            }
        } else {
            runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
            runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
            wakeLock = null
            wifiLock = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 无论什么 action 先进前台：被广播拉起时若跳过 startForeground，
        // 5 秒后系统抛 ForegroundServiceDidNotStartInTimeException 崩溃
        runCatching {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        updateCastLocks()
        when (intent?.action) {
            ACTION_TOGGLE -> {
                PlaybackControl.onTogglePause?.invoke()
                updateNotification()
            }
            ACTION_NEXT -> {
                PlaybackControl.onNext?.invoke()
                updateNotification()
            }
            ACTION_PREV -> {
                PlaybackControl.onPrev?.invoke()
                updateNotification()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        PlaybackControl.castDeviceName = ""
        updateCastLocks()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        runCatching { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID) }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, getString(R.string.player_now_playing), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.player_playback_channel_description)
                setShowBadge(false)
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun actionIntent(action: String): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(this, action.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openPlayerIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildNotification(): Notification {
        val playing = PlaybackControl.isPlaying
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(PlaybackControl.title.ifBlank { "MyPlayer" })
            .setContentText(
                if (PlaybackControl.castActive) getString(R.string.player_casting_to, PlaybackControl.castDeviceName)
                else if (playing) getString(R.string.player_now_playing)
                else getString(R.string.player_paused)
            )
            .setContentIntent(openPlayerIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) getString(R.string.player_pause) else getString(R.string.player_resume), actionIntent(ACTION_TOGGLE))
            .addAction(android.R.drawable.ic_media_next, getString(R.string.player_next_track), actionIntent(ACTION_NEXT))
            .build()
    }
}
