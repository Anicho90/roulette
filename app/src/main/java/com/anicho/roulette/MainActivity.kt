package com.anicho.roulette

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var wheel: RouletteView
    private lateinit var resultView: TextView
    private lateinit var click: ClickSound

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        click = ClickSound(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            fitsSystemWindows = true
        }

        resultView = TextView(this).apply {
            text = "휠을 스와이프해서 돌려 보세요"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(28), dp(16), dp(8))
        }
        root.addView(resultView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        wheel = RouletteView(this)
        root.addView(wheel, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val settings = Button(this).apply {
            text = "칸 설정"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setOnClickListener { openSettings() }
        }
        root.addView(settings, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(24), dp(4), dp(24), dp(20))
        })

        setContentView(root)

        wheel.labels = LabelStore.load(this)
        wheel.onSpinStart = {
            resultView.text = "두근두근…"
            resultView.setTextColor(0xFFB0BEC5.toInt())
        }
        wheel.onResult = { _, label ->
            resultView.text = label
            resultView.setTextColor(0xFFFFD54F.toInt())
            resultView.scaleX = 0.6f; resultView.scaleY = 0.6f
            resultView.animate().scaleX(1f).scaleY(1f).setDuration(350).start()
            wheel.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        wheel.onTick = { speed ->
            click.play(speed)
            if (speed < 1200) wheel.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    override fun onDestroy() {
        click.release()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // 칸 설정 화면
    // ------------------------------------------------------------------
    private fun openSettings() {
        val names = wheel.labels.toMutableList()
        val edits = ArrayList<EditText>()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val countLabel = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        val seek = SeekBar(this).apply { max = LabelStore.MAX - LabelStore.MIN }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun syncNames() {
            for (i in edits.indices) if (i < names.size) names[i] = edits[i].text.toString()
        }

        fun rebuild(n: Int) {
            syncNames()
            while (names.size < n) names.add((names.size + 1).toString())
            while (names.size > n) names.removeAt(names.size - 1)
            countLabel.text = "칸 개수: ${n}칸"
            list.removeAllViews()
            edits.clear()
            for (i in 0 until n) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(this).apply {
                    text = "${i + 1}."
                    minWidth = dp(36)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                })
                val et = EditText(this).apply {
                    setText(names[i])
                    hint = "칸 ${i + 1} 이름"
                    setSingleLine(true)
                    inputType = InputType.TYPE_CLASS_TEXT
                }
                edits.add(et)
                row.addView(et, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                list.addView(row)
            }
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) rebuild(p + LabelStore.MIN)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val stepRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val minus = Button(this).apply {
            text = "−"
            setOnClickListener {
                val n = (names.size - 1).coerceAtLeast(LabelStore.MIN)
                seek.progress = n - LabelStore.MIN; rebuild(n)
            }
        }
        val plus = Button(this).apply {
            text = "+"
            setOnClickListener {
                val n = (names.size + 1).coerceAtMost(LabelStore.MAX)
                seek.progress = n - LabelStore.MIN; rebuild(n)
            }
        }
        stepRow.addView(minus, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        stepRow.addView(plus, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        content.addView(countLabel)
        content.addView(seek, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(stepRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(list)

        seek.progress = names.size - LabelStore.MIN
        rebuild(names.size)

        AlertDialog.Builder(this)
            .setTitle("칸 설정")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("저장") { _, _ ->
                syncNames()
                val cleaned = names.mapIndexed { i, s -> s.trim().ifEmpty { (i + 1).toString() } }
                LabelStore.save(this, cleaned)
                wheel.labels = cleaned
                resultView.text = "휠을 스와이프해서 돌려 보세요"
                resultView.setTextColor(Color.WHITE)
            }
            .setNeutralButton("번호로 채우기") { _, _ ->
                val numbered = (1..names.size).map { it.toString() }
                LabelStore.save(this, numbered)
                wheel.labels = numbered
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val BG = 0xFF1B1F2A.toInt()
    }
}
