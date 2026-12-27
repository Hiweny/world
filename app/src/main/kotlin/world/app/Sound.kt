package world.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import world.core.world.World

/**
 * 声音只有三样：环境低频、脉冲、以及被叫醒的 note 按五声音阶发声。
 * 全部是本地合成的短音，不联网、不依赖第三方素材。
 */
class Sound(context: Context) {

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(10)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .build()

    private val tones = intArrayOf(
        pool.load(context, R.raw.tone_0, 1),
        pool.load(context, R.raw.tone_1, 1),
        pool.load(context, R.raw.tone_2, 1),
        pool.load(context, R.raw.tone_3, 1),
        pool.load(context, R.raw.tone_4, 1),
        pool.load(context, R.raw.tone_5, 1)
    )
    private val pulseId = pool.load(context, R.raw.pulse, 1)
    private val ambientId = pool.load(context, R.raw.ambient, 1)

    private var ambientStream = 0
    private var lastToneAt = 0L
    private var budget = 0

    fun ambient() = startAmbient()

    fun startAmbient() {
        if (ambientStream == 0) {
            ambientStream = pool.play(ambientId, 0.34f, 0.34f, 0, -1, 1f)
        }
    }

    fun stopAmbient() {
        if (ambientStream != 0) {
            pool.stop(ambientStream)
            ambientStream = 0
        }
    }

    /** 一帧里最多响 3 个音，避免密集闪光变成噪音。 */
    fun flush(world: World) {
        budget = 3
        val now = System.currentTimeMillis()
        for (chime in world.chimes) {
            if (budget <= 0) break
            budget--
            val tone = tones[chime.pitch % tones.size]
            val rate = 0.94f + (chime.pitch % 3) * 0.04f
            pool.play(tone, 0.30f, 0.22f, 1, 0, rate)
            lastToneAt = now
        }
        if (now - lastToneAt > 0) Unit
    }

    fun pulse() {
        pool.play(pulseId, 0.5f, 0.4f, 1, 0, 1f)
    }

    fun release() {
        pool.release()
    }
}