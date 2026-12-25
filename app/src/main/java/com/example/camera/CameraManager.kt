package com.example.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.CamcorderProfile
import android.media.MediaCodecList
import android.os.Build
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CompositionSettings
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.DynamicRange
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.data.PipLayoutConfig
import com.example.data.VideoQualityOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class CameraUiStatus {
    data object Disabled : CameraUiStatus()
    data object Binding : CameraUiStatus()
    data class Ready(
        val usingFrontCamera: Boolean,
        val isDualActive: Boolean = false,
        val dualSupported: Boolean = false,
        val dualFallbackReason: String? = null,
        val recordingSupported: Boolean = true,
    ) : CameraUiStatus()

    data class Recording(
        val startedAtNanos: Long,
        val usingFrontCamera: Boolean,
        val isDualActive: Boolean = false,
    ) : CameraUiStatus()

    data class Error(val message: String) : CameraUiStatus()
}

private data class CameraBindConfig(
    val quality: VideoQualityOption,
    val dualEnabled: Boolean,
    val swapPrimary: Boolean,
    val pipLayout: PipLayoutConfig,
)

/**
 * Dedicated CameraX lifecycle & dual-camera composition manager.
 *
 * Queries supported video encoder qualities ONCE per camera lens before creating
 * any VideoCapture/Recorder use case to avoid repeated CapabilitiesByQuality errors
 * on devices or emulators without EncoderProfiles. Falls back gracefully to
 * Preview-only when video encoding is unavailable, and to single-camera when
 * concurrent dual cameras are unsupported.
 */
class CameraManager(context: Context) {

    private val appContext = context.applicationContext

    private val _cameraStatus = MutableStateFlow<CameraUiStatus>(CameraUiStatus.Disabled)
    val cameraStatus: StateFlow<CameraUiStatus> = _cameraStatus.asStateFlow()

    private val _dualSupported = MutableStateFlow(false)
    val dualSupported: StateFlow<Boolean> = _dualSupported.asStateFlow()

    private val _secondaryZoomRatio = MutableStateFlow(1.0f)
    val secondaryZoomRatio: StateFlow<Float> = _secondaryZoomRatio.asStateFlow()

