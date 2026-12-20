package com.rassvet.alarm

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class AlarmActivity : AppCompatActivity() {

    private var currentPhase = PHASE_RINGING
    private var config = AlarmConfig()

    // Контейнеры фаз
    private lateinit var phaseRingingView: LinearLayout
    private lateinit var phaseGameView: LinearLayout
    private lateinit var phaseDoneView: LinearLayout

    // Элементы фазы 1
    private lateinit var tvRingTime: TextView
    private lateinit var btnMuteStartGame: Button

    // Элементы фазы 2
    private lateinit var tvGameStage: TextView
    private lateinit var gameProgress: ProgressBar
    private lateinit var mathContainer: LinearLayout
    private lateinit var memoryContainer: LinearLayout

    private lateinit var tvMathKicker: TextView
    private lateinit var tvMathExpression: TextView
    private lateinit var tvMathAnswer: TextView
    private lateinit var tvMathFeedback: TextView

    private lateinit var tvMemKicker: TextView
    private lateinit var tvMemInstruction: TextView
    private lateinit var tvMemFeedback: TextView
    private lateinit var memoryGrid: GridLayout
    private val tileButtons = mutableListOf<Button>()

    // Финал
    private lateinit var tvDoneWakeTime: TextView
    private lateinit var btnBackToSetup: Button

    // Игровое состояние
    private var mathSolved = 0
    private var currentAnswer = 0
    private var currentInput = ""
    private var problemMisses = 0
    private var mathLocked = false

    private var memRound = 0
    private var memSequence = listOf<Int>()
    private var memUserIndex = 0
    private var memAccepting = false

    private val handler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        setupLockScreenFlags()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alarm)

        config = AlarmPrefs.load(this)
        bindViews()
        blockBackButtonUntilDone()

        val startPhase = intent?.getIntExtra(EXTRA_PHASE, PHASE_RINGING) ?: PHASE_RINGING
        showPhase(startPhase)
    }

    private fun setupLockScreenFlags() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
    }

    private fun blockBackButtonUntilDone() {
        // Кнопка «Назад» и жест свайпа закрытия блокируются до полной победы
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentPhase == PHASE_DONE) {
                    finish()
                }
            }
        })
    }

    private fun bindViews() {
        phaseRingingView = findViewById(R.id.phaseRingingView)
        phaseGameView = findViewById(R.id.phaseGameView)
        phaseDoneView = findViewById(R.id.phaseDoneView)

        tvRingTime = findViewById(R.id.tvRingTime)
        btnMuteStartGame = findViewById(R.id.btnMuteStartGame)

        tvGameStage = findViewById(R.id.tvGameStage)
        gameProgress = findViewById(R.id.gameProgress)
        mathContainer = findViewById(R.id.mathContainer)
        memoryContainer = findViewById(R.id.memoryContainer)

        tvMathKicker = findViewById(R.id.tvMathKicker)
        tvMathExpression = findViewById(R.id.tvMathExpression)
        tvMathAnswer = findViewById(R.id.tvMathAnswer)
        tvMathFeedback = findViewById(R.id.tvMathFeedback)

        tvMemKicker = findViewById(R.id.tvMemKicker)
        tvMemInstruction = findViewById(R.id.tvMemInstruction)
        tvMemFeedback = findViewById(R.id.tvMemFeedback)
        memoryGrid = findViewById(R.id.memoryGrid)

        tvDoneWakeTime = findViewById(R.id.tvDoneWakeTime)
        btnBackToSetup = findViewById(R.id.btnBackToSetup)

        btnMuteStartGame.setOnClickListener {
            // Останавливаем только звук; циклическая вибрация продолжается в AlarmService
            val muteIntent = Intent(this, AlarmService::class.java).apply {
                action = AlarmService.ACTION_MUTE_KEEP_VIBRATION
            }
            ContextCompat.startForegroundService(this, muteIntent)
            startGames()
        }

        btnBackToSetup.setOnClickListener {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
            finish()
        }

        bindKeypad()
        bindMemoryTiles()
    }

    private fun showPhase(phase: Int) {
        currentPhase = phase
        phaseRingingView.visibility = if (phase == PHASE_RINGING) View.VISIBLE else View.GONE
        phaseGameView.visibility = if (phase == PHASE_GAME) View.VISIBLE else View.GONE
        phaseDoneView.visibility = if (phase == PHASE_DONE) View.VISIBLE else View.GONE

        if (phase == PHASE_RINGING) {
            tvRingTime.text = timeFormat.format(Date())
        } else if (phase == PHASE_DONE) {
            tvDoneWakeTime.text = "Время пробуждения: ${timeFormat.format(Date())}"
        }
    }

    private fun startGames() {
        mathSolved = 0
        memRound = 0
        currentInput = ""
        problemMisses = 0
        mathLocked = false

        mathContainer.visibility = View.VISIBLE
        memoryContainer.visibility = View.GONE
        showPhase(PHASE_GAME)
        nextMathProblem()
        updateProgress()
    }

    private fun updateProgress() {
        val total = (config.mathCount + config.memoryRounds).coerceAtLeast(1)
        val done = mathSolved + memRound
        gameProgress.max = total
        gameProgress.progress = done

        tvGameStage.text = if (mathSolved < config.mathCount) {
            "Раунд 1 из 2 · Примеры ($mathSolved/${config.mathCount})"
        } else {
            "Раунд 2 из 2 · Память ($memRound/${config.memoryRounds})"
        }
    }

    // ---------- Раунд 1: Примеры ----------
    private fun bindKeypad() {
        val keyIds = mapOf(
            R.id.key0 to "0", R.id.key1 to "1", R.id.key2 to "2", R.id.key3 to "3",
            R.id.key4 to "4", R.id.key5 to "5", R.id.key6 to "6", R.id.key7 to "7",
            R.id.key8 to "8", R.id.key9 to "9", R.id.keyBack to "back", R.id.keySubmit to "submit"
        )
        keyIds.forEach { (id, key) ->
            findViewById<Button>(id).setOnClickListener { handleKey(key) }
        }
    }

    private fun nextMathProblem() {
        val roll = Random.nextFloat()
        val expr: String
        val ans: Int
        when {
            roll < 0.42f -> {
                val a = Random.nextInt(12, 49)
                val b = Random.nextInt(11, 40)
                expr = "$a + $b"
                ans = a + b
            }
            roll < 0.78f -> {
                val a = Random.nextInt(32, 87)
                val b = Random.nextInt(12, a - 10)
                expr = "$a − $b"
                ans = a - b
            }
            else -> {
                val a = Random.nextInt(6, 16)
                val b = if (a > 10) Random.nextInt(3, 7) else Random.nextInt(4, 10)
                expr = "$a × $b"
                ans = a * b
            }
        }
        currentAnswer = ans
        currentInput = ""
        problemMisses = 0
        mathLocked = false

        tvMathKicker.text = "Пример ${mathSolved + 1} из ${config.mathCount}"
        tvMathExpression.text = expr
        tvMathAnswer.text = "Введи ответ"
        tvMathAnswer.setTextColor(getColor(R.color.text_muted))
        tvMathFeedback.text = ""
        updateProgress()
    }

    private fun handleKey(key: String) {
        if (currentPhase != PHASE_GAME || mathSolved >= config.mathCount || mathLocked) return

        when (key) {
            "back" -> {
                if (currentInput.isNotEmpty()) currentInput = currentInput.dropLast(1)
                updateAnswerLabel()
            }
            "submit" -> {
                val valNum = currentInput.toIntOrNull() ?: return
                if (valNum == currentAnswer) {
                    mathLocked = true
                    mathSolved++
                    tvMathFeedback.text = "Верно!"
                    tvMathFeedback.setTextColor(getColor(R.color.success))
                    updateProgress()
                    handler.postDelayed({
                        if (mathSolved >= config.mathCount) startMemoryStage() else nextMathProblem()
                    }, 520)
                } else {
                    problemMisses++
                    tvMathFeedback.setTextColor(getColor(R.color.warn))
                    if (problemMisses >= 2) {
                        mathLocked = true
                        tvMathFeedback.text = "Ничего страшного, вот новый пример"
                        handler.postDelayed({ nextMathProblem() }, 850)
                    } else {
                        tvMathFeedback.text = "Почти! Попробуй ещё раз"
                        currentInput = ""
                        updateAnswerLabel()
                    }
                }
            }
            else -> {
                if (currentInput.length < 4) {
                    currentInput += key
                    updateAnswerLabel()
                }
            }
        }
    }

    private fun updateAnswerLabel() {
        if (currentInput.isEmpty()) {
            tvMathAnswer.text = "Введи ответ"
            tvMathAnswer.setTextColor(getColor(R.color.text_muted))
        } else {
            tvMathAnswer.text = currentInput
            tvMathAnswer.setTextColor(getColor(R.color.text_primary))
        }
    }

    // ---------- Раунд 2: Память 3×3 ----------
    private fun bindMemoryTiles() {
        val ids = intArrayOf(
            R.id.tile0, R.id.tile1, R.id.tile2,
            R.id.tile3, R.id.tile4, R.id.tile5,
            R.id.tile6, R.id.tile7, R.id.tile8
        )
        ids.forEachIndexed { idx, id ->
            val btn = findViewById<Button>(id)
            tileButtons.add(btn)
            btn.setOnClickListener { handleTileTap(idx) }
        }
    }

    private fun startMemoryStage() {
        mathContainer.visibility = View.GONE
        memoryContainer.visibility = View.VISIBLE
        memRound = 0
        startMemoryRound()
    }

    private fun startMemoryRound() {
        val len = 4 + memRound // 1 раунд: 4 плитки, 2 раунд: 5 плиток
        val seq = mutableListOf<Int>()
        var last = -1
        repeat(len) {
            var next: Int
            do { next = Random.nextInt(0, 9) } while (next == last)
            seq.add(next)
            last = next
        }
        memSequence = seq
        memUserIndex = 0
        memAccepting = false

        tvMemKicker.text = "Память · раунд ${memRound + 1} из ${config.memoryRounds} ($len)"
        tvMemFeedback.text = ""
        updateProgress()
        playSequence()
    }

    private fun playSequence() {
        memAccepting = false
        tileButtons.forEach {
            it.isEnabled = false
            it.setBackgroundResource(R.drawable.bg_tile_idle)
        }
        tvMemInstruction.text = "Запомни порядок…"

        val stepDelay = 620L
        val litTime = 380L
        memSequence.forEachIndexed { i, tileIdx ->
            handler.postDelayed({
                tileButtons[tileIdx].setBackgroundResource(R.drawable.bg_tile_lit)
            }, 400L + i * stepDelay)
            handler.postDelayed({
                tileButtons[tileIdx].setBackgroundResource(R.drawable.bg_tile_idle)
            }, 400L + i * stepDelay + litTime)
        }

        handler.postDelayed({
            memAccepting = true
            memUserIndex = 0
            tileButtons.forEach { it.isEnabled = true }
            tvMemInstruction.text = "Повтори последовательность"
        }, 400L + memSequence.size * stepDelay + 120L)
    }

    private fun handleTileTap(idx: Int) {
        if (!memAccepting) return
        val expected = memSequence[memUserIndex]
        val btn = tileButtons[idx]

        if (idx == expected) {
            btn.setBackgroundResource(R.drawable.bg_tile_ok)
            handler.postDelayed({ btn.setBackgroundResource(R.drawable.bg_tile_idle) }, 240L)
            memUserIndex++

            if (memUserIndex >= memSequence.size) {
                memAccepting = false
                tileButtons.forEach { it.isEnabled = false }
                memRound++
                updateProgress()
                tvMemInstruction.text = "Отлично!"
                tvMemFeedback.setTextColor(getColor(R.color.success))
                tvMemFeedback.text = if (memRound >= config.memoryRounds) {
                    "Оба этапа пройдены!"
                } else {
                    "Переходим к следующему раунду…"
                }
                handler.postDelayed({
                    if (memRound >= config.memoryRounds) finishAll() else startMemoryRound()
                }, 850L)
            }
        } else {
            memAccepting = false
            tileButtons.forEach { it.isEnabled = false }
            btn.setBackgroundResource(R.drawable.bg_tile_err)
            tvMemInstruction.text = "Ошибся — покажу ещё раз"
            tvMemFeedback.setTextColor(getColor(R.color.warn))
            tvMemFeedback.text = "Прогресс сохранён"
            handler.postDelayed({
                btn.setBackgroundResource(R.drawable.bg_tile_idle)
                tvMemFeedback.text = ""
                playSequence()
            }, 1050L)
        }
    }

    private fun finishAll() {
        val stopIntent = Intent(this, AlarmService::class.java).apply {
            action = AlarmService.ACTION_STOP_ALL
        }
        startService(stopIntent)
        showPhase(PHASE_DONE)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PHASE = "extra_phase"
        const val PHASE_RINGING = 1
        const val PHASE_GAME = 2
        const val PHASE_DONE = 3
    }
}
