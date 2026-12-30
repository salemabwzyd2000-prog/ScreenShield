package com.screenshield.privacy.service

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 100% on-device anti-peep detector using CameraX + bundled ML Kit Face Detection.
 * No images are stored or transmitted anywhere.
 */
class CameraPeepDetector(
    private val context: Context,
    private val onResult: (faceCount: Int, isLookingAway: Boolean) -> Unit,
    private val onError: (String) -> Unit
) {
    private val tag = "CameraPeepDetector"
    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null
    private var detector: FaceDetector? = null
    private val isProcessing = AtomicBoolean(false)
    private var lastAnalyzedMs = 0L
    private var started = false

    fun start(lifecycleOwner: LifecycleOwner) {
        if (started) return
        started = true

        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.12f)
            .build()
        detector = FaceDetection.getClient(options)
        analysisExecutor = Executors.newSingleThreadExecutor()

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (!started) return@addListener
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val hasFront = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                if (!hasFront) {
                    onError("no_front_camera")
                    stop()
                    return@addListener
                }

                @Suppress("DEPRECATION")
                val imageAnalysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(320, 240))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                val executor = analysisExecutor ?: return@addListener
                imageAnalysis.setAnalyzer(executor) { imageProxy ->
                    analyzeFrame(imageProxy)
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )
            } catch (e: Exception) {
                Log.e(tag, "Failed to bind front camera", e)
                onError(e.message ?: "camera_bind_error")
                stop()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun analyzeFrame(imageProxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAnalyzedMs < ANALYZE_INTERVAL_MS || !isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        val currentDetector = detector
        if (mediaImage == null || currentDetector == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        lastAnalyzedMs = now
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        currentDetector.process(inputImage)
            .addOnSuccessListener { faces ->
                val count = faces.size
                val lookingAway = if (count == 1) {
                    val yaw = abs(faces[0].headEulerAngleY)
                    yaw > LOOK_AWAY_YAW_DEG
                } else {
                    false
                }
                onResult(count, lookingAway)
            }
            .addOnFailureListener { e ->
                Log.w(tag, "Face detection error: ${e.message}")
            }
            .addOnCompleteListener {
                isProcessing.set(false)
                imageProxy.close()
            }
    }

    fun stop() {
        started = false
        try {
            cameraProvider?.unbindAll()
        } catch (e: Exception) {
            Log.w(tag, "Error unbinding camera: ${e.message}")
        }
        cameraProvider = null
        try {
            detector?.close()
        } catch (_: Exception) {
        }
        detector = null
        analysisExecutor?.shutdownNow()
        analysisExecutor = null
        isProcessing.set(false)
    }

    companion object {
        private const val ANALYZE_INTERVAL_MS = 650L
        private const val LOOK_AWAY_YAW_DEG = 34f
    }
}
