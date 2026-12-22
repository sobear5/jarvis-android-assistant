package com.gravityassist.app.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/**
 * Full-duplex PCM audio engine for Gemini 4 Live:
 * - Captures 16kHz 16-bit LE mono PCM from microphone with hardware AEC (echo cancellation)
 * - Plays 24kHz 16-bit LE mono PCM streamed from Gemini 4 Live with instant barge-in flush
 */
class LiveAudioEngine(private val context: Context) {

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null

    private var captureJob: Job? = null
    private var playbackJob: Job? = null
    private val playbackQueue = LinkedBlockingQueue<ByteArray>(256)

    @Volatile
    private var isMuted: Boolean = false

    @Volatile
    private var isRunning: Boolean = false

    fun setMuted(muted: Boolean) {
        isMuted = muted
    }

    fun start(
        scope: CoroutineScope,
        onPcmChunk: (ByteArray) -> Unit,
        onInputLevel: (Float) -> Unit,
        onOutputLevel: (Float) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stop()

        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            onError("Microphone permission is required for Live Voice.")
            return false
        }

        // Configure audio routing for clear hands-free voice conversation
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = true
        }

        val record = createAudioRecordSafe()
        if (record == null) {
            onError("Could not initialize microphone audio input.")
            return false
        }
        audioRecord = record

        val track = createAudioTrackSafe()
        if (track == null) {
            releaseRecord()
            onError("Could not initialize audio playback output.")
            return false
        }
        audioTrack = track

        // Attach hardware echo cancellation & noise suppression when available
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        }

        isRunning = true

        // Start microphone capture loop (100ms chunks = 3200 bytes @ 16kHz 16-bit mono)
        captureJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(CAPTURE_CHUNK_BYTES)
            try {
                record.startRecording()
                while (isActive && isRunning) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        if (isMuted) {
                            onInputLevel(0f)
                        } else {
                            val chunk = buffer.copyOf(read)
                            onInputLevel(computeNormalizedRms(chunk))
                            onPcmChunk(chunk)
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } catch (e: Exception) {
                if (isRunning) {
                    onError("Microphone capture stopped: ${e.message ?: "audio error"}")
                }
            } finally {
                onInputLevel(0f)
            }
        }

        // Start speaker playback loop (24kHz 16-bit LE mono PCM)
        playbackJob = scope.launch(Dispatchers.IO) {
            try {
                track.play()
                while (isActive && isRunning) {
                    val pcm = playbackQueue.take()
                    if (!isRunning || pcm.isEmpty()) continue
                    onOutputLevel(computeNormalizedRms(pcm))
                    track.write(pcm, 0, pcm.size)
                    if (playbackQueue.isEmpty()) {
                        onOutputLevel(0f)
                    }
                }
            } catch (_: InterruptedException) {
                // Normal shutdown
            } catch (_: Exception) {
                // Ignore playback stop errors
            } finally {
                onOutputLevel(0f)
            }
        }

        return true
    }

    fun enqueueOutputPcm(pcm24k: ByteArray) {
        if (!isRunning || pcm24k.isEmpty()) return
        if (!playbackQueue.offer(pcm24k)) {
            playbackQueue.poll()
            playbackQueue.offer(pcm24k)
        }
    }

    /**
     * Immediately stops current speech output when the user interrupts (barge-in).
     */
    fun interruptPlayback() {
        playbackQueue.clear()
        runCatching {
            audioTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                    track.play()
                }
            }
        }
    }

    fun stop() {
        isRunning = false
        captureJob?.cancel()
        captureJob = null
        playbackJob?.cancel()
        playbackJob = null
        playbackQueue.clear()
        playbackQueue.offer(ByteArray(0)) // Wake up take() if blocked

        releaseRecord()
        releaseTrack()

        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun createAudioRecordSafe(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufferSize = maxOf(minBuf * 2, CAPTURE_CHUNK_BYTES * 2)

        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )

        for (source in sources) {
            try {
                val candidate = AudioRecord(
                    source,
                    INPUT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return candidate
                }
                candidate.release()
            } catch (_: SecurityException) {
                return null
            } catch (_: Exception) {
                // Try fallback source
            }
        }
        return null
    }

    private fun createAudioTrackSafe(): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null

        return try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUTPUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf * 2, 9600))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state == AudioTrack.STATE_INITIALIZED) track else {
                track.release()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun releaseRecord() {
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }

    private fun releaseTrack() {
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
    }

    private fun computeNormalizedRms(pcm16Le: ByteArray): Float {
        if (pcm16Le.size < 2) return 0f
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < pcm16Le.size) {
            val sample = (pcm16Le[i].toInt() and 0xFF) or (pcm16Le[i + 1].toInt() shl 8)
            val signed = sample.toShort().toDouble() / 32768.0
            sumSq += signed * signed
            count++
            i += 2
        }
        if (count == 0) return 0f
        val rms = sqrt(sumSq / count).toFloat()
        return (rms * 4.5f).coerceIn(0f, 1f)
    }

    companion object {
        const val INPUT_SAMPLE_RATE = 16_000
        const val OUTPUT_SAMPLE_RATE = 24_000
        private const val CAPTURE_CHUNK_BYTES = 3_200 // 100ms of 16kHz 16-bit mono PCM
    }
}
