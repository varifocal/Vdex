package moe.n4tsu.dextop.display

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.Keep

/**
 * Minimal Shizuku (UID 2000) helper launched via `app_process` by [VdexDisplayHost]
 * to capture internal system playback audio (48 kHz, 16-bit stereo PCM) using
 * shell's `CAPTURE_AUDIO_OUTPUT` permission and write raw PCM frames to stdout.
 */
@Keep
object PrivilegedAudioCapture {
    private const val SAMPLE_RATE = 48_000
    private const val CHUNK_BYTES = 3840 // 20 ms of 48 kHz stereo 16-bit PCM

    @JvmStatic
    fun main(args: Array<String>) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(CHUNK_BYTES * 4)

        val sources = intArrayOf(
            MediaRecorder.AudioSource.REMOTE_SUBMIX,
            MediaRecorder.AudioSource.UNPROCESSED,
        )
        var recorder: AudioRecord? = null
        for (src in sources) {
            val candidate = runCatching {
                AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf,
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                break
            }
            runCatching { candidate?.release() }
        }
        val active = recorder ?: return
        val buf = ByteArray(CHUNK_BYTES)
        val out = System.out
        try {
            active.startRecording()
            while (!Thread.currentThread().isInterrupted) {
                val read = active.read(buf, 0, buf.size)
                if (read > 0) {
                    out.write(buf, 0, read)
                    out.flush()
                } else if (read < 0) {
                    break
                }
            }
        } catch (_: Throwable) {
            // Broken pipe when host closes the stream
        } finally {
            runCatching { active.stop() }
            runCatching { active.release() }
        }
    }
}
