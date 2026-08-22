package com.example.fahrplan.manager


import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.fahrplan.cpp.Cpp
import com.example.fahrplan.services.WhisperTranscriber
import com.example.fahrplan.utils.RNNoiseHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlin.math.abs

class LiveTranscriptionManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val transcriber: WhisperTranscriber
) {
    companion object {
        private const val TAG = "LiveTranscriptionMgr"
        private const val SAMPLE_RATE = 24_000
        private const val CHANNEL_MASK_IN = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }

    private var listeningJob: Job? = null
    private var currentJobId = 0
    
    var activeSource: MicLoopbackManager.AudioSource = MicLoopbackManager.AudioSource.PHONE
    var glassesMicFlow: Flow<ByteArray>? = null

    @Volatile private var audioRecord: AudioRecord? = null

    private val rnNoiseHelper = RNNoiseHelper()
    var rnNoiseEnabled = true

    private val recordingBufferSize: Int by lazy {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_MASK_IN, ENCODING)
        if (minBuffer > 0) (minBuffer * 2).coerceAtLeast(4096) else 8192
    }

    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    fun startListening() {
        if (_isListening.value) {
            Log.d(TAG, "Already listening")
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "RECORD_AUDIO permission not granted")
            return
        }

        listeningJob?.cancel()
        val jobId = ++currentJobId
        _amplitude.value = 0f
        _isListening.value = true

        // Ensure the web socket connects when we start listening
        transcriber.start()

        listeningJob = scope.launch(Dispatchers.IO) {
            if (activeSource == MicLoopbackManager.AudioSource.GLASSES) {
                listenFromGlasses(this, jobId)
            } else {
                listenFromPhone(this, jobId)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun listenFromPhone(coroutineScope: CoroutineScope, jobId: Int) {
        var record: AudioRecord? = null
        val localRnNoiseHelper = RNNoiseHelper().apply { reset() }

        try {
            record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_MASK_IN,
                ENCODING,
                recordingBufferSize
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize")
                if (currentJobId == jobId) _isListening.value = false
                return
            }

            audioRecord = record
            val readBufferSize = recordingBufferSize.coerceAtLeast(4096).let { it - (it % 2) }
            val readBuffer = ByteArray(readBufferSize)

            record.startRecording()
            Log.i(TAG, "Live phone microphone started, streaming to Whisper...")

            while (_isListening.value && coroutineScope.isActive) {
                val bytesRead = record.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)

                if (bytesRead < 0) {
                    Log.e(TAG, "AudioRecord.read error=$bytesRead")
                    break
                }
                if (bytesRead == 0) continue

                val validBytes = bytesRead - (bytesRead % 2)
                if (validBytes <= 0) continue

                val pcm = if (validBytes == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(validBytes)

                val processedPcm = if (rnNoiseEnabled) {
                    runCatching { localRnNoiseHelper.process(pcm) }.getOrElse {
                        Log.e(TAG, "RNNoise processing failed", it)
                        pcm
                    }
                } else pcm

                // Stream directly to our WebSocket service
                transcriber.sendAudio(processedPcm)

                calculateAmplitude(processedPcm)
            }
        } catch (e: CancellationException) {
            Log.d(TAG, "Listening cancelled")
        } catch (e: Throwable) {
            Log.e(TAG, "Microphone recording error", e)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            localRnNoiseHelper.release()
            
            if (audioRecord === record) audioRecord = null

            if (currentJobId == jobId) {
                transcriber.commitAudio()
                _isListening.value = false
            }
        }
    }

    private suspend fun listenFromGlasses(coroutineScope: CoroutineScope, jobId: Int) {
        val flow = glassesMicFlow
        if (flow == null) {
            Log.e(TAG, "Glasses mic flow not provided")
            if (currentJobId == jobId) _isListening.value = false
            return
        }

        var localDecoderState = 0L
        val localRnNoiseHelper = RNNoiseHelper().apply { reset() }

        try {
            Log.i(TAG, "START GLASSES MICROPHONE (LC3 -> 24kHz PCM)")
            localDecoderState = Cpp.createLC3Decoder(SAMPLE_RATE) // Upsample to 24kHz

            flow.takeWhile { _isListening.value && coroutineScope.isActive }
                .collect { encodedData ->
                    // Decode LC3 to PCM (upsampled to 24kHz)
                    val pcm = Cpp.decodeLC3(localDecoderState, encodedData, SAMPLE_RATE)
                    if (pcm == null || pcm.isEmpty()) return@collect

                    val processedPcm = if (rnNoiseEnabled) {
                        runCatching { localRnNoiseHelper.process(pcm) }.getOrElse {
                            Log.e(TAG, "RNNoise processing failed", it)
                            pcm
                        }
                    } else pcm

                    // Stream directly to our WebSocket service
                    transcriber.sendAudio(processedPcm)

                    calculateAmplitude(processedPcm)
                }
        } catch (e: CancellationException) {
            Log.d(TAG, "Glasses listening cancelled")
        } catch (e: Throwable) {
            Log.e(TAG, "Glasses microphone recording error", e)
        } finally {
            if (localDecoderState != 0L) {
                Cpp.destroyLC3Decoder(localDecoderState)
            }
            localRnNoiseHelper.release()
            
            if (currentJobId == jobId) {
                transcriber.commitAudio()
                _isListening.value = false
            }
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

    fun stopListening() {
        if (!_isListening.value) return
        Log.i(TAG, "Stopping live microphone (source=$activeSource)")

        _isListening.value = false
        if (activeSource == MicLoopbackManager.AudioSource.PHONE) {
            runCatching { audioRecord?.stop() }
        }

        listeningJob?.cancel()
        listeningJob = null

        // Stop transcriber web socket
        transcriber.stop()
    }

    fun release() {
        Log.i(TAG, "Releasing LiveTranscriptionManager")
        stopListening()

        runCatching { audioRecord?.release() }
        audioRecord = null

        runCatching { rnNoiseHelper.release() }
        transcriber.release()
    }
}