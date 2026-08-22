package com.example.fahrplan.manager

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.fahrplan.cpp.Cpp
import com.example.fahrplan.utils.RNNoiseHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

class MicLoopbackManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "MicLoopbackManager"
        private const val SAMPLE_RATE = 16_000
        private const val CHANNEL_MASK_IN = AudioFormat.CHANNEL_IN_MONO
        private const val CHANNEL_MASK_OUT = AudioFormat.CHANNEL_OUT_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }

    private var recordingJob: Job? = null
    private var playbackJob: Job? = null

    enum class AudioSource { PHONE, GLASSES }

    var activeSource: AudioSource = AudioSource.PHONE
    var glassesMicFlow: Flow<ByteArray>? = null
    private var lc3DecoderState: Long = 0L

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var audioTrack: AudioTrack? = null

    private val rnNoiseHelper = RNNoiseHelper()
    private val tempFile by lazy { File(context.cacheDir, "android_mic_recording.pcm") }

    var rnNoiseEnabled = true

    private val bufferSize: Int by lazy {
        val minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_MASK_OUT, ENCODING)
        if (minBuffer > 0) (minBuffer * 4).coerceAtLeast(4096) else 8192
    }

    private val recordingBufferSize: Int by lazy {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_MASK_IN, ENCODING)
        if (minBuffer > 0) (minBuffer * 2).coerceAtLeast(4096) else 8192
    }

    private val _isRecording = MutableStateFlow(false)
    val isRecording = _isRecording.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    fun startRecording() {
        if (_isRecording.value) {
            Log.d(TAG, "Already recording")
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "RECORD_AUDIO permission not granted")
            return
        }

        recordingJob?.cancel()
        recordingJob = null
        rnNoiseHelper.reset()
        _amplitude.value = 0f
        _isRecording.value = true

        runCatching {
            if (tempFile.exists()) tempFile.delete()
        }.onFailure { Log.e(TAG, "Unable to delete old recording", it) }

        recordingJob = scope.launch(Dispatchers.IO) {
            if (activeSource == AudioSource.GLASSES) {
                recordFromGlasses(this)
            } else {
                recordFromPhone(this)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordFromPhone(coroutineScope: CoroutineScope) {
        var totalPcmBytes = 0L
        var readIterations = 0
        var record: AudioRecord? = null

        try {
            Log.i(TAG, "START PHONE MICROPHONE: sampleRate=$SAMPLE_RATE buffer=$recordingBufferSize")

            record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_MASK_IN,
                ENCODING,
                recordingBufferSize
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize")
                _isRecording.value = false
                return
            }

            audioRecord = record
            val readBufferSize = recordingBufferSize.coerceAtLeast(4096).let { it - (it % 2) }
            val readBuffer = ByteArray(readBufferSize)

            record.startRecording()
            Log.i(TAG, "Phone microphone started")

            FileOutputStream(tempFile).use { fos ->
                while (_isRecording.value && coroutineScope.isActive) {
                    val bytesRead = record.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)

                    if (bytesRead < 0) {
                        Log.e(TAG, "AudioRecord.read error=$bytesRead")
                        break
                    }
                    if (bytesRead == 0) continue

                    readIterations++
                    val validBytes = bytesRead - (bytesRead % 2)
                    if (validBytes <= 0) continue

                    val pcm = if (validBytes == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(validBytes)

                    val processedPcm = if (rnNoiseEnabled) {
                        runCatching { rnNoiseHelper.process(pcm) }.getOrElse {
                            Log.e(TAG, "RNNoise processing failed", it)
                            pcm
                        }
                    } else pcm

                    fos.write(processedPcm)
                    totalPcmBytes += processedPcm.size.toLong()
                    calculateAmplitude(processedPcm)
                }
            }
        } catch (e: CancellationException) {
            Log.d(TAG, "Recording cancelled")
        } catch (e: Throwable) {
            Log.e(TAG, "Phone microphone recording error", e)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            if (audioRecord === record) audioRecord = null
            _isRecording.value = false

            val duration = totalPcmBytes.toDouble() / 2.0 / SAMPLE_RATE
            Log.i(TAG, "PHONE RECORDING FINISHED: reads=$readIterations bytes=$totalPcmBytes duration=${"%.3f".format(duration)}s")
        }
    }

    private suspend fun recordFromGlasses(coroutineScope: CoroutineScope) {
        val flow = glassesMicFlow
        if (flow == null) {
            Log.e(TAG, "Glasses mic flow not provided")
            _isRecording.value = false
            return
        }

        var totalPcmBytes = 0L
        var readIterations = 0

        try {
            Log.i(TAG, "START GLASSES MICROPHONE (LC3 DECODE)")
            lc3DecoderState = Cpp.createLC3Decoder(SAMPLE_RATE)

            FileOutputStream(tempFile).use { fos ->
                flow.takeWhile { _isRecording.value && coroutineScope.isActive }
                    .collect { encodedData ->
                        readIterations++

                        // Decode LC3 to PCM
                        val pcm = Cpp.decodeLC3(lc3DecoderState, encodedData, SAMPLE_RATE)
                        if (pcm == null || pcm.isEmpty()) return@collect

                        val processedPcm = if (rnNoiseEnabled) {
                            runCatching { rnNoiseHelper.process(pcm) }.getOrElse {
                                Log.e(TAG, "RNNoise processing failed", it)
                                pcm
                            }
                        } else pcm

                        fos.write(processedPcm)
                        totalPcmBytes += processedPcm.size.toLong()
                        calculateAmplitude(processedPcm)
                    }
            }
        } catch (e: CancellationException) {
            Log.d(TAG, "Glasses recording cancelled")
        } catch (e: Throwable) {
            Log.e(TAG, "Glasses microphone recording error", e)
        } finally {
            if (lc3DecoderState != 0L) {
                Cpp.destroyLC3Decoder(lc3DecoderState)
                lc3DecoderState = 0L
            }
            _isRecording.value = false
            val duration = totalPcmBytes.toDouble() / 2.0 / SAMPLE_RATE
            Log.i(TAG, "GLASSES RECORDING FINISHED: chunks=$readIterations bytes=$totalPcmBytes duration=${"%.3f".format(duration)}s")
        }
    }

    private fun calculateAmplitude(pcm: ByteArray) {
        if (pcm.size < 2) return
        var max = 0

        for (i in 0 until pcm.size - 1 step 2) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val value = abs(sample)
            if (value > max) max = value
        }

        _amplitude.value = max / 32768.0f
    }

    fun stopRecording() {
        if (!_isRecording.value) return
        Log.i(TAG, "Stopping recording (source=$activeSource)")
        _isRecording.value = false

        if (activeSource == AudioSource.PHONE) {
            runCatching { audioRecord?.stop() }.onFailure {
                Log.e(TAG, "Error stopping Phone microphone", it)
            }
        }

        recordingJob?.cancel()
        recordingJob = null
    }

    fun startPlayback() {
        if (_isPlaying.value) {
            Log.d(TAG, "Already playing")
            return
        }

        val fileSize = if (tempFile.exists()) tempFile.length() else 0L
        if (fileSize < 2) {
            Log.w(TAG, "Recording file empty")
            return
        }

        val duration = fileSize.toDouble() / 2.0 / SAMPLE_RATE
        Log.i(TAG, "START PLAYBACK: size=$fileSize duration=${"%.3f".format(duration)}s")

        _isPlaying.value = true
        playbackJob = scope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null

            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(ENCODING)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(CHANNEL_MASK_OUT)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    Log.e(TAG, "AudioTrack failed to initialize")
                    return@launch
                }

                audioTrack = track
                track.play()
                Log.i(TAG, "AudioTrack started: bufferBytes=$bufferSize bufferFrames=${track.bufferSizeInFrames}")

                val readBufferSize = (bufferSize * 2).coerceAtLeast(4096).let { it - (it % 2) }
                val readBuffer = ByteArray(readBufferSize)
                var totalFramesWritten = 0L

                tempFile.inputStream().use { input ->
                    while (_isPlaying.value && isActive) {
                        val read = input.read(readBuffer)
                        if (read < 0) break

                        val bytesToWrite = read - (read % 2)
                        if (bytesToWrite <= 0) continue

                        var offset = 0
                        while (offset < bytesToWrite && _isPlaying.value && isActive) {
                            val written = track.write(readBuffer, offset, bytesToWrite - offset, AudioTrack.WRITE_BLOCKING)
                            if (written < 0) {
                                Log.e(TAG, "AudioTrack.write error=$written")
                                return@use
                            }
                            offset += written
                            totalFramesWritten += written / 2L
                        }
                    }
                }

                Log.i(TAG, "AudioTrack underruns=${track.underrunCount} writtenFrames=$totalFramesWritten")

                if (_isPlaying.value && totalFramesWritten > 0) {
                    waitForPlaybackToDrain(track, totalFramesWritten)
                }
                Log.i(TAG, "Playback finished")

            } catch (e: CancellationException) {
                Log.d(TAG, "Playback cancelled")
            } catch (e: Throwable) {
                Log.e(TAG, "Playback error", e)
            } finally {
                releaseTrack(track)
            }
        }
    }

    private fun waitForPlaybackToDrain(track: AudioTrack, totalFrames: Long) {
        while (_isPlaying.value) {
            val played = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val remaining = totalFrames - played
            if (remaining <= 0) break

            val sleepMs = when {
                remaining > SAMPLE_RATE / 2 -> 50L
                remaining > SAMPLE_RATE / 10 -> 20L
                else -> 5L
            }

            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    fun stopPlayback() {
        if (!_isPlaying.value) return
        Log.i(TAG, "Stopping playback")

        _isPlaying.value = false
        runCatching { audioTrack?.pause() }
        playbackJob?.cancel()
        playbackJob = null

        releaseTrack(audioTrack.also { audioTrack = null })
    }

    private fun releaseTrack(track: AudioTrack?) {
        if (track == null) {
            _isPlaying.value = false
            return
        }

        if (audioTrack === track) audioTrack = null

        runCatching {
            if (track.state == AudioTrack.STATE_INITIALIZED) track.stop()
        }
        runCatching { track.release() }

        _isPlaying.value = false
    }

    fun getRecordingFile(): File = tempFile

    fun getRecordingSize(): Long = if (tempFile.exists()) tempFile.length() else 0L

    fun release() {
        Log.i(TAG, "Releasing MicLoopbackManager")
        _isRecording.value = false
        _isPlaying.value = false

        runCatching { audioRecord?.stop() }
        recordingJob?.cancel()
        recordingJob = null

        playbackJob?.cancel()
        playbackJob = null

        runCatching { audioRecord?.release() }
        audioRecord = null

        releaseTrack(audioTrack.also { audioTrack = null })
        runCatching { rnNoiseHelper.release() }
    }
}