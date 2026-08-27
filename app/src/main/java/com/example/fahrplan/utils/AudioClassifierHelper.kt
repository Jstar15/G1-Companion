package com.example.fahrplan.utils

import android.content.Context
import android.util.Log
import org.tensorflow.lite.support.audio.TensorAudio
import org.tensorflow.lite.task.audio.classifier.AudioClassifier
import org.tensorflow.lite.task.core.BaseOptions

class AudioClassifierHelper(
    val context: Context,
    val modelName: String = "yamnet.tflite",
    val classificationThreshold: Float = 0.1f, // Lowered for easier testing
    val maxResults: Int = 3
) {
    private var classifier: AudioClassifier? = null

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

    fun classify(pcm: FloatArray): List<Pair<String, Float>> {
        val currentClassifier = classifier ?: return emptyList()

        return try {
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
        classifier?.close()
        classifier = null
    }

    companion object {
        private const val TAG = "AudioClassifierHelper"
    }
}
