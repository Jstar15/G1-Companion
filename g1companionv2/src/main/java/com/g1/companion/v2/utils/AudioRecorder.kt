package com.g1.companion.v2.utils

import android.content.Context
import com.g1.companion.v2.interfaces.AudioDataListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

class AudioRecorder(private val context: Context) : AudioDataListener {

    private val voiceNotesDir = File(context.filesDir, "voice_notes").apply { if (!exists()) mkdirs() }
    private val tempPcmFile = File(context.cacheDir, "temp_recording_v2.pcm")

    private val _isRecordingState = MutableStateFlow(false)
    val isRecordingState: StateFlow<Boolean> = _isRecordingState.asStateFlow()

    private var fileOutputStream: FileOutputStream? = null
    @Volatile private var activeSampleRate = 48000

    fun startRecording(sampleRate: Int = 48000) {
        if (_isRecordingState.value) return
        activeSampleRate = sampleRate
        if (tempPcmFile.exists()) tempPcmFile.delete()

        fileOutputStream = FileOutputStream(tempPcmFile)
        _isRecordingState.value = true
    }

    fun stopRecording(): File? {
        if (!_isRecordingState.value) return null
        _isRecordingState.value = false

        runCatching {
            fileOutputStream?.flush()
            fileOutputStream?.close()
        }
        fileOutputStream = null

        if (tempPcmFile.exists() && tempPcmFile.length() > 0) {
            val wavFile = File(voiceNotesDir, "Recording_${System.currentTimeMillis()}.wav")
            WavWriter.writeWavHeader(tempPcmFile, wavFile, activeSampleRate)
            tempPcmFile.delete()
            return wavFile
        }
        return null
    }

    override fun onAudioData(data: ByteArray, bytesRead: Int, sampleRate: Int, timestamp: Long) {
        if (_isRecordingState.value && bytesRead > 0) {
            activeSampleRate = sampleRate
            runCatching {
                fileOutputStream?.write(data, 0, bytesRead)
            }
        }
    }
}
