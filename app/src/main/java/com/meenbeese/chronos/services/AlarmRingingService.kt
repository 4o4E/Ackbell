package com.meenbeese.chronos.services

import android.app.*
import android.content.*
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.meenbeese.chronos.R
import com.meenbeese.chronos.activities.AlarmActivity
import com.meenbeese.chronos.data.AlarmData

/** Playback belongs to the service, not the lock-screen Activity lifecycle. */
class AlarmRingingService : Service() {
    private var audio: MediaPlayer? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) { stopSelf(startId); return START_NOT_STICKY }
        val name = intent.getStringExtra(AlarmActivity.EXTRA_LABEL).orEmpty().ifBlank { "闹钟" }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "闹钟响铃", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, AlarmActivity::class.java).putExtra(AlarmActivity.EXTRA_LABEL, name), immutable)
        val stop = PendingIntent.getService(this, 0, Intent(this, AlarmRingingService::class.java).setAction(STOP), immutable)
        val notice = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_ackbell).setContentTitle(name).setContentText("正在响铃").setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX).setFullScreenIntent(open, true).setContentIntent(open).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setOngoing(true).addAction(0,"停止响铃",stop)
        startForeground(ID, notice.build())
        stopPlayback()
        if (intent.getBooleanExtra("vibrate", true)) getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 650, 450), 0))
        intent.data?.let { uri ->
            val player = MediaPlayer(); audio = player
            fun report() { manager.notify(ID, notice.setContentText("铃声无法播放，请检查所选铃声").build()) }
            try {
                player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                player.setDataSource(this, uri); player.isLooping = true
                player.setOnPreparedListener { if (audio === it) it.start() }
                player.setOnErrorListener { _, _, _ -> report(); true }; player.prepareAsync()
            } catch (error: java.io.IOException) { report() } catch (error: SecurityException) { report() }
        }
        return START_NOT_STICKY
    }
    private fun stopPlayback() { audio?.release(); audio = null; getSystemService(Vibrator::class.java).cancel() }
    override fun onDestroy() { stopPlayback(); stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object {
        private const val ID = 7801; private const val CHANNEL = "ackbell-alarm"; private const val STOP = "ackbell.stop-ringing"
        fun start(context: Context, alarm: AlarmData) {
            ContextCompat.startForegroundService(context, Intent(context, AlarmRingingService::class.java).apply { data = alarm.sound?.let { Uri.parse(it.url) }; putExtra(AlarmActivity.EXTRA_LABEL, alarm.name); putExtra("vibrate", alarm.isVibrate) })
        }
    }
}
