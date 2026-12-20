package com.rassvet.alarm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var timePicker: TimePicker
    private lateinit var alarmSwitch: Switch
    private lateinit var tvNowClock: TextView
    private lateinit var tvCountdown: TextView
    private lateinit var tvMathValue: TextView
    private lateinit var tvMemValue: TextView
    private lateinit var btnTestNow: Button

    private var config = AlarmConfig()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val clockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* продолжаем работу в любом случае */ }

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateClockAndCountdown()
            uiHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        config = AlarmPrefs.load(this)

        timePicker = findViewById(R.id.timePicker)
        alarmSwitch = findViewById(R.id.alarmSwitch)
        tvNowClock = findViewById(R.id.tvNowClock)
        tvCountdown = findViewById(R.id.tvCountdown)
        tvMathValue = findViewById(R.id.tvMathValue)
        tvMemValue = findViewById(R.id.tvMemValue)
        btnTestNow = findViewById(R.id.btnTestNow)

        timePicker.setIs24HourView(true)
        timePicker.hour = config.hour
        timePicker.minute = config.minute
        alarmSwitch.isChecked = config.enabled

        requestNeededPermissions()
        bindControls()
        renderDifficulty()
        updateClockAndCountdown()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(tickRunnable)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(tickRunnable)
    }

    private fun requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun ensureExactAlarmPermission(): Boolean {
        if (AlarmScheduler.canScheduleExact(this)) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Toast.makeText(
                this,
                "Разрешите «Будильники и напоминания» для точного срабатывания",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
        return false
    }

    private fun bindControls() {
        timePicker.setOnTimeChangedListener { _, hourOfDay, minute ->
            config = config.copy(hour = hourOfDay, minute = minute)
            AlarmPrefs.save(this, config)
            if (config.enabled) {
                AlarmScheduler.schedule(this, config)
            }
            updateClockAndCountdown()
        }

        alarmSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && !ensureExactAlarmPermission()) {
                alarmSwitch.isChecked = false
                return@setOnCheckedChangeListener
            }
            config = config.copy(enabled = isChecked)
            AlarmPrefs.save(this, config)
            if (isChecked) {
                AlarmScheduler.schedule(this, config)
                Toast.makeText(
                    this,
                    String.format("Будильник установлен на %02d:%02d", config.hour, config.minute),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                AlarmScheduler.cancel(this)
            }
            updateClockAndCountdown()
        }

        findViewById<Button>(R.id.btnMathMinus).setOnClickListener {
            config = config.copy(mathCount = (config.mathCount - 1).coerceAtLeast(2))
            AlarmPrefs.save(this, config)
            renderDifficulty()
        }
        findViewById<Button>(R.id.btnMathPlus).setOnClickListener {
            config = config.copy(mathCount = (config.mathCount + 1).coerceAtMost(5))
            AlarmPrefs.save(this, config)
            renderDifficulty()
        }
        findViewById<Button>(R.id.btnMemMinus).setOnClickListener {
            config = config.copy(memoryRounds = (config.memoryRounds - 1).coerceAtLeast(1))
            AlarmPrefs.save(this, config)
            renderDifficulty()
        }
        findViewById<Button>(R.id.btnMemPlus).setOnClickListener {
            config = config.copy(memoryRounds = (config.memoryRounds + 1).coerceAtMost(3))
            AlarmPrefs.save(this, config)
            renderDifficulty()
        }

        btnTestNow.setOnClickListener {
            val intent = Intent(this, AlarmService::class.java).apply {
                action = AlarmService.ACTION_START_RINGING
            }
            ContextCompat.startForegroundService(this, intent)
        }
    }

    private fun renderDifficulty() {
        tvMathValue.text = config.mathCount.toString()
        tvMemValue.text = config.memoryRounds.toString()
    }

    private fun updateClockAndCountdown() {
        tvNowClock.text = clockFormat.format(Date())
        if (!config.enabled) {
            tvCountdown.text = "Будильник выключен"
            return
        }
        val targetMillis = AlarmScheduler.nextTriggerMillis(config.hour, config.minute)
        val diffSec = ((targetMillis - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        val h = diffSec / 3600
        val m = (diffSec % 3600) / 60
        val s = diffSec % 60
        tvCountdown.text = when {
            h > 0 -> String.format("Осталось: %d ч %d мин %02d сек", h, m, s)
            m > 0 -> String.format("Осталось: %d мин %02d сек", m, s)
            else -> String.format("Осталось: %d сек", s)
        }
    }
}
