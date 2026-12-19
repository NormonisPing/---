package com.example.honorpiano

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.pow

/**
 * 全局共享的三角钢琴 SoundPool 采样引擎：
 * 1. App 启动后在后台线程异步加载 assets/piano_samples/ 下的 OGG（优先）或 WAV 采样；
 * 2. 支持单层 (p_21.ogg ~ p_108.ogg) 与双力度层 (p_21_soft.ogg / p_21_hard.ogg) 自动识别；
 * 3. 若用户只放了部分采样（如每3/4半音抽样），自动就近匹配并做 ±半音变调。
 */
class PianoSynthEngine private constructor(appContext: Context) {

    companion object {
        @Volatile
        private var instance: PianoSynthEngine? = null

        fun getInstance(context: Context): PianoSynthEngine {
            return instance ?: synchronized(this) {
                instance ?: PianoSynthEngine(context.applicationContext).also { instance = it }
            }
        }

        fun preloadAsync(context: Context) {
            getInstance(context)
        }
    }

    private val soundPool: SoundPool
    private val softIds = ConcurrentHashMap<Int, Int>()
    private val hardIds = ConcurrentHashMap<Int, Int>()
    private val loadedPitchList = java.util.concurrent.CopyOnWriteArrayList<Int>()
    private val loadingStarted = AtomicBoolean(false)
    private val loadedCount = AtomicInteger(0)
    private val totalTargetCount = AtomicInteger(0)

    @Volatile
    var isReady: Boolean = false
        private set

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(16)
            .setAudioAttributes(attrs)
            .build()

        soundPool.setOnLoadCompleteListener { _, _, status ->
            if (status == 0) {
                val done = loadedCount.incrementAndGet()
                val total = totalTargetCount.get()
                if (total > 0 && done >= (total * 0.85).toInt()) {
                    isReady = true
                }
            }
        }

        startBackgroundPreload(appContext)
    }

    private fun startBackgroundPreload(context: Context) {
        if (!loadingStarted.compareAndSet(false, true)) return
        Thread {
            val am = context.assets
            val existingFiles = try {
                am.list("piano_samples")?.toSet() ?: emptySet()
            } catch (_: Throwable) {
                emptySet()
            }

            var planned = 0
            for (p in 21..108) {
                val softOgg = "p_${p}_soft.ogg"
                val hardOgg = "p_${p}_hard.ogg"
                val singleOgg = "p_${p}.ogg"
                val singleWav = "p_${p}.wav"

                var loadedThisPitch = false
                if (existingFiles.contains(softOgg) && existingFiles.contains(hardOgg)) {
                    try {
                        am.openFd("piano_samples/$softOgg").use { softIds[p] = soundPool.load(it, 1) }
                        am.openFd("piano_samples/$hardOgg").use { hardIds[p] = soundPool.load(it, 1) }
                        planned += 2
                        loadedThisPitch = true
                    } catch (_: Throwable) {}
                } else if (existingFiles.contains(singleOgg)) {
                    try {
                        am.openFd("piano_samples/$singleOgg").use { afd ->
                            val id = soundPool.load(afd, 1)
                            softIds[p] = id
                            hardIds[p] = id
                            planned += 1
                            loadedThisPitch = true
                        }
                    } catch (_: Throwable) {}
                } else if (existingFiles.contains(singleWav)) {
                    try {
                        am.openFd("piano_samples/$singleWav").use { afd ->
                            val id = soundPool.load(afd, 1)
                            softIds[p] = id
                            hardIds[p] = id
                            planned += 1
                            loadedThisPitch = true
                        }
                    } catch (_: Throwable) {}
                }

                if (loadedThisPitch) {
                    loadedPitchList.add(p)
                }
            }
            totalTargetCount.set(planned)
            if (planned == 0) {
                isReady = true
            }
        }.apply {
            name = "PianoSamplePreloader"
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
    }

    fun getLoadProgressText(): String {
        val total = totalTargetCount.get()
        if (total <= 0) return "采样就绪"
        val done = loadedCount.get().coerceAtMost(total)
        return if (done >= total) "OGG采样已就绪 ($total)" else "后台加载音色 $done/$total"
    }

    fun playNote(pitch: Int, durationSec: Float, volume: Float = 0.85f) {
        if (loadedPitchList.isEmpty()) return
        val clamped = pitch.coerceIn(21, 108)
        val nearest = loadedPitchList.minByOrNull { abs(it - clamped) } ?: return
        val targetMap = if (volume >= 0.72f) hardIds else softIds
        val sid = targetMap[nearest] ?: softIds[nearest] ?: return
        val semitoneDiff = clamped - nearest
        val rate = (2.0.pow(semitoneDiff / 12.0)).toFloat().coerceIn(0.5f, 2.0f)
        val vol = volume.coerceIn(0.1f, 1.0f)
        soundPool.play(sid, vol, vol, 1, 0, rate)
    }

    /**
     * 退出单曲播放页时不销毁全局预加载池，仅停止当前残留音尾（可选）
     */
    fun release() {
        // 全局单例保留已解码的 OGG 采样池，避免下次点歌重复等待加载
    }
}
