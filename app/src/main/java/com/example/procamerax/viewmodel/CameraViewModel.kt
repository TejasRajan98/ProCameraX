package com.example.procamerax.viewmodel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.camera2.CameraMetadata
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.pow

enum class CameraMode(val label: String) {
    NIGHT("NIGHT"),
    PHOTO("PHOTO"),
    VIDEO("VIDEO"),
    PRO("PRO")
}

enum class FpsMode(val value: Int?) {
    AUTO(null),
    FPS_30(30),
    FPS_60(60)
}

enum class AspectRatioMode(val label: String, val ratioValue: Float?, val cameraXAspectRatio: Int) {
    RATIO_4_3("4:3", 3f / 4f, AspectRatio.RATIO_4_3),
    RATIO_16_9("16:9", 9f / 16f, AspectRatio.RATIO_16_9),
    RATIO_1_1("1:1", 1f, AspectRatio.RATIO_4_3),
    RATIO_FULL("FULL", null, AspectRatio.RATIO_16_9)
}

enum class TimerMode(val seconds: Int, val label: String) {
    OFF(0, "OFF"),
    SEC_3(3, "3s"),
    SEC_10(10, "10s")
}

enum class WhiteBalanceMode(val label: String, val awbMode: Int) {
    AUTO("AUTO", CameraMetadata.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("DAY", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("CLOUDY", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    INCANDESCENT("TUNGSTEN", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("FLUOR", CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
    SHADE("SHADE", CameraMetadata.CONTROL_AWB_MODE_SHADE)
}

data class ProShutterOption(val label: String, val exposureTimeNs: Long?)

val PRO_ISO_OPTIONS = listOf<Int?>(null, 100, 200, 400, 800, 1600, 3200)

val PRO_SHUTTER_OPTIONS = listOf(
    ProShutterOption("AUTO", null),
    ProShutterOption("1/4000", 250_000L),
    ProShutterOption("1/1000", 1_000_000L),
    ProShutterOption("1/250", 4_000_000L),
    ProShutterOption("1/60", 16_666_667L),
    ProShutterOption("1/15", 66_666_667L),
    ProShutterOption("1/4", 250_000_000L),
    ProShutterOption("1s", 1_000_000_000L)
)

data class CameraUiState(
    val lensFacing: Int = CameraSelector.LENS_FACING_BACK,
    val cameraMode: CameraMode = CameraMode.PHOTO,
    val isRecording: Boolean = false,
    val isRecordingPaused: Boolean = false,
    val recordingDurationSeconds: Long = 0L,
    val isAudioEnabled: Boolean = true,
    val zoomLevel: Float = 1f,
    val lastCapturedMediaUri: String? = null,
    val imageCaptureMode: Int = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
    val isVideoStabilizationEnabled: Boolean = true,
    val videoQuality: Quality = Quality.FHD,
    val videoFps: FpsMode = FpsMode.AUTO,
    val isVideoHdrEnabled: Boolean = false,
    val isVideoHdrSupported: Boolean? = null,
    val isVideoSdr60FpsSupported: Boolean? = null,
    val isVideoHdr60FpsSupported: Boolean? = null,
    val isAutoNightModeEnabled: Boolean = true,
    val isNightModeActive: Boolean = false,
    val photoCaptureProgress: Int? = null,
    val photoFlashMode: Int = ImageCapture.FLASH_MODE_AUTO,
    val backPhotoFlashMode: Int = ImageCapture.FLASH_MODE_AUTO,
    val frontPhotoFlashMode: Int = ImageCapture.FLASH_MODE_OFF,
    val isTorchEnabled: Boolean = false,
    val aspectRatioMode: AspectRatioMode = AspectRatioMode.RATIO_4_3,
    val timerMode: TimerMode = TimerMode.OFF,
    val countdownSecondsRemaining: Int? = null,
    val isGridEnabled: Boolean = false,
    val isLevelerEnabled: Boolean = false,
    val isHistogramEnabled: Boolean = true,
    val exposureCompensationIndex: Int = 0,
    val exposureCompensationRangeMin: Int = 0,
    val exposureCompensationRangeMax: Int = 0,
    val exposureCompensationStep: Float = 0.33f,
    val proIso: Int? = null,
    val proShutterSpeedNs: Long? = null,
    val proWhiteBalance: WhiteBalanceMode = WhiteBalanceMode.AUTO,
    val proFocusDistance: Float? = null,
    val shutterFlashTrigger: Long = 0L,
    val isScreenFlashActive: Boolean = false,
    val ambientLux: Float? = null,
    val cameraSceneLux: Float? = null,
    val ambientLuxAtNightActivation: Float? = null,
    val hasExtensionSceneLuxSample: Boolean = false,
    val histogramBins: List<Float> = List(64) { 0f }
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs: SharedPreferences? = runCatching {
        application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }.getOrNull()

    private val initialBackFlashMode: Int = loadFlashMode(
        key = KEY_BACK_FLASH_MODE,
        defaultMode = ImageCapture.FLASH_MODE_AUTO
    )
    private val initialFrontFlashMode: Int = loadFlashMode(
        key = KEY_FRONT_FLASH_MODE,
        defaultMode = ImageCapture.FLASH_MODE_OFF
    )
    private val initialAutoNightModeEnabled: Boolean =
        prefs?.getBoolean(KEY_AUTO_NIGHT_MODE, true) ?: true
    private val initialVideoQuality: Quality = loadVideoQuality()
    private val initialVideoFps: FpsMode = loadVideoFps()
    private val initialVideoStabilizationEnabled: Boolean =
        prefs?.getBoolean(KEY_VIDEO_STABILIZATION, true) ?: true
    private val initialVideoHdrEnabled: Boolean =
        prefs?.getBoolean(KEY_VIDEO_HDR, false) ?: false
    private val initialAudioEnabled: Boolean =
        prefs?.getBoolean(KEY_VIDEO_AUDIO_ENABLED, true) ?: true

    private val _uiState = MutableStateFlow(
        CameraUiState(
            isAutoNightModeEnabled = initialAutoNightModeEnabled,
            photoFlashMode = initialBackFlashMode,
            backPhotoFlashMode = initialBackFlashMode,
            frontPhotoFlashMode = initialFrontFlashMode,
            videoQuality = initialVideoQuality,
            videoFps = initialVideoFps,
            isVideoStabilizationEnabled = initialVideoStabilizationEnabled,
            isVideoHdrEnabled = initialVideoHdrEnabled,
            isAudioEnabled = initialAudioEnabled
        )
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var countdownJob: Job? = null

    init {
        loadLatestMediaThumbnail()
    }

    private fun loadFlashMode(key: String, defaultMode: Int): Int {
        val saved = prefs?.getInt(key, defaultMode) ?: defaultMode
        return when (saved) {
            ImageCapture.FLASH_MODE_AUTO,
            ImageCapture.FLASH_MODE_ON,
            ImageCapture.FLASH_MODE_OFF -> saved
            else -> defaultMode
        }
    }

    private fun loadVideoQuality(): Quality {
        return when (prefs?.getString(KEY_VIDEO_QUALITY, null)) {
            VIDEO_QUALITY_SD -> Quality.SD
            VIDEO_QUALITY_HD -> Quality.HD
            VIDEO_QUALITY_FHD -> Quality.FHD
            VIDEO_QUALITY_UHD -> Quality.UHD
            else -> Quality.FHD
        }
    }

    private fun videoQualityToKey(quality: Quality): String {
        return when (quality) {
            Quality.SD -> VIDEO_QUALITY_SD
            Quality.HD -> VIDEO_QUALITY_HD
            Quality.UHD -> VIDEO_QUALITY_UHD
            else -> VIDEO_QUALITY_FHD
        }
    }

    private fun loadVideoFps(): FpsMode {
        val saved = prefs?.getString(KEY_VIDEO_FPS, null) ?: return FpsMode.AUTO
        return FpsMode.entries.find { it.name == saved } ?: FpsMode.AUTO
    }

    fun setImageCapture(capture: ImageCapture?) {
        imageCapture = capture
    }

    fun setVideoCapture(capture: VideoCapture<Recorder>?) {
        videoCapture = capture
    }

    fun clearCameraReferences() {
        imageCapture = null
        videoCapture = null
    }

    fun loadLatestMediaThumbnail() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val resolver = getApplication<Application>().contentResolver
                var latestUri: Uri? = null
                var latestDateAdded = -1L

                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DATE_ADDED
                )
                val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

                resolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        val dateAdded = cursor.getLong(1)
                        latestDateAdded = dateAdded
                        latestUri = ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                    }
                }

                resolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        val dateAdded = cursor.getLong(1)
                        if (dateAdded > latestDateAdded) {
                            latestUri = ContentUris.withAppendedId(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                                id
                            )
                        }
                    }
                }

                latestUri?.let { uri ->
                    _uiState.update { current ->
                        if (current.lastCapturedMediaUri == null) {
                            current.copy(lastCapturedMediaUri = uri.toString())
                        } else {
                            current
                        }
                    }
                }
            }
        }
    }

    fun toggleLens() {
        if (uiState.value.isRecording) return
        cancelCountdown()
        _uiState.update { current ->
            val newLens = if (current.lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
            val newFlashMode = if (newLens == CameraSelector.LENS_FACING_FRONT) {
                current.frontPhotoFlashMode
            } else {
                current.backPhotoFlashMode
            }
            current.copy(
                lensFacing = newLens,
                photoFlashMode = newFlashMode,
                zoomLevel = 1f,
                exposureCompensationIndex = 0,
                isVideoHdrSupported = null,
                isVideoSdr60FpsSupported = null,
                isVideoHdr60FpsSupported = null,
                isNightModeActive = current.cameraMode == CameraMode.NIGHT,
                cameraSceneLux = null,
                ambientLuxAtNightActivation = null,
                hasExtensionSceneLuxSample = false
            )
        }
    }

    fun setCameraMode(mode: CameraMode) {
        if (uiState.value.isRecording) return
        cancelCountdown()
        _uiState.update { current ->
            if (current.cameraMode == mode) {
                current
            } else {
                when (mode) {
                    CameraMode.NIGHT -> current.copy(
                        cameraMode = mode,
                        isNightModeActive = true,
                        ambientLuxAtNightActivation = null,
                        hasExtensionSceneLuxSample = false
                    )
                    CameraMode.PHOTO -> current.copy(
                        cameraMode = mode,
                        isNightModeActive = false,
                        cameraSceneLux = null,
                        ambientLuxAtNightActivation = null,
                        hasExtensionSceneLuxSample = false
                    )
                    CameraMode.VIDEO, CameraMode.PRO -> current.copy(
                        cameraMode = mode,
                        isNightModeActive = false,
                        ambientLuxAtNightActivation = null,
                        hasExtensionSceneLuxSample = false
                    )
                }
            }
        }
    }

    fun setZoomLevel(zoom: Float) {
        _uiState.update { it.copy(zoomLevel = zoom) }
    }

    fun setImageCaptureMode(mode: Int) {
        _uiState.update { it.copy(imageCaptureMode = mode) }
    }

    fun toggleVideoStabilization() {
        _uiState.update { current ->
            val nextEnabled = !current.isVideoStabilizationEnabled
            prefs?.edit()?.putBoolean(KEY_VIDEO_STABILIZATION, nextEnabled)?.apply()
            current.copy(isVideoStabilizationEnabled = nextEnabled)
        }
    }

    fun setVideoQuality(quality: Quality) {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            if (current.videoQuality == quality) {
                current
            } else {
                prefs?.edit()?.putString(KEY_VIDEO_QUALITY, videoQualityToKey(quality))?.apply()
                current.copy(videoQuality = quality)
            }
        }
    }

    fun updateVideoCapabilities(
        isHdrSupported: Boolean,
        isSdr60FpsSupported: Boolean,
        isHdr60FpsSupported: Boolean
    ) {
        _uiState.update { current ->
            val effectiveHdr = current.isVideoHdrEnabled && isHdrSupported
            val canUse60Fps = if (effectiveHdr) isHdr60FpsSupported else isSdr60FpsSupported
            val nextFps = if (current.videoFps == FpsMode.FPS_60 && !canUse60Fps) {
                FpsMode.AUTO
            } else {
                current.videoFps
            }
            current.copy(
                isVideoHdrSupported = isHdrSupported,
                isVideoSdr60FpsSupported = isSdr60FpsSupported,
                isVideoHdr60FpsSupported = isHdr60FpsSupported,
                videoFps = nextFps
            )
        }
    }

    fun setVideoFps(fps: FpsMode) {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            val updated = if (fps != FpsMode.FPS_60) {
                current.copy(videoFps = fps)
            } else {
                val effectiveHdr = current.isVideoHdrEnabled && current.isVideoHdrSupported != false
                when {
                    effectiveHdr && current.isVideoHdr60FpsSupported == true -> {
                        current.copy(videoFps = FpsMode.FPS_60)
                    }
                    effectiveHdr && current.isVideoHdr60FpsSupported == false -> {
                        if (current.isVideoSdr60FpsSupported != false) {
                            current.copy(videoFps = FpsMode.FPS_60, isVideoHdrEnabled = false)
                        } else {
                            current
                        }
                    }
                    effectiveHdr -> {
                        current.copy(videoFps = FpsMode.FPS_60, isVideoHdrEnabled = false)
                    }
                    current.isVideoSdr60FpsSupported == false -> current
                    else -> current.copy(videoFps = FpsMode.FPS_60)
                }
            }
            if (updated.videoFps != current.videoFps || updated.isVideoHdrEnabled != current.isVideoHdrEnabled) {
                prefs?.edit()
                    ?.putString(KEY_VIDEO_FPS, updated.videoFps.name)
                    ?.putBoolean(KEY_VIDEO_HDR, updated.isVideoHdrEnabled)
                    ?.apply()
            }
            updated
        }
    }

    fun toggleVideoHdr() {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            if (!current.isVideoHdrEnabled && current.isVideoHdrSupported == false) {
                return@update current
            }
            val nextHdr = !current.isVideoHdrEnabled
            val nextFps = if (
                nextHdr &&
                current.videoFps == FpsMode.FPS_60 &&
                current.isVideoHdr60FpsSupported != true
            ) {
                FpsMode.AUTO
            } else {
                current.videoFps
            }
            prefs?.edit()
                ?.putBoolean(KEY_VIDEO_HDR, nextHdr)
                ?.putString(KEY_VIDEO_FPS, nextFps.name)
                ?.apply()
            current.copy(isVideoHdrEnabled = nextHdr, videoFps = nextFps)
        }
    }

    fun toggleAudioEnabled() {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            val nextEnabled = !current.isAudioEnabled
            prefs?.edit()?.putBoolean(KEY_VIDEO_AUDIO_ENABLED, nextEnabled)?.apply()
            current.copy(isAudioEnabled = nextEnabled)
        }
    }

    fun toggleAutoNightMode() {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            val nextEnabled = !current.isAutoNightModeEnabled
            prefs?.edit()?.putBoolean(KEY_AUTO_NIGHT_MODE, nextEnabled)?.apply()
            current.copy(
                isAutoNightModeEnabled = nextEnabled,
                isNightModeActive = if (!nextEnabled) false else current.isNightModeActive,
                ambientLuxAtNightActivation = if (!nextEnabled) null else current.ambientLuxAtNightActivation,
                hasExtensionSceneLuxSample = if (!nextEnabled) false else current.hasExtensionSceneLuxSample
            )
        }
    }

    fun setNightModeActive(active: Boolean) {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            if (current.isNightModeActive == active) {
                current
            } else if (current.photoCaptureProgress != null && current.isAutoNightModeEnabled) {
                // Keep session stable while a Night Sight multi-frame capture is actively saving
                current
            } else if (active) {
                current.copy(
                    isNightModeActive = true,
                    ambientLuxAtNightActivation = current.ambientLux,
                    hasExtensionSceneLuxSample = false
                )
            } else {
                current.copy(
                    isNightModeActive = false,
                    ambientLuxAtNightActivation = null,
                    hasExtensionSceneLuxSample = false
                )
            }
        }
    }

    fun cyclePhotoFlashMode() {
        _uiState.update { current ->
            val nextMode = when (current.photoFlashMode) {
                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                else -> ImageCapture.FLASH_MODE_OFF
            }
            val updated = if (current.lensFacing == CameraSelector.LENS_FACING_FRONT) {
                prefs?.edit()?.putInt(KEY_FRONT_FLASH_MODE, nextMode)?.apply()
                current.copy(
                    photoFlashMode = nextMode,
                    frontPhotoFlashMode = nextMode
                )
            } else {
                prefs?.edit()?.putInt(KEY_BACK_FLASH_MODE, nextMode)?.apply()
                current.copy(
                    photoFlashMode = nextMode,
                    backPhotoFlashMode = nextMode
                )
            }
            if ( updated.cameraMode == CameraMode.PHOTO &&
                isFlashOverridingAutoNight(updated) &&
                updated.isNightModeActive
            ) {
                updated.copy(
                    isNightModeActive = false,
                    ambientLuxAtNightActivation = null,
                    hasExtensionSceneLuxSample = false
                )
            } else {
                updated
            }
        }
    }

    fun toggleTorch() {
        _uiState.update { it.copy(isTorchEnabled = !it.isTorchEnabled) }
    }

    fun cycleAspectRatio() {
        if (uiState.value.isRecording) return
        _uiState.update { current ->
            val entries = AspectRatioMode.entries
            val nextIndex = (entries.indexOf(current.aspectRatioMode) + 1) % entries.size
            current.copy(aspectRatioMode = entries[nextIndex])
        }
    }

    fun cycleTimerMode() {
        if (uiState.value.isRecording) return
        cancelCountdown()
        _uiState.update { current ->
            val entries = TimerMode.entries
            val nextIndex = (entries.indexOf(current.timerMode) + 1) % entries.size
            current.copy(timerMode = entries[nextIndex])
        }
    }

    fun toggleGrid() {
        _uiState.update { it.copy(isGridEnabled = !it.isGridEnabled) }
    }

    fun toggleLeveler() {
        _uiState.update { it.copy(isLevelerEnabled = !it.isLevelerEnabled) }
    }

    fun toggleHistogram() {
        _uiState.update { it.copy(isHistogramEnabled = !it.isHistogramEnabled) }
    }

    fun updateExposureCapabilities(minIndex: Int, maxIndex: Int, step: Float) {
        _uiState.update {
            it.copy(
                exposureCompensationRangeMin = minIndex,
                exposureCompensationRangeMax = maxIndex,
                exposureCompensationStep = step,
                exposureCompensationIndex = it.exposureCompensationIndex.coerceIn(minIndex, maxIndex)
            )
        }
    }

    fun setExposureCompensationIndex(index: Int) {
        _uiState.update { current ->
            val coerced = index.coerceIn(current.exposureCompensationRangeMin, current.exposureCompensationRangeMax)
            current.copy(exposureCompensationIndex = coerced)
        }
    }

    fun setProIso(iso: Int?) {
        _uiState.update { it.copy(proIso = iso) }
    }

    fun setProShutterSpeed(shutterNs: Long?) {
        _uiState.update { it.copy(proShutterSpeedNs = shutterNs) }
    }

    fun setProWhiteBalance(wb: WhiteBalanceMode) {
        _uiState.update { it.copy(proWhiteBalance = wb) }
    }

    fun setProFocusDistance(distance: Float?) {
        _uiState.update { it.copy(proFocusDistance = distance) }
    }

    fun resetProControls() {
        _uiState.update {
            it.copy(
                proIso = null,
                proShutterSpeedNs = null,
                proWhiteBalance = WhiteBalanceMode.AUTO,
                proFocusDistance = null,
                exposureCompensationIndex = 0
            )
        }
    }

    fun updateHistogramBins(bins: List<Float>) {
        _uiState.update { it.copy(histogramBins = bins) }
    }

    fun updateAmbientLux(lux: Float) {
        if (!lux.isFinite() || lux < 0f) return
        _uiState.update { it.copy(ambientLux = lux) }
    }

    fun updateCameraSceneLux(sceneLux: Float, fromExtensionSession: Boolean = false) {
        if (!sceneLux.isFinite() || sceneLux < 0f) return
        _uiState.update { current ->
            current.copy(
                cameraSceneLux = sceneLux,
                hasExtensionSceneLuxSample = if (fromExtensionSession && current.isNightModeActive) {
                    true
                } else {
                    current.hasExtensionSceneLuxSample
                }
            )
        }
    }

    internal fun isFlashOverridingAutoNight(state: CameraUiState = uiState.value): Boolean {
        return state.photoFlashMode == ImageCapture.FLASH_MODE_ON
    }

    /**
     * Evaluates whether Auto Night Sight should transition ON (`true`), OFF (`false`),
     * or stay in its current state (`null`).
     */
    internal fun evaluateAutoNightTarget(state: CameraUiState = uiState.value): Boolean? {
        if (state.cameraMode == CameraMode.NIGHT) {
            return if (!state.isNightModeActive) true else null
        }

        if (!state.isAutoNightModeEnabled ||
            state.cameraMode != CameraMode.PHOTO ||
            isFlashOverridingAutoNight(state)
        ) {
            return if (state.isNightModeActive) false else null
        }

        if (state.photoCaptureProgress != null) {
            return null
        }

        return if (!state.isNightModeActive) {
            val sceneLux = state.cameraSceneLux
            val ambient = state.ambientLux
            val isCameraSceneDark = sceneLux != null && sceneLux < SCENE_LUX_ENTER_THRESHOLD
            val isAmbientDark = ambient != null &&
                ambient < AMBIENT_LUX_ENTER_THRESHOLD &&
                (sceneLux == null || sceneLux < AMBIENT_ASSIST_MAX_SCENE_LUX)
            if (isCameraSceneDark || isAmbientDark) true else null
        } else {
            val sceneLux = state.cameraSceneLux
            val ambient = state.ambientLux
            if (state.hasExtensionSceneLuxSample && sceneLux != null) {
                val requiredExitSceneLux = if (ambient != null && ambient < AMBIENT_LUX_ENTER_THRESHOLD) {
                    AMBIENT_ASSIST_EXIT_SCENE_LUX
                } else {
                    SCENE_LUX_EXIT_THRESHOLD
                }
                if (sceneLux > requiredExitSceneLux) false else null
            } else {
                val baselineAmbient = state.ambientLuxAtNightActivation
                val adaptiveExitThreshold = if (baselineAmbient != null) {
                    maxOf(AMBIENT_LUX_EXIT_MIN_THRESHOLD, baselineAmbient * 2.2f + 15.0f)
                } else {
                    AMBIENT_LUX_EXIT_MIN_THRESHOLD
                }
                if (ambient != null && ambient > adaptiveExitThreshold) false else null
            }
        }
    }

    internal fun shouldTriggerFrontScreenFlash(state: CameraUiState = uiState.value): Boolean {
        if (state.lensFacing != CameraSelector.LENS_FACING_FRONT) return false
        if (state.cameraMode == CameraMode.NIGHT) return false
        return when (state.photoFlashMode) {
            ImageCapture.FLASH_MODE_ON -> true
            ImageCapture.FLASH_MODE_AUTO -> {
                if (state.cameraMode == CameraMode.PHOTO &&
                    state.isAutoNightModeEnabled &&
                    state.isNightModeActive
                ) {
                    false
                } else {
                    val lux = state.ambientLux
                    if (lux != null) {
                        lux < FRONT_AUTO_FLASH_LUX_THRESHOLD
                    } else {
                        state.isNightModeActive
                    }
                }
            }
            else -> false
        }
    }

    fun onShutterTriggered() {
        if (uiState.value.cameraMode == CameraMode.VIDEO) {
            captureVideo()
        } else {
            triggerPhotoWithOptionalTimer()
        }
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _uiState.update { it.copy(countdownSecondsRemaining = null) }
    }

    private fun triggerPhotoWithOptionalTimer() {
        if (countdownJob?.isActive == true) {
            cancelCountdown()
            return
        }
        val seconds = uiState.value.timerMode.seconds
        if (seconds <= 0) {
            capturePhoto()
        } else {
            countdownJob = viewModelScope.launch {
                for (remaining in seconds downTo 1) {
                    _uiState.update { it.copy(countdownSecondsRemaining = remaining) }
                    delay(1000L)
                }
                _uiState.update { it.copy(countdownSecondsRemaining = null) }
                capturePhoto()
            }
        }
    }

    fun capturePhoto() {
        val imageCapture = imageCapture ?: return
        if (uiState.value.photoCaptureProgress != null) return

        viewModelScope.launch {
            val useScreenFlash = shouldTriggerFrontScreenFlash()
            val showImmediateHoldStill = !useScreenFlash && (
                uiState.value.cameraMode == CameraMode.NIGHT ||
                    (uiState.value.cameraMode == CameraMode.PHOTO && uiState.value.isNightModeActive)
            )

            if (useScreenFlash) {
                _uiState.update { it.copy(isScreenFlashActive = true) }
                delay(180L)
            } else {
                _uiState.update {
                    it.copy(
                        shutterFlashTrigger = System.currentTimeMillis(),
                        photoCaptureProgress = if (showImmediateHoldStill) 0 else it.photoCaptureProgress
                    )
                }
            }

            val name = SimpleDateFormat(FILENAME_FORMAT, Locale.US).format(System.currentTimeMillis())
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ProCameraX")
            }

            val metadata = ImageCapture.Metadata().apply {
                isReversedHorizontal = uiState.value.lensFacing == CameraSelector.LENS_FACING_FRONT
            }

            val outputOptions = ImageCapture.OutputFileOptions.Builder(
                getApplication<Application>().contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues
            ).setMetadata(metadata).build()

            imageCapture.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(getApplication()),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onError(exc: ImageCaptureException) {
                        Log.e(TAG, "Photo capture failed: ${exc.message}", exc)
                        _uiState.update {
                            it.copy(
                                photoCaptureProgress = null,
                                isScreenFlashActive = false
                            )
                        }
                    }

                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        val msg = "Photo capture succeeded: ${output.savedUri}"
                        Log.d(TAG, msg)
                        _uiState.update {
                            it.copy(
                                lastCapturedMediaUri = output.savedUri.toString(),
                                photoCaptureProgress = null,
                                isScreenFlashActive = false
                            )
                        }
                    }

                    override fun onCaptureProcessProgressed(progress: Int) {
                        _uiState.update { it.copy(photoCaptureProgress = progress) }
                    }
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun captureVideo() {
        val videoCapture = this.videoCapture ?: return

        val curRecording = recording
        if (curRecording != null) {
            curRecording.stop()
            recording = null
            _uiState.update {
                it.copy(
                    isRecording = false,
                    isRecordingPaused = false,
                    recordingDurationSeconds = 0L
                )
            }
            return
        }

        val name = SimpleDateFormat(FILENAME_FORMAT, Locale.US).format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ProCameraX")
        }

        val mediaStoreOutputOptions = MediaStoreOutputOptions.Builder(
            getApplication<Application>().contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        val hasAudioPermission = ContextCompat.checkSelfPermission(
            getApplication(),
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        recording = videoCapture.output
            .prepareRecording(getApplication(), mediaStoreOutputOptions)
            .apply {
                if (hasAudioPermission && uiState.value.isAudioEnabled) {
                    withAudioEnabled()
                }
            }
            .start(ContextCompat.getMainExecutor(getApplication())) { recordEvent ->
                when (recordEvent) {
                    is VideoRecordEvent.Start -> {
                        _uiState.update {
                            it.copy(
                                isRecording = true,
                                isRecordingPaused = false,
                                recordingDurationSeconds = 0L
                            )
                        }
                    }
                    is VideoRecordEvent.Status -> {
                        val seconds = TimeUnit.NANOSECONDS.toSeconds(
                            recordEvent.recordingStats.recordedDurationNanos
                        )
                        _uiState.update { it.copy(recordingDurationSeconds = seconds) }
                    }
                    is VideoRecordEvent.Pause -> {
                        _uiState.update { it.copy(isRecordingPaused = true) }
                    }
                    is VideoRecordEvent.Resume -> {
                        _uiState.update { it.copy(isRecordingPaused = false) }
                    }
                    is VideoRecordEvent.Finalize -> {
                        if (!recordEvent.hasError()) {
                            val msg = "Video capture succeeded: ${recordEvent.outputResults.outputUri}"
                            Log.d(TAG, msg)
                            _uiState.update {
                                it.copy(
                                    lastCapturedMediaUri = recordEvent.outputResults.outputUri.toString(),
                                    isRecording = false,
                                    isRecordingPaused = false,
                                    recordingDurationSeconds = 0L
                                )
                            }
                        } else {
                            recording?.close()
                            recording = null
                            Log.e(TAG, "Video capture ends with error: ${recordEvent.error}")
                            _uiState.update {
                                it.copy(
                                    isRecording = false,
                                    isRecordingPaused = false,
                                    recordingDurationSeconds = 0L
                                )
                            }
                        }
                    }
                }
            }
    }

    fun togglePauseResumeVideo() {
        val curRecording = recording ?: return
        if (!uiState.value.isRecording) return
        if (uiState.value.isRecordingPaused) {
            curRecording.resume()
        } else {
            curRecording.pause()
        }
    }

    companion object {
        private const val TAG = "CameraViewModel"
        private const val FILENAME_FORMAT = "yyyy-MM-dd-HH-mm-ss-SSS"
        internal const val PREFS_NAME = "procamerax_preferences"
        internal const val KEY_BACK_FLASH_MODE = "pref_back_photo_flash_mode"
        internal const val KEY_FRONT_FLASH_MODE = "pref_front_photo_flash_mode"
        internal const val KEY_AUTO_NIGHT_MODE = "pref_auto_night_mode"
        internal const val KEY_VIDEO_QUALITY = "pref_video_quality"
        internal const val KEY_VIDEO_FPS = "pref_video_fps"
        internal const val KEY_VIDEO_STABILIZATION = "pref_video_stabilization"
        internal const val KEY_VIDEO_HDR = "pref_video_hdr"
        internal const val KEY_VIDEO_AUDIO_ENABLED = "pref_video_audio_enabled"
        private const val VIDEO_QUALITY_SD = "SD"
        private const val VIDEO_QUALITY_HD = "HD"
        private const val VIDEO_QUALITY_FHD = "FHD"
        private const val VIDEO_QUALITY_UHD = "UHD"
        internal const val FRONT_AUTO_FLASH_LUX_THRESHOLD = 20.0f
        internal const val SCENE_LUX_ENTER_THRESHOLD = 45.0f
        internal const val SCENE_LUX_EXIT_THRESHOLD = 80.0f
        internal const val AMBIENT_LUX_ENTER_THRESHOLD = 20.0f
        internal const val AMBIENT_ASSIST_MAX_SCENE_LUX = 140.0f
        internal const val AMBIENT_ASSIST_EXIT_SCENE_LUX = 180.0f
        internal const val AMBIENT_LUX_EXIT_MIN_THRESHOLD = 45.0f
        internal const val AUTO_NIGHT_ENTER_DEBOUNCE_MS = 750L
        internal const val AUTO_NIGHT_EXIT_DEBOUNCE_MS = 1500L
        private const val DEFAULT_LENS_APERTURE = 1.8

        /**
         * Estimates unbiased camera scene illuminance (lux) from Camera2 Auto-Exposure metadata,
         * accounting for post-RAW digital ISP sensitivity boost (used heavily on Pixel Tensor ISPs)
         * and removing intentional user exposure compensation bias so manual EV adjustments do not
         * falsely trigger or suppress Auto Night Sight.
         */
        internal fun computeSceneLuxFromCaptureMetadata(
            iso: Int?,
            exposureTimeNs: Long?,
            aperture: Float?,
            postRawSensitivityBoost: Int? = null,
            aeCompensationIndex: Int = 0,
            exposureCompensationStep: Float = 0.33f,
            aeMode: Int? = null,
            aeState: Int? = null
        ): Float? {
            if (aeMode == CameraMetadata.CONTROL_AE_MODE_OFF) return null
            if (aeState == CameraMetadata.CONTROL_AE_STATE_INACTIVE) return null
            if (iso == null || iso <= 0) return null
            if (exposureTimeNs == null || exposureTimeNs <= 0L) return null

            val fNumber = if (aperture != null && aperture > 0f) {
                aperture.toDouble()
            } else {
                DEFAULT_LENS_APERTURE
            }
            val exposureSeconds = exposureTimeNs.toDouble() / 1_000_000_000.0
            if (exposureSeconds <= 0.0) return null

            val boostMultiplier = if (postRawSensitivityBoost != null && postRawSensitivityBoost > 0) {
                postRawSensitivityBoost.toDouble() / 100.0
            } else {
                1.0
            }
            val totalIso = iso.toDouble() * boostMultiplier
            if (totalIso <= 0.0) return null

            val effectiveLux = 2.5 * ((fNumber * fNumber) / exposureSeconds) * (100.0 / totalIso)
            val evBias = aeCompensationIndex.toDouble() * exposureCompensationStep.toDouble()
            val unbiasedLux = effectiveLux * 2.0.pow(evBias)

            return unbiasedLux.toFloat().takeIf { it.isFinite() && it >= 0f }
        }
    }
}
