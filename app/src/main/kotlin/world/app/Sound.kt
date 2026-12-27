package world.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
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

    private val clickId = pool.load(context, R.raw.click, 1)
    private val dragId = pool.load(context, R.raw.drag, 1)
    private val flickId = pool.load(context, R.raw.flick, 1)

    /** 换形态：一声短促的“卡”。 */
    fun shapeSwitch(step: Int) {
        pool.play(clickId, 0.45f, 0.45f, 1, 0, 1f)
        pool.play(tones[step % tones.size], 0.20f, 0.18f, 1, 0, 1f)
    }

    /** 冲刺：一声拖拽的风。 */
    fun dash() {
        pool.play(flickId, 0.55f, 0.42f, 1, 0, 1.05f)
    }

    /** 嵌入成功：一个五声音阶的上行三音。 */
    fun fit(level: Int) {
        val base = level % 3
        pool.play(tones[base], 0.42f, 0.30f, 1, 0, 1f)
        pool.play(tones[(base + 2) % tones.size], 0.30f, 0.22f, 2, 0, 1.06f)
        pool.play(tones[(base + 4) % tones.size], 0.24f, 0.18f, 3, 0, 1.12f)
    }

    /** 形状不对，被顶回来。 */
    fun reject() {
        pool.play(dragId, 0.42f, 0.34f, 1, 0, 0.86f)
    }

    fun pulse() {
        pool.play(pulseId, 0.5f, 0.4f, 1, 0, 1f)
    }

    fun release() {
        pool.release()
    }
}