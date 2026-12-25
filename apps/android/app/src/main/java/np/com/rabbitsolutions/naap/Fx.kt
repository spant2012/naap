package np.com.rabbitsolutions.naap

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Small sounds and buzzes. Sounds are made in code, so nothing is downloaded. */
object Fx {
    private var tick: AudioTrack? = null
    private var chime: AudioTrack? = null
    var sound = true
    var haptic = true

    fun init(c: Context) {
        val st = Store(c); sound = st.sound; haptic = st.haptic; Units.land = st.land
        if (tick == null) tick = tone(floatArrayOf(2400f), 0.035f, 0.35f)
        if (chime == null) chime = tone(floatArrayOf(1320f, 1760f), 0.16f, 0.25f)
    }

    private fun tone(freqs: FloatArray, secs: Float, vol: Float): AudioTrack? = try {
        val rate = 44100; val n = (rate * secs).toInt()
        val pcm = ShortArray(n) { i ->
            val t = i / rate.toFloat()
            var v = 0f
            freqs.forEachIndexed { k, f -> val start = k * secs * 0.35f; if (t >= start) v += sin(2 * PI * f * (t - start)).toFloat() * exp(-(t - start) * 38f / (secs * 10)).toFloat() }
            (v / freqs.size * vol * Short.MAX_VALUE).toInt().toShort()
        }
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build().apply { write(pcm, 0, n) }
    } catch (e: Exception) { null }

    private fun play(t: AudioTrack?) {
        if (!sound || t == null) return
        try { t.stop(); t.reloadStaticData(); t.play() } catch (e: Exception) {}
    }

    /** A point was placed. */
    fun place(v: View) { play(tick); if (haptic) v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    /** The aim just became steady. */
    fun snap(v: View) { if (haptic) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    /** A shape closed or a measurement finished. */
    fun done(v: View) {
        play(chime)
        if (!haptic) return
        if (Build.VERSION.SDK_INT >= 30) v.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        else v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    fun tap(v: View) { if (haptic) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
}