    private var cameraProvider: ProcessCameraProvider? = null
    private var primaryCamera: Camera? = null
    private var secondaryCamera: Camera? = null
    private val supportedQualitiesCache = mutableMapOf<String, List<Quality>>()
    private val encoderMimeTypes: Set<String> by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .asSequence()
                .filter { it.isEncoder }
                .flatMap { it.supportedTypes.asSequence() }
                .map { it.lowercase() }
                .toSet()
        }.getOrDefault(emptySet())
    }
    private var lastBindConfig: CameraBindConfig? = null
    private var isBound: Boolean = false
    private var isBindInFlight: Boolean = false
    private var bindGeneration: Int = 0
    private var desiredSecondaryLinearZoom: Float = 0f

    var videoCapture: VideoCapture<Recorder>? = null
        private set
    var usingFrontCamera: Boolean = true
        private set
    var isDualActive: Boolean = false
        private set
    var recordingSupported: Boolean = false
        private set
    var boundQuality: VideoQualityOption? = null
        private set
    private var lastDualFallbackReason: String? = null

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        qualityOption: VideoQualityOption,
        dualCameraEnabled: Boolean,
        dualSwapPrimary: Boolean,
        pipLayout: PipLayoutConfig = PipLayoutConfig(),
        secondaryLinearZoom: Float = desiredSecondaryLinearZoom,
        onBeforeUnbind: () -> Unit = {},
    ) {
        if (!hasCameraPermission()) {
            _cameraStatus.value = CameraUiStatus.Error("Chưa cấp quyền camera")
            return
        }

        desiredSecondaryLinearZoom = secondaryLinearZoom.coerceIn(0f, 1f)
        val safeLayout = pipLayout.clamped()
        val requestedConfig = CameraBindConfig(qualityOption, dualCameraEnabled, dualSwapPrimary, safeLayout)
        if (
            (isBound || isBindInFlight) &&
            lastBindConfig == requestedConfig &&
            _cameraStatus.value !is CameraUiStatus.Error
        ) {
            return
        }

        isBindInFlight = true
        lastBindConfig = requestedConfig
        val currentGeneration = ++bindGeneration
        _cameraStatus.value = CameraUiStatus.Binding

        val future = ProcessCameraProvider.getInstance(appContext)
        future.addListener({
            if (currentGeneration != bindGeneration) {
                return@addListener
            }
            try {
                val provider = future.get()
                cameraProvider = provider

                val concurrentPair = findFrontBackConcurrentPair(provider)
                _dualSupported.value = concurrentPair != null

                val targetQuality = when (qualityOption) {
                    VideoQualityOption.HD_720P -> Quality.HD
                    VideoQualityOption.FHD_1080P -> Quality.FHD
                }

                onBeforeUnbind()
                provider.unbindAll()

                if (dualCameraEnabled && concurrentPair != null) {
                    val (frontInfo, backInfo) = concurrentPair
                    val boundDual = tryBindConcurrentDual(
                        provider = provider,
                        lifecycleOwner = lifecycleOwner,
                        previewView = previewView,
                        frontInfo = frontInfo,
                        backInfo = backInfo,
                        swapPrimary = dualSwapPrimary,
                        preferredQuality = targetQuality,
                        pipLayout = safeLayout,
                    )
                    if (boundDual) {
                        boundQuality = qualityOption
                        lastDualFallbackReason = null
                        isBound = true
                        isBindInFlight = false
                        _cameraStatus.value = CameraUiStatus.Ready(
                            usingFrontCamera = !dualSwapPrimary,
                            isDualActive = true,
                            dualSupported = true,
                            recordingSupported = recordingSupported,
                        )
                        return@addListener
                    } else {
                        lastDualFallbackReason = "Thiết bị không hỗ trợ quay video kép đồng thời"
                    }
                } else if (dualCameraEnabled) {
                    lastDualFallbackReason = "Thiết bị chưa hỗ trợ camera kép đồng thời"
                } else {
                    lastDualFallbackReason = null
                }

                // Single-camera path (user chose single mode or hardware fallback)
                val preferFront = !dualSwapPrimary
                val selector = pickSingleSelector(provider, preferFront) ?: run {
                    isBound = false
                    isBindInFlight = false
                    _cameraStatus.value = CameraUiStatus.Error("Thiết bị không có camera khả dụng")
                    return@addListener
                }

                val preview = Preview.Builder()
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }

                val singleInfo = runCatching { provider.getCameraInfo(selector) }.getOrNull()
                val supportedQualities = if (singleInfo != null) {
                    getCachedSupportedQualities(singleInfo)
                } else {
                    emptyList()
                }
                val chosenQuality = pickBestQuality(supportedQualities, targetQuality)

                val capture = if (chosenQuality != null) {
                    val recorder = Recorder.Builder()
                        .setQualitySelector(
                            QualitySelector.from(
                                chosenQuality,
                                FallbackStrategy.lowerQualityOrHigherThan(chosenQuality),
                            )
                        )
                        .build()
                    VideoCapture.Builder(recorder)
                        .setDynamicRange(DynamicRange.SDR)
                        .build()
                } else {
                    null
                }

                val boundSingleCamera = if (capture != null) {
                    try {
                        val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
                        videoCapture = capture
                        recordingSupported = true
                        cam
                    } catch (_: Exception) {
                        // Fall back cleanly to Preview-only if video encoder binding fails
                        provider.unbindAll()
                        val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview)
                        videoCapture = null
                        recordingSupported = false
                        cam
                    }
                } else {
                    val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview)
                    videoCapture = null
                    recordingSupported = false
                    cam
                }
                primaryCamera = boundSingleCamera
                secondaryCamera = boundSingleCamera
                applyZoomToTarget(desiredSecondaryLinearZoom)

                isDualActive = false
                boundQuality = qualityOption
                isBound = true
                isBindInFlight = false
                _cameraStatus.value = CameraUiStatus.Ready(
                    usingFrontCamera = usingFrontCamera,
                    isDualActive = false,
                    dualSupported = concurrentPair != null,
                    dualFallbackReason = lastDualFallbackReason,
                    recordingSupported = recordingSupported,
                )
            } catch (e: Exception) {
                videoCapture = null
                isDualActive = false
                recordingSupported = false
                isBound = false
                isBindInFlight = false
                _cameraStatus.value = CameraUiStatus.Error(
                    "Lỗi camera: ${e.localizedMessage ?: "Không thể khởi tạo"}"
                )
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun getCachedSupportedQualities(cameraInfo: CameraInfo): List<Quality> {
        val cameraId = try {
            Camera2CameraInfo.from(cameraInfo).cameraId
        } catch (_: Exception) {
            return emptyList()
        }
        return supportedQualitiesCache.getOrPut(cameraId) {
            querySystemVideoQualities(cameraId)
        }
    }

    /**
     * Probes Android EncoderProfiles / CamcorderProfile directly together with
     * MediaCodecList so we never instantiate CameraX Recorder.getVideoCapabilities()
     * (which emits E/CapabilitiesByQuality: No supported EncoderProfiles on devices
     * or emulators without valid EncoderProfiles).
     */
    private fun querySystemVideoQualities(cameraId: String): List<Quality> {
        val qualityMap = listOf(
            CamcorderProfile.QUALITY_1080P to Quality.FHD,
            CamcorderProfile.QUALITY_720P to Quality.HD,
            CamcorderProfile.QUALITY_480P to Quality.SD,
            CamcorderProfile.QUALITY_LOW to Quality.LOWEST,
        )
        val result = mutableListOf<Quality>()
        val encoders = encoderMimeTypes
        val idInt = cameraId.toIntOrNull()

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                for ((profileCode, quality) in qualityMap) {
                    @Suppress("DEPRECATION")
                    if (idInt != null && !CamcorderProfile.hasProfile(idInt, profileCode)) continue
                    val profiles = CamcorderProfile.getAll(cameraId, profileCode) ?: continue
                    val hasValidVideo = profiles.videoProfiles.any { vp ->
                        val mime = vp.mediaType.lowercase()
                        val minSizeOk = profileCode != CamcorderProfile.QUALITY_LOW || (vp.width >= 320 && vp.height >= 240)
                        vp.width > 0 &&
                            vp.height > 0 &&
                            vp.frameRate > 0 &&
                            vp.bitrate > 0 &&
                            minSizeOk &&
                            mime.startsWith("video/") &&
                            (encoders.isEmpty() || mime in encoders)
                    }
                    if (hasValidVideo) {
                        result.add(quality)
                    }
                }
            } else if (idInt != null) {
                for ((profileCode, quality) in qualityMap) {
                    @Suppress("DEPRECATION")
                    if (!CamcorderProfile.hasProfile(idInt, profileCode)) continue
                    @Suppress("DEPRECATION")
                    val legacy = runCatching { CamcorderProfile.get(idInt, profileCode) }.getOrNull() ?: continue
                    val minSizeOk = profileCode != CamcorderProfile.QUALITY_LOW ||
                        (legacy.videoFrameWidth >= 320 && legacy.videoFrameHeight >= 240)
                    if (legacy.videoFrameWidth > 0 &&
                        legacy.videoFrameHeight > 0 &&
                        legacy.videoFrameRate > 0 &&
                        legacy.videoBitRate > 0 &&
                        minSizeOk
                    ) {
                        result.add(quality)
                    }
                }
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun pickBestQuality(supported: List<Quality>, preferred: Quality): Quality? {
        if (supported.isEmpty()) return null
        if (preferred in supported) return preferred
        val fallbackOrder = listOf(Quality.HD, Quality.SD, Quality.FHD, Quality.LOWEST)
        return fallbackOrder.firstOrNull { it in supported } ?: supported.firstOrNull()
    }

    private fun findFrontBackConcurrentPair(
        provider: ProcessCameraProvider,
    ): Pair<CameraInfo, CameraInfo>? {
        return try {
            for (group in provider.availableConcurrentCameraInfos) {
                val front = group.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
                val back = group.firstOrNull { it.lensFacing == CameraSelector.LENS_FACING_BACK }
                if (front != null && back != null) {
                    return front to back
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun tryBindConcurrentDual(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        frontInfo: CameraInfo,
        backInfo: CameraInfo,
        swapPrimary: Boolean,
        preferredQuality: Quality,
        pipLayout: PipLayoutConfig,
    ): Boolean {
        val frontQualities = getCachedSupportedQualities(frontInfo)
        val backQualities = getCachedSupportedQualities(backInfo)
        val commonQualities = frontQualities.intersect(backQualities.toSet()).toList()
        val chosenQuality = pickBestQuality(commonQualities, preferredQuality)

        val preview = Preview.Builder()
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }

        val capture = if (chosenQuality != null) {
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(
                        chosenQuality,
                        FallbackStrategy.lowerQualityOrHigherThan(chosenQuality),
                    )
                )
                .build()
            VideoCapture.Builder(recorder)
                .setDynamicRange(DynamicRange.SDR)
                .build()
        } else {
            null
        }

        return try {
            val groupBuilder = UseCaseGroup.Builder().addUseCase(preview)
            if (capture != null) groupBuilder.addUseCase(capture)
            val useCaseGroup = groupBuilder.build()

            val primaryComposition = CompositionSettings.Builder()
                .setAlpha(1.0f)
                .setOffset(0.0f, 0.0f)
                .setScale(1.0f, 1.0f)
                .build()

            // Secondary hand/cube PiP positioned dynamically via user drag / 4-corner preset / size
            val safe = pipLayout.clamped()
            val secondaryPipComposition = CompositionSettings.Builder()
                .setAlpha(1.0f)
                .setOffset(safe.offsetX, safe.offsetY)
                .setScale(safe.scaleX, safe.scaleY)
                .build()

            val primarySelector = if (swapPrimary) backInfo.cameraSelector else frontInfo.cameraSelector
            val secondarySelector = if (swapPrimary) frontInfo.cameraSelector else backInfo.cameraSelector

            val primaryConfig = ConcurrentCamera.SingleCameraConfig(
                primarySelector,
                useCaseGroup,
                primaryComposition,
                lifecycleOwner,
            )
            val secondaryConfig = ConcurrentCamera.SingleCameraConfig(
                secondarySelector,
                useCaseGroup,
                secondaryPipComposition,
                lifecycleOwner,
            )

            val concurrent = provider.bindToLifecycle(listOf(primaryConfig, secondaryConfig))
            primaryCamera = concurrent.cameras.getOrNull(0)
            secondaryCamera = concurrent.cameras.getOrNull(1) ?: primaryCamera
            applyZoomToTarget(desiredSecondaryLinearZoom)

            videoCapture = capture
            recordingSupported = capture != null
            usingFrontCamera = !swapPrimary
            isDualActive = true
            true
        } catch (_: Exception) {
            runCatching { provider.unbindAll() }
            primaryCamera = null
            secondaryCamera = null
            false
        }
    }

    /**
     * Smoothly adjusts hardware linear zoom (0f..1f) on the secondary hand/cube lens
     * (or the active lens in single-camera mode) without rebinding the camera stream.
     */
    fun updateSecondaryZoom(linearZoom: Float) {
        val clamped = linearZoom.coerceIn(0f, 1f)
        desiredSecondaryLinearZoom = clamped
        applyZoomToTarget(clamped)
    }

    private fun applyZoomToTarget(linearZoom: Float) {
        val target = secondaryCamera ?: primaryCamera ?: return
        try {
            target.cameraControl.setLinearZoom(linearZoom)
            val zoomState = target.cameraInfo.zoomState.value
            val minZ = zoomState?.minZoomRatio ?: 1.0f
            val maxZ = zoomState?.maxZoomRatio ?: 4.0f
            _secondaryZoomRatio.value = minZ + (maxZ - minZ) * linearZoom
        } catch (_: Exception) {
            // Safe fallback if camera doesn't expose zoom control
        }
    }

    private fun pickSingleSelector(
        provider: ProcessCameraProvider,
        preferFront: Boolean,
    ): CameraSelector? {
        val first = if (preferFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val second = if (preferFront) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        return when {
            provider.hasCamera(first) -> {
                usingFrontCamera = preferFront
                first
            }
            provider.hasCamera(second) -> {
                usingFrontCamera = !preferFront
                second
            }
            else -> null
        }
    }

    fun markRecordingStarted(startedAtNanos: Long) {
        _cameraStatus.value = CameraUiStatus.Recording(
            startedAtNanos = startedAtNanos,
            usingFrontCamera = usingFrontCamera,
            isDualActive = isDualActive,
        )
    }

    fun markRecordingFinished() {
        if (isBound) {
            _cameraStatus.value = CameraUiStatus.Ready(
                usingFrontCamera = usingFrontCamera,
                isDualActive = isDualActive,
                dualSupported = _dualSupported.value,
                dualFallbackReason = lastDualFallbackReason,
                recordingSupported = recordingSupported,
            )
        } else {
            _cameraStatus.value = CameraUiStatus.Disabled
        }
    }

    fun unbind(onBeforeUnbind: () -> Unit = {}) {
        bindGeneration++
        isBindInFlight = false
        isBound = false
        lastBindConfig = null
        try {
            onBeforeUnbind()
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
            // Safe cleanup
        } finally {
            videoCapture = null
            primaryCamera = null
            secondaryCamera = null
            isDualActive = false
            recordingSupported = false
            boundQuality = null
            _cameraStatus.value = CameraUiStatus.Disabled
        }
    }
}
