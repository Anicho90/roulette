package com.anicho.roulette

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** 바늘이 핀을 넘을 때 나는 '딸깍' 소리. 음원 파일 없이 코드로 생성합니다. */
class ClickSound(context: Context) {

    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).build()
    private var soundId = 0
    private var loaded = false
    private var lastNs = 0L

    init {
        val f = File(context.cacheDir, "click.wav")
        if (!f.exists()) writeClickWav(f)
        pool.setOnLoadCompleteListener { _, _, status -> loaded = status == 0 }
        soundId = pool.load(f.path, 1)
    }

    fun play(speed: Double) {
        if (!loaded) return
        val now = System.nanoTime()
        if (now - lastNs < 28_000_000L) return
        lastNs = now
        val rate = (0.9 + min(speed, 2000.0) / 2000.0 * 0.35).toFloat()
        pool.play(soundId, 0.9f, 0.9f, 1, 0, rate)
    }

    fun release() = pool.release()

    private fun writeClickWav(f: File) {
        val sr = 44100
        val n = (sr * 0.02).toInt()
        val rnd = Random(7)
        val pcm = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val v = 0.55 * sin(2 * PI * 3100 * t) * exp(-t / 0.0022) +
                    0.30 * (rnd.nextDouble() * 2 - 1) * exp(-t / 0.0012) +
                    0.35 * sin(2 * PI * 850 * t) * exp(-t / 0.006)
            pcm[i] = (v.coerceIn(-1.0, 1.0) * 30000).toInt().toShort()
        }
        val data = n * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + data); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(sr); b.putInt(sr * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(data)
        pcm.forEach { b.putShort(it) }
        f.writeBytes(b.array())
    }
}
