package com.anicho.roulette

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 스프링 바늘(플래퍼)과 걸림 핀(페그)으로 멈추는 룰렛.
 *
 * 각도 단위는 모두 "도(degree)", 화면 위쪽(12시)이 0°, 시계 방향이 +.
 * - rot      : 휠 회전각
 * - omega    : 휠 각속도 (deg/s)
 * - needle   : 바늘 끝이 가리키는 각도 (휠 중심 기준, 0 = 정중앙)
 * - 핀 i 는 휠 위 i*seg 위치(칸 경계)에 있음
 */
class RouletteView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onResult: ((index: Int, label: String) -> Unit)? = null
    var onSpinStart: (() -> Unit)? = null
    /** 핀이 바늘을 통과할 때마다 호출 (현재 휠 속도 deg/s 전달) */
    var onTick: ((speed: Double) -> Unit)? = null

    var labels: List<String> = (1..8).map { it.toString() }
        set(value) {
            field = if (value.size >= 2) value else listOf("1", "2")
            spinning = false
            omega = 0.0
            pegSide = IntArray(field.size)
            initPegSides()
            invalidate()
        }

    // ---------- 물리 상수 ----------
    private companion object {
        const val SUBSTEP = 1.0 / 600.0
        const val SPRING_K = 900.0        // 바늘 스프링 강성 (1/s²)
        const val SPRING_C = 15.0         // 바늘 감쇠
        const val COUPLING = 45.0         // 바늘이 휠을 밀어내는 힘 (deg/s² per deg)
        const val FRICTION_CONST = 25.0   // 휠 일정 마찰 (deg/s²)
        const val FRICTION_LINEAR = 0.45  // 휠 속도 비례 마찰 (1/s)
        const val MAX_OMEGA = 2600.0
        const val MIN_SPIN = 150.0        // 이보다 느리게 놓으면 '돌리기'로 치지 않음
        val PALETTE = intArrayOf(
            0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
            0xFF00ACC1.toInt(), 0xFF1E88E5.toInt(), 0xFF5E35B1.toInt(), 0xFFD81B60.toInt(),
            0xFF7CB342.toInt(), 0xFF00897B.toInt(), 0xFF3949AB.toInt(), 0xFF8E24AA.toInt()
        )
    }

    // ---------- 상태 ----------
    private var rot = 0.0
    private var omega = 0.0
    private var needle = 0.0
    private var needleVel = 0.0
    private var pegSide = IntArray(labels.size)
    private var dragging = false
    private var spinning = false
    private var settleTime = 0.0
    private var animating = false
    private var lastFrameNs = 0L
    private var pendingTicks = 0

    // 드래그
    private var lastTouchAngle = 0.0
    private var dragAngle = 0.0
    private val sampleT = ArrayList<Long>()
    private val sampleA = ArrayList<Double>()

    // ---------- 기하 ----------
    private var cx = 0f
    private var cy = 0f
    private var radius = 1f
    private val count get() = labels.size
    private val seg get() = 360.0 / count
    private val pegRingR get() = radius * 0.95f
    private val pegR get() = radius * 0.026f
    private val tipR get() = radius * 0.925f
    private val needlePivotY get() = cy - radius * 1.28f
    /** 핀과 바늘 끝이 닿는 반폭 (deg) */
    private val pegHalfDeg get() = Math.toDegrees(((pegR + radius * 0.008f) / pegRingR).toDouble())
    /** 바늘이 이 각도까지 밀리면 핀이 넘어감 (deg) */
    private val passDeg get() = min(seg * 0.5, 8.0)

    // ---------- 페인트 ----------
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
        isFakeBoldText = true
        setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
    }
    private val oval = RectF()
    private val path = Path()

    init {
        initPegSides()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        radius = min(w * 0.44f, h / 2.6f)
        cx = w / 2f
        cy = h / 2f + radius * 0.18f
    }

    // =====================================================================
    // 물리
    // =====================================================================

    private fun initPegSides() {
        for (i in 0 until count) {
            pegSide[i] = if (wrap180(rot + i * seg) < 0) -1 else 1
        }
    }

    private fun step(dt: Double) {
        if (!dragging) {
            val dec = FRICTION_CONST + FRICTION_LINEAR * abs(omega)
            omega = if (abs(omega) <= dec * dt) 0.0 else omega - sign(omega) * dec * dt
            rot += omega * dt
        }
        rot = wrap360(rot)

        // 바늘: 스프링-감쇠 자유 운동
        needleVel += (-SPRING_K * needle - SPRING_C * needleVel) * dt
        needle += needleVel * dt

        // 핀과의 접촉 (핀은 바늘을 '통과'할 수 없고 밀어낸다)
        val s = seg
        val pw = pegHalfDeg
        val pass = passDeg
        var contact = false
        for (i in 0 until count) {
            val a = wrap180(rot + i * s)
            if (abs(a) > 60.0) {
                pegSide[i] = if (a < 0) -1 else 1
                continue
            }
            if (pegSide[i] < 0) {
                // 핀이 바늘의 반시계 쪽에 있음 → 시계 방향으로 밀어냄
                if (a >= pass) {
                    pegSide[i] = 1            // 바늘 끝이 핀을 넘어감 (딸깍)
                    needle = a - pw
                    needleVel = 0.0
                    pendingTicks++
                } else if (a + pw > needle) {
                    needle = a + pw
                    needleVel = omega
                    contact = true
                }
            } else {
                // 핀이 바늘의 시계 쪽에 있음 (휠이 거꾸로 돌 때)
                if (a <= -pass) {
                    pegSide[i] = -1
                    needle = a + pw
                    needleVel = 0.0
                    pendingTicks++
                } else if (a - pw < needle) {
                    needle = a - pw
                    needleVel = omega
                    contact = true
                }
            }
        }
        // 휘어진 바늘의 스프링 힘이 핀을 통해 휠을 되밀어냄
        if (contact && !dragging) {
            omega -= COUPLING * needle * dt
        }

        if (spinning && !dragging) {
            if (abs(omega) < 0.8 && abs(needleVel) < 3.0) settleTime += dt else settleTime = 0.0
            if (settleTime > 0.4) {
                spinning = false
                val idx = currentIndex()
                post { onResult?.invoke(idx, labels[idx]) }
            }
        }
    }

    private fun currentIndex(): Int {
        val top = wrap360(-rot)
        return (floor(top / seg).toInt()).coerceIn(0, count - 1)
    }

    private fun startAnim() {
        if (!animating) {
            animating = true
            lastFrameNs = System.nanoTime()
            postInvalidateOnAnimation()
        }
    }

    // =====================================================================
    // 터치 (스와이프로 돌리기)
    // =====================================================================

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = e.x - cx
        val dy = e.y - cy
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hypot(dx, dy) > radius * 1.15f) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                spinning = false
                settleTime = 0.0
                omega = 0.0
                lastTouchAngle = angleOf(dx, dy)
                dragAngle = 0.0
                sampleT.clear(); sampleA.clear()
                addSample(e.eventTime)
                startAnim()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val ang = angleOf(dx, dy)
                if (hypot(dx, dy) > radius * 0.12f) {
                    val d = wrap180(ang - lastTouchAngle)
                    rot += d
                    dragAngle += d
                }
                lastTouchAngle = ang
                addSample(e.eventTime)
                omega = velocity(e.eventTime)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                addSample(e.eventTime)
                dragging = false
                omega = velocity(e.eventTime).coerceIn(-MAX_OMEGA, MAX_OMEGA)
                if (abs(omega) >= MIN_SPIN) {
                    spinning = true
                    onSpinStart?.invoke()
                }
                settleTime = 0.0
                startAnim()
                return true
            }
        }
        return false
    }

    private fun addSample(t: Long) {
        sampleT.add(t); sampleA.add(dragAngle)
        while (sampleT.size > 2 && t - sampleT[0] > 100) {
            sampleT.removeAt(0); sampleA.removeAt(0)
        }
    }

    /** 최근 100ms 동안의 평균 각속도 (deg/s) */
    private fun velocity(now: Long): Double {
        var first = -1
        for (i in sampleT.indices) if (now - sampleT[i] <= 100) { first = i; break }
        if (first < 0 || first >= sampleT.size - 1) return 0.0
        val dt = (sampleT.last() - sampleT[first]) / 1000.0
        if (dt <= 0.0) return 0.0
        return (sampleA.last() - sampleA[first]) / dt
    }

    private fun angleOf(dx: Float, dy: Float): Double =
        Math.toDegrees(atan2(dx.toDouble(), (-dy).toDouble()))

    // =====================================================================
    // 그리기
    // =====================================================================

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (animating) {
            val now = System.nanoTime()
            var t = ((now - lastFrameNs) / 1e9).coerceIn(0.0, 0.05)
            lastFrameNs = now
            while (t > 1e-7) {
                val h = min(t, SUBSTEP)
                step(h)
                t -= h
            }
            if (pendingTicks > 0) {
                pendingTicks = 0
                onTick?.invoke(abs(omega))
            }
            if (!dragging && !spinning && abs(omega) < 1e-3 && abs(needleVel) < 0.02) {
                animating = false
            }
        }

        drawWheel(c)
        drawHub(c)
        drawNeedle(c)

        if (animating) postInvalidateOnAnimation()
    }

    private fun drawWheel(c: Canvas) {
        val inner = radius * 0.90f
        // 그림자
        fill.shader = null
        fill.color = 0x55000000
        c.drawCircle(cx, cy + radius * 0.03f, radius * 1.01f, fill)

        c.save()
        c.rotate(rot.toFloat(), cx, cy)

        // 테두리 (나무 + 금색 링)
        fill.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(0xFF8D5524.toInt(), 0xFF6B3E1A.toInt(), 0xFF4A2A10.toInt()),
            floatArrayOf(0.85f, 0.95f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, radius, fill)
        fill.shader = null
        stroke.color = 0xFFE0B252.toInt()
        stroke.strokeWidth = radius * 0.012f
        c.drawCircle(cx, cy, radius - stroke.strokeWidth / 2, stroke)
        c.drawCircle(cx, cy, inner, stroke)

        // 칸
        oval.set(cx - inner, cy - inner, cx + inner, cy + inner)
        val s = seg.toFloat()
        for (i in 0 until count) {
            fill.color = colorFor(i)
            c.drawArc(oval, -90f + i * s, s + 0.4f, true, fill)
        }
        // 칸 경계선
        stroke.color = 0xCCFFFFFF.toInt()
        stroke.strokeWidth = radius * 0.008f
        for (i in 0 until count) {
            val r = Math.toRadians(i * seg)
            c.drawLine(cx, cy, cx + inner * sin(r).toFloat(), cy - inner * cos(r).toFloat(), stroke)
        }

        // 글자
        val halfRad = Math.toRadians(seg / 2)
        val chord = 2 * inner * 0.6f * sin(min(halfRad, PI / 2)).toFloat()
        textPaint.textSize = min(radius * 0.11f, chord * 0.55f).coerceAtLeast(radius * 0.035f)
        val maxLen = inner * 0.62f
        for (i in 0 until count) {
            val mid = (i + 0.5) * seg
            c.save()
            c.rotate((mid - 90).toFloat(), cx, cy)
            val text = TextUtils.ellipsize(labels[i], textPaint, maxLen, TextUtils.TruncateAt.END).toString()
            c.drawText(text, cx + inner * 0.9f, cy + textPaint.textSize * 0.35f, textPaint)
            c.restore()
        }

        // 걸림 핀
        val pr = pegR
        for (i in 0 until count) {
            val r = Math.toRadians(i * seg)
            val px = cx + pegRingR * sin(r).toFloat()
            val py = cy - pegRingR * cos(r).toFloat()
            fill.shader = null
            fill.color = 0x66000000
            c.drawCircle(px + pr * 0.2f, py + pr * 0.3f, pr, fill)
            fill.shader = RadialGradient(
                px - pr * 0.35f, py - pr * 0.35f, pr * 1.4f,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFC9CCD1.toInt(), 0xFF6E7378.toInt()),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
            c.drawCircle(px, py, pr, fill)
        }
        fill.shader = null
        c.restore()
    }

    private fun drawHub(c: Canvas) {
        val r = radius * 0.13f
        fill.shader = RadialGradient(
            cx - r * 0.3f, cy - r * 0.3f, r * 1.3f,
            intArrayOf(0xFFFFF3C4.toInt(), 0xFFE0B252.toInt(), 0xFF8A6420.toInt()),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r, fill)
        fill.shader = null
        fill.color = 0xFF5A3E12.toInt()
        c.drawCircle(cx, cy, r * 0.25f, fill)
    }

    private fun drawNeedle(c: Canvas) {
        val px = cx
        val py = needlePivotY
        val nr = Math.toRadians(needle)
        val tx = cx + tipR * sin(nr).toFloat()
        val ty = cy - tipR * cos(nr).toFloat()
        val len = hypot(tx - px, ty - py)
        val ux = (tx - px) / len
        val uy = (ty - py) / len
        val nx = -uy
        val ny = ux

        // 받침대
        val bw = radius * 0.2f
        val bh = radius * 0.08f
        fill.shader = LinearGradient(
            0f, py - bh * 1.4f, 0f, py,
            0xFF4A4F57.toInt(), 0xFF22252A.toInt(), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(px - bw, py - bh * 1.4f, px + bw, py - bh * 0.2f, bh * 0.3f, bh * 0.3f, fill)
        fill.shader = null

        // 스프링 두 개 (받침대 양쪽 → 바늘 몸통)
        val ax = px + ux * len * 0.38f
        val ay = py + uy * len * 0.38f
        drawSpring(c, px - bw * 0.85f, py - bh * 0.25f, ax - nx * radius * 0.018f, ay - ny * radius * 0.018f)
        drawSpring(c, px + bw * 0.85f, py - bh * 0.25f, ax + nx * radius * 0.018f, ay + ny * radius * 0.018f)

        // 바늘 (끝이 가늘어지는 판)
        val wBase = radius * 0.045f
        val wTip = radius * 0.01f
        path.reset()
        path.moveTo(px + nx * wBase, py + ny * wBase)
        path.lineTo(tx + nx * wTip, ty + ny * wTip)
        path.lineTo(tx + ux * wTip * 1.5f, ty + uy * wTip * 1.5f)
        path.lineTo(tx - nx * wTip, ty - ny * wTip)
        path.lineTo(px - nx * wBase, py - ny * wBase)
        path.close()
        fill.color = 0x55000000
        c.save(); c.translate(radius * 0.01f, radius * 0.02f); c.drawPath(path, fill); c.restore()
        fill.shader = LinearGradient(
            px - nx * wBase, py - ny * wBase, px + nx * wBase, py + ny * wBase,
            0xFFB71C1C.toInt(), 0xFFFF5252.toInt(), Shader.TileMode.CLAMP
        )
        c.drawPath(path, fill)
        fill.shader = null

        // 축 나사
        fill.shader = RadialGradient(
            px - wBase * 0.3f, py - wBase * 0.3f, wBase * 1.4f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFB0B4BA.toInt(), 0xFF50555B.toInt()),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(px, py, wBase * 1.1f, fill)
        fill.shader = null
    }

    private fun drawSpring(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        val dx = x2 - x1
        val dy = y2 - y1
        val l = sqrt(dx * dx + dy * dy)
        if (l < 1f) return
        val ux = dx / l
        val uy = dy / l
        val amp = radius * 0.022f
        val coils = 7
        path.reset()
        path.moveTo(x1, y1)
        val lead = 0.1f
        path.lineTo(x1 + dx * lead, y1 + dy * lead)
        val n = coils * 2
        for (k in 1..n) {
            val f = lead + (1 - 2 * lead) * (k - 0.5f) / n
            val side = if (k % 2 == 0) -1f else 1f
            path.lineTo(x1 + dx * f - uy * amp * side, y1 + dy * f + ux * amp * side)
        }
        path.lineTo(x1 + dx * (1 - lead), y1 + dy * (1 - lead))
        path.lineTo(x2, y2)
        stroke.color = 0xFFCFD3D8.toInt()
        stroke.strokeWidth = radius * 0.009f
        stroke.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, stroke)
    }

    private fun colorFor(i: Int): Int {
        val n = PALETTE.size
        var idx = i % n
        // 마지막 칸과 첫 칸이 같은 색이 되지 않도록
        if (i == count - 1 && count > 1 && idx == 0) idx = n / 2
        return PALETTE[idx]
    }

    private fun wrap360(x: Double): Double = ((x % 360.0) + 360.0) % 360.0
    private fun wrap180(x: Double): Double {
        val w = wrap360(x)
        return if (w > 180.0) w - 360.0 else w
    }
}
