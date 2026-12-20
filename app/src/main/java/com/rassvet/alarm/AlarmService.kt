package com.rassvet.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import kotlin.math.PI
import kotlin.math.sin

class AlarmService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var audioTrack: AudioTrack? = null
    private var toneThread: Thread? = null
    @Volatile private var isPlayingSound = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RINGING -> {
                acquireWakeLock()
                startForeground(NOTIFICATION_ID, buildAlarmNotification("Пора просыпаться"))
                startVibration(strongPattern = true)
                startRisingSynthAlarm()
                launchAlarmActivity(phase = AlarmActivity.PHASE_RINGING)
            }

            ACTION_MUTE_KEEP_VIBRATION -> {
                stopSoundOnly()
                // Переходим к Фазе 2: мягкая циклическая вибрация каждые ~1.5 сек до победы
                startVibration(strongPattern = false)
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(
                    NOTIFICATION_ID,
                    buildAlarmNotification("Пройдите мини-игры, чтобы выключить вибрацию")
                )
            }

            ACTION_STOP_ALL -> {
                stopSoundOnly()
                stopVibration()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "RassvetAlarm::AlarmWakeLock"
        ).apply {
            acquire(15 * 60 * 1000L) // страховка до 15 минут
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    private fun getVibrator(): Vibrator {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    private fun startVibration(strongPattern: Boolean) {
        val vibrator = getVibrator()
        if (!vibrator.hasVibrator()) return

        // Повторяющиеся паттерны (repeat = 0 означает бесконечный цикл до cancel())
        val timings = if (strongPattern) {
            longArrayOf(0, 350, 180, 350, 500)
        } else {
            longArrayOf(0, 160, 120, 160, 1060) // цикл ~1.5 сек во время мини-игр
        }
        val amplitudes = if (strongPattern) {
            intArrayOf(0, 255, 0, 255, 0)
        } else {
            intArrayOf(0, 180, 0, 180, 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val effect = VibrationEffect.createWaveform(timings, amplitudes, 0)
            vibrator.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(timings, 0)
        }
    }

    private fun stopVibration() {
        try {
            getVibrator().cancel()
        } catch (_: Exception) {}
    }

    /**
     * Синтезирует мягкий нарастающий будильник прямо через AudioTrack (без внешних mp3).
     */
    private fun startRisingSynthAlarm() {
        if (isPlayingSound) return
        isPlayingSound = true

        toneThread = Thread {
            val sampleRate = 22050
            val chunkSamples = sampleRate / 10 // 100 мс
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chunkSamples * 2)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            audioTrack = track
            val buffer = ShortArray(chunkSamples)
            val freqs = doubleArrayOf(523.25, 659.25, 783.99) // C5, E5, G5
            val startTime = System.currentTimeMillis()
            var sampleIndex = 0L

            try {
                track.play()
                while (isPlayingSound) {
                    val elapsedSec = (System.currentTimeMillis() - startTime) / 1000.0
                    val ramp = (elapsedSec / 28.0).coerceIn(0.12, 1.0) // плавный рост за 28 сек

                    for (i in buffer.indices) {
                        val t = (sampleIndex + i).toDouble() / sampleRate
                        val cyclePos = t % 1.4
                        var sample = 0.0

                        // 3 мягких ноты в цикле 1.4 сек
                        for (n in freqs.indices) {
                            val noteStart = n * 0.16
                            val dt = cyclePos - noteStart
                            if (dt >= 0.0 && dt < 0.36) {
                                val env = when {
                                    dt < 0.025 -> dt / 0.025
                                    else -> (1.0 - (dt - 0.025) / 0.335).coerceAtLeast(0.0)
                                }
                                sample += sin(2.0 * PI * freqs[n] * t) * env * 0.55
                            }
                        }
                        buffer[i] = (sample * ramp * Short.MAX_VALUE).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            .toShort()
                    }
                    sampleIndex += buffer.size
                    track.write(buffer, 0, buffer.size)
                }
            } catch (_: Exception) {
            } finally {
                try {
                    track.stop()
                    track.release()
                } catch (_: Exception) {}
                audioTrack = null
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun stopSoundOnly() {
        isPlayingSound = false
        try {
            toneThread?.interrupt()
        } catch (_: Exception) {}
        toneThread = null
        try {
            audioTrack?.pause()
            audioTrack?.flush()
        } catch (_: Exception) {}
    }

    private fun launchAlarmActivity(phase: Int) {
        val fullScreenIntent = Intent(this, AlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(AlarmActivity.EXTRA_PHASE, phase)
        }
        startActivity(fullScreenIntent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Будильник «Рассвет»",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Сигнал будильника поверх экрана блокировки"
                setSound(null, null) // звук генерируется через AudioTrack
                enableVibration(false) // вибрацией управляем вручную через Vibrator
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildAlarmNotification(text: String): Notification {
        val fullScreenIntent = Intent(this, AlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val fullScreenPending = PendingIntent.getActivity(
            this,
            2001,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_alarm)
            .setContentTitle("Рассвет — Будильник")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreenPending, true)
            .setContentIntent(fullScreenPending)
            .build()
    }

    override fun onDestroy() {
        stopSoundOnly()
        stopVibration()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "rassvet_alarm_channel"
        const val NOTIFICATION_ID = 7001

        const val ACTION_START_RINGING = "com.rassvet.alarm.START_RINGING"
        const val ACTION_MUTE_KEEP_VIBRATION = "com.rassvet.alarm.MUTE_KEEP_VIBRATION"
        const val ACTION_STOP_ALL = "com.rassvet.alarm.STOP_ALL"
    }
}
