package org.loka.lite.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records 16 kHz mono 16-bit PCM audio into a temporary WAV file for stateless STT upload.
 */
class WavAudioRecorder(private val cacheDir: File) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
    }

    private val isRecording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    private var pcmBuffer = ByteArrayOutputStream()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (isRecording.get()) return true
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false

        val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE)
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }

        pcmBuffer = ByteArrayOutputStream()
        audioRecord = record
        isRecording.set(true)
        try {
            record.startRecording()
        } catch (_: Exception) {
            isRecording.set(false)
            audioRecord = null
            record.release()
            return false
        }

        recordingThread = Thread({
            val chunk = ByteArray(minBuf)
            while (isRecording.get()) {
                val read = record.read(chunk, 0, chunk.size)
                if (read > 0) {
                    pcmBuffer.write(chunk, 0, read)
                }
            }
        }, "LokaWavRecorder").apply { start() }

        return true
    }

    fun stopAndWriteWav(): File? {
        if (!isRecording.getAndSet(false)) return null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            recordingThread?.join(1000)
        } catch (_: InterruptedException) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        recordingThread = null

        val pcmBytes = pcmBuffer.toByteArray()
        if (pcmBytes.size < SAMPLE_RATE / 4) {
            // Fewer than ~0.125s of audio
            return null
        }

        val wavFile = File(cacheDir, "ptt-${System.currentTimeMillis()}.wav")
        FileOutputStream(wavFile).use { out ->
            out.write(buildWavHeader(pcmBytes.size))
            out.write(pcmBytes)
        }
        return wavFile
    }

    fun cancel() {
        isRecording.set(false)
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            recordingThread?.join(500)
        } catch (_: InterruptedException) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        recordingThread = null
    }

    private fun buildWavHeader(pcmDataSize: Int): ByteArray {
        val byteRate = SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = (CHANNELS * (BITS_PER_SAMPLE / 8)).toShort()
        val totalDataLen = pcmDataSize + 36

        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1) // AudioFormat = PCM
            putShort(CHANNELS.toShort())
            putInt(SAMPLE_RATE)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmDataSize)
        }.array()
    }
}
