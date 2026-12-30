package io.github.chochb.hapanel

import android.media.MediaPlayer
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer

// Only this player session. Session 0 would affect the entire output mix.
internal fun speechEnhancer(player: MediaPlayer, db: Int): LoudnessEnhancer? {
    if (db <= 0) return null
    var effect: LoudnessEnhancer? = null
    return try {
        val session = player.audioSessionId
        if (session <= 0) return null
        val enhancer = LoudnessEnhancer(session)
        effect = enhancer
        enhancer.setTargetGain(db.coerceAtMost(15) * 100) // millibels
        check(enhancer.setEnabled(true) == AudioEffect.SUCCESS)
        enhancer
    } catch (e: RuntimeException) {
        runCatching { effect?.release() }
        AppLog.add("Sprachverstärkung nicht verfügbar: ${e.javaClass.simpleName}")
        null
    }
}
