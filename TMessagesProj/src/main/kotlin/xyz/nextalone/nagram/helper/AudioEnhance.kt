package xyz.nextalone.nagram.helper

import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import xyz.nextalone.nagram.NaConfig

/** One owner per microphone capture, including each resume after a pause. */
class AudioEnhance {
    companion object {
        /** Shared entry point for callers that explicitly manage a single recording. */
        @JvmField val INSTANCE = AudioEnhance()
    }

    var automaticGainControl: AutomaticGainControl? = null
    var acousticEchoCanceler: AcousticEchoCanceler? = null
    var noiseSuppressor: NoiseSuppressor? = null

    @JvmOverloads
    fun initVoiceEnhance(audioRecord: AudioRecord, usePlatformNoiseSuppressor: Boolean = true) {
        releaseVoiceEnhance()
        if (!NaConfig.noiseSuppressAndVoiceEnhance.Bool()) return
        val sessionId = runCatching { audioRecord.audioSessionId }.getOrNull() ?: return
        if (sessionId <= 0) return
        automaticGainControl = enable {
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(sessionId) else null
        }
        acousticEchoCanceler = enable {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sessionId) else null
        }
        if (usePlatformNoiseSuppressor) {
            noiseSuppressor = enable {
                if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sessionId) else null
            }
        }
    }

    // An unavailable effect must not prevent recording or enabling the other effects.
    private inline fun <T : AudioEffect> enable(create: () -> T?): T? {
        val effect = runCatching(create).getOrNull() ?: return null
        if (runCatching { effect.setEnabled(true) }.getOrNull() == AudioEffect.SUCCESS) return effect
        runCatching { effect.release() }
        return null
    }

    fun releaseVoiceEnhance() {
        runCatching { automaticGainControl?.release() }
        runCatching { acousticEchoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        automaticGainControl = null
        acousticEchoCanceler = null
        noiseSuppressor = null
    }

    fun isAvailable(): Boolean {
        return AutomaticGainControl.isAvailable() || NoiseSuppressor.isAvailable() || AcousticEchoCanceler.isAvailable()
    }
}
