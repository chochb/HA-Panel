package io.github.chochb.hapanel

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper

// ab 3.2b1 (HA-Panel#48): plays a ToneSynth sound over the media path (like the touch sound and the 3.1b10 beep fix –
// Shelly Stargate mutes the notification stream on every boot). Own volume per sound via AudioTrack.setVolume,
// the Android media volume stays untouched.
object Tones {
    private val main = Handler(Looper.getMainLooper())
    private val cache = HashMap<String, ShortArray>()

    /** [volume] 0–100. "none" or 0 plays nothing. */
    fun play(id: String, volume: Int) {
        if (id == "none" || volume <= 0) return
        runCatching {
            val pcm = synchronized(cache) { cache.getOrPut(id) { ToneSynth.render(id) } }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(ToneSynth.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            track.write(pcm, 0, pcm.size)
            track.setVolume(volume.coerceIn(0, 100) / 100f)
            track.play()
            main.postDelayed({ runCatching { track.stop() }; runCatching { track.release() } },
                pcm.size * 1000L / ToneSynth.RATE + 300)
        }.onFailure { AppLog.add("Sprachassistent: Ton $id: ${it.message}") }
    }
}
