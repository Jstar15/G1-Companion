package com.jstar.g1companion.utils

import android.content.Context
import android.util.Log
import org.tensorflow.lite.task.audio.classifier.AudioClassifier
import org.tensorflow.lite.task.core.BaseOptions

class AudioClassifierHelper(
    val context: Context,
    val modelName: String = "yamnet.tflite",
    var classificationThreshold: Float = 0.1f, // Can be updated dynamically
    val maxResults: Int = 3
) {
    private var classifier: AudioClassifier? = null
    private val lock = Any()
    @Volatile private var closed = false

    init {
        initClassifier()
    }

    private fun initClassifier() {
        try {
            val options = AudioClassifier.AudioClassifierOptions.builder()
                .setScoreThreshold(classificationThreshold)
                .setMaxResults(maxResults)
                .setBaseOptions(BaseOptions.builder().build())
                .build()

            classifier = AudioClassifier.createFromFileAndOptions(context, modelName, options)
            Log.i(TAG, "AudioClassifier initialized with model: $modelName")
        } catch (e: Exception) {
            Log.e(TAG, "AudioClassifier failed to initialize", e)
        }
    }

    /**
     * Serialised against [release]. The TFLite Task AudioClassifier is not thread-safe, and calling
     * classify() after close() dereferences a freed native handle (SIGSEGV inside
     * libtask_audio_jni.so). Holding this lock means a close can never land mid-classify.
     */
    fun classify(pcm: FloatArray): List<Pair<String, Float>> = synchronized(lock) {
        if (closed) return emptyList()
        val currentClassifier = classifier ?: return emptyList()

        try {
            val tensorAudio = currentClassifier.createInputTensorAudio()
            tensorAudio.load(pcm)
            
            val results = currentClassifier.classify(tensorAudio)
            val mapped = results.flatMap { classification ->
                classification.categories.map { category ->
                    category.label to category.score
                }
            }.sortedByDescending { it.second }.take(maxResults)
            
            Log.d(TAG, "Classified: ${mapped.joinToString { "${it.first}=${it.second}" }}")
            mapped
        } catch (e: Exception) {
            Log.e(TAG, "Classification failed", e)
            emptyList()
        }
    }

    fun release() {
        synchronized(lock) {
            closed = true
            classifier?.close()
            classifier = null
        }
    }

    companion object {
        private const val TAG = "AudioClassifierHelper"
    }
}
