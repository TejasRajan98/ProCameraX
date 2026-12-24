package com.example.procamerax.viewmodel

import android.app.Application
import android.content.SharedPreferences
import android.hardware.camera2.CameraMetadata
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.video.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CameraViewModelTest {

    private lateinit var viewModel: CameraViewModel

    @Before
    fun setUp() {
        viewModel = CameraViewModel(Application())
    }

    @Test
    fun `initial state has expected defaults`() {
        val state = viewModel.uiState.value
        assertEquals(CameraSelector.LENS_FACING_BACK, state.lensFacing)
        assertEquals(CameraMode.PHOTO, state.cameraMode)
        assertEquals(ImageCapture.FLASH_MODE_AUTO, state.photoFlashMode)
        assertEquals(ImageCapture.FLASH_MODE_AUTO, state.backPhotoFlashMode)
        assertEquals(ImageCapture.FLASH_MODE_OFF, state.frontPhotoFlashMode)
        assertTrue(state.isAutoNightModeEnabled)
        assertFalse(state.isNightModeActive)
        assertEquals(1f, state.zoomLevel, 0.001f)
        assertEquals(AspectRatioMode.RATIO_4_3, state.aspectRatioMode)
        assertEquals(TimerMode.OFF, state.timerMode)
        assertFalse(state.isRecording)
    }

    @Test
    fun `toggleLens switches between back and front and resets zoom and EV`() {
        viewModel.setZoomLevel(5f)
        viewModel.updateExposureCapabilities(-6, 6, 0.33f)
        viewModel.setExposureCompensationIndex(4)
        viewModel.updateCameraSceneLux(8f)
        viewModel.setNightModeActive(true)

        viewModel.toggleLens()
        assertEquals(CameraSelector.LENS_FACING_FRONT, viewModel.uiState.value.lensFacing)
        assertEquals(ImageCapture.FLASH_MODE_OFF, viewModel.uiState.value.photoFlashMode)
        assertEquals(1f, viewModel.uiState.value.zoomLevel, 0.001f)
        assertEquals(0, viewModel.uiState.value.exposureCompensationIndex)
        assertFalse(viewModel.uiState.value.isNightModeActive)
        assertNull(viewModel.uiState.value.cameraSceneLux)

        viewModel.toggleLens()
        assertEquals(CameraSelector.LENS_FACING_BACK, viewModel.uiState.value.lensFacing)
        assertEquals(ImageCapture.FLASH_MODE_AUTO, viewModel.uiState.value.photoFlashMode)
    }

    @Test
    fun `60fps and video HDR fall back when capabilities are unknown or unsupported`() {
        // Unknown (null) capabilities preserve conservative mutual exclusion
        viewModel.toggleVideoHdr()
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)

        // Selecting 60 FPS disables HDR when HDR+60fps is not confirmed supported
        viewModel.setVideoFps(FpsMode.FPS_60)
        assertEquals(FpsMode.FPS_60, viewModel.uiState.value.videoFps)
        assertFalse(viewModel.uiState.value.isVideoHdrEnabled)

        // Enabling HDR resets 60 FPS to AUTO when HDR+60fps is not confirmed supported
        viewModel.toggleVideoHdr()
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.AUTO, viewModel.uiState.value.videoFps)

        // Explicitly unsupported HDR+60fps with supported SDR 60fps keeps the same fallback
        viewModel.updateVideoCapabilities(
            isHdrSupported = true,
            isSdr60FpsSupported = true,
            isHdr60FpsSupported = false
        )
        viewModel.setVideoFps(FpsMode.FPS_60)
        assertEquals(FpsMode.FPS_60, viewModel.uiState.value.videoFps)
        assertFalse(viewModel.uiState.value.isVideoHdrEnabled)

        viewModel.toggleVideoHdr()
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.AUTO, viewModel.uiState.value.videoFps)
    }

    @Test
    fun `60fps and video HDR coexist when supported and downgrade cleanly on capability change`() {
        viewModel.updateVideoCapabilities(
            isHdrSupported = true,
            isSdr60FpsSupported = true,
            isHdr60FpsSupported = true
        )

        viewModel.toggleVideoHdr()
        viewModel.setVideoFps(FpsMode.FPS_60)
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.FPS_60, viewModel.uiState.value.videoFps)

        // Turning HDR off and back on preserves 60 FPS when supported
        viewModel.toggleVideoHdr()
        assertFalse(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.FPS_60, viewModel.uiState.value.videoFps)
        viewModel.toggleVideoHdr()
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.FPS_60, viewModel.uiState.value.videoFps)

        // Switching to a resolution/setting without HDR+60fps coerces FPS to AUTO while keeping HDR
        viewModel.updateVideoCapabilities(
            isHdrSupported = true,
            isSdr60FpsSupported = true,
            isHdr60FpsSupported = false
        )
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.AUTO, viewModel.uiState.value.videoFps)
    }

    @Test
    fun `video capability checks handle unsupported HDR and unsupported 60fps`() {
        // Neither HDR nor 60fps supported
        viewModel.updateVideoCapabilities(
            isHdrSupported = false,
            isSdr60FpsSupported = false,
            isHdr60FpsSupported = false
        )
        viewModel.toggleVideoHdr()
        assertFalse(viewModel.uiState.value.isVideoHdrEnabled)
        viewModel.setVideoFps(FpsMode.FPS_60)
        assertEquals(FpsMode.AUTO, viewModel.uiState.value.videoFps)

        // HDR supported at 30fps only, SDR 60fps also unsupported -> requesting 60fps keeps HDR on
        viewModel.updateVideoCapabilities(
            isHdrSupported = true,
            isSdr60FpsSupported = false,
            isHdr60FpsSupported = false
        )
        viewModel.toggleVideoHdr()
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        viewModel.setVideoFps(FpsMode.FPS_60)
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
        assertEquals(FpsMode.AUTO, viewModel.uiState.value.videoFps)

        // Switching to a lens without HDR resets capability cache; SDR 60fps remains allowed
        viewModel.toggleLens()
        assertNull(viewModel.uiState.value.isVideoHdrSupported)
        assertNull(viewModel.uiState.value.isVideoSdr60FpsSupported)
        assertNull(viewModel.uiState.value.isVideoHdr60FpsSupported)

        viewModel.updateVideoCapabilities(
            isHdrSupported = false,
            isSdr60FpsSupported = true,
            isHdr60FpsSupported = false
        )
        viewModel.setVideoFps(FpsMode.FPS_60)
        assertEquals(FpsMode.FPS_60, viewModel.uiState.value.videoFps)
        // Rear lens HDR preference is preserved even while front lens falls back to SDR
        assertTrue(viewModel.uiState.value.isVideoHdrEnabled)
    }

    @Test
    fun `exposure compensation index is clamped to capabilities range`() {
        viewModel.updateExposureCapabilities(minIndex = -4, maxIndex = 4, step = 0.5f)
        viewModel.setExposureCompensationIndex(10)
        assertEquals(4, viewModel.uiState.value.exposureCompensationIndex)

        viewModel.setExposureCompensationIndex(-9)
        assertEquals(-4, viewModel.uiState.value.exposureCompensationIndex)
    }

    @Test
    fun `cycleAspectRatio and cycleTimerMode cycle through all options`() {
        assertEquals(AspectRatioMode.RATIO_4_3, viewModel.uiState.value.aspectRatioMode)
        viewModel.cycleAspectRatio()
        assertEquals(AspectRatioMode.RATIO_16_9, viewModel.uiState.value.aspectRatioMode)
        viewModel.cycleAspectRatio()
        assertEquals(AspectRatioMode.RATIO_1_1, viewModel.uiState.value.aspectRatioMode)
        viewModel.cycleAspectRatio()
        assertEquals(AspectRatioMode.RATIO_FULL, viewModel.uiState.value.aspectRatioMode)
        viewModel.cycleAspectRatio()
        assertEquals(AspectRatioMode.RATIO_4_3, viewModel.uiState.value.aspectRatioMode)

        assertEquals(TimerMode.OFF, viewModel.uiState.value.timerMode)
        viewModel.cycleTimerMode()
        assertEquals(TimerMode.SEC_3, viewModel.uiState.value.timerMode)
        viewModel.cycleTimerMode()
        assertEquals(TimerMode.SEC_10, viewModel.uiState.value.timerMode)
        viewModel.cycleTimerMode()
        assertEquals(TimerMode.OFF, viewModel.uiState.value.timerMode)
    }

    @Test
    fun `pro manual controls update and reset cleanly`() {
        viewModel.setCameraMode(CameraMode.PRO)
        viewModel.setProIso(800)
        viewModel.setProShutterSpeed(4_000_000L)
        viewModel.setProWhiteBalance(WhiteBalanceMode.DAYLIGHT)
        viewModel.setProFocusDistance(0.65f)

        val modified = viewModel.uiState.value
        assertEquals(800, modified.proIso)
        assertEquals(4_000_000L, modified.proShutterSpeedNs)
        assertEquals(WhiteBalanceMode.DAYLIGHT, modified.proWhiteBalance)
        assertEquals(0.65f, modified.proFocusDistance!!, 0.001f)

        viewModel.resetProControls()
        val reset = viewModel.uiState.value
        assertNull(reset.proIso)
        assertNull(reset.proShutterSpeedNs)
        assertEquals(WhiteBalanceMode.AUTO, reset.proWhiteBalance)
        assertNull(reset.proFocusDistance)
        assertEquals(0, reset.exposureCompensationIndex)
    }

    @Test
    fun `cyclePhotoFlashMode cycles AUTO to ON to OFF`() {
        assertEquals(ImageCapture.FLASH_MODE_AUTO, viewModel.uiState.value.photoFlashMode)
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_ON, viewModel.uiState.value.photoFlashMode)
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_OFF, viewModel.uiState.value.photoFlashMode)
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_AUTO, viewModel.uiState.value.photoFlashMode)
    }

    @Test
    fun `flash settings are remembered per lens and across app restarts`() {
        val prefs = InMemorySharedPreferences()
        val app = object : Application() {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

        val firstSessionVm = CameraViewModel(app)
        // Back defaults to AUTO, Front defaults to OFF
        assertEquals(ImageCapture.FLASH_MODE_AUTO, firstSessionVm.uiState.value.photoFlashMode)
        firstSessionVm.toggleLens()
        assertEquals(ImageCapture.FLASH_MODE_OFF, firstSessionVm.uiState.value.photoFlashMode)

        // Change front flash from OFF -> AUTO -> ON
        firstSessionVm.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_AUTO, firstSessionVm.uiState.value.photoFlashMode)
        firstSessionVm.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_ON, firstSessionVm.uiState.value.photoFlashMode)

        // Switch back to back camera and change back flash from AUTO -> ON -> OFF
        firstSessionVm.toggleLens()
        assertEquals(ImageCapture.FLASH_MODE_AUTO, firstSessionVm.uiState.value.photoFlashMode)
        firstSessionVm.cyclePhotoFlashMode()
        firstSessionVm.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_OFF, firstSessionVm.uiState.value.photoFlashMode)

        // Simulate app restart with a new ViewModel instance sharing the same preferences
        val restartedVm = CameraViewModel(app)
        assertEquals(ImageCapture.FLASH_MODE_OFF, restartedVm.uiState.value.photoFlashMode)
        restartedVm.toggleLens()
        assertEquals(ImageCapture.FLASH_MODE_ON, restartedVm.uiState.value.photoFlashMode)
    }

    @Test
    fun `front camera auto flash only triggers screen flash in low ambient light`() {
        // Switch to front camera (defaults to FLASH_MODE_OFF)
        viewModel.toggleLens()
        assertEquals(CameraSelector.LENS_FACING_FRONT, viewModel.uiState.value.lensFacing)
        assertEquals(ImageCapture.FLASH_MODE_OFF, viewModel.uiState.value.photoFlashMode)
        assertFalse(viewModel.shouldTriggerFrontScreenFlash())

        // Cycle to FLASH_MODE_AUTO
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_AUTO, viewModel.uiState.value.photoFlashMode)

        // Sufficient ambient light (e.g., 150 lux) -> should NOT flash screen
        viewModel.updateAmbientLux(150f)
        assertFalse(viewModel.shouldTriggerFrontScreenFlash())

        // Low ambient light (e.g., 8 lux < 20 lux threshold) -> SHOULD flash screen
        viewModel.updateAmbientLux(8f)
        assertTrue(viewModel.shouldTriggerFrontScreenFlash())

        // Cycle to FLASH_MODE_ON -> SHOULD flash screen even in bright light
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_ON, viewModel.uiState.value.photoFlashMode)
        viewModel.updateAmbientLux(300f)
        assertTrue(viewModel.shouldTriggerFrontScreenFlash())
    }

    @Test
    fun `auto night mode preference is persisted across app restarts`() {
        val prefs = InMemorySharedPreferences()
        val app = object : Application() {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

        val firstSessionVm = CameraViewModel(app)
        assertTrue(firstSessionVm.uiState.value.isAutoNightModeEnabled)

        firstSessionVm.toggleAutoNightMode()
        assertFalse(firstSessionVm.uiState.value.isAutoNightModeEnabled)

        val restartedVm = CameraViewModel(app)
        assertFalse(restartedVm.uiState.value.isAutoNightModeEnabled)

        restartedVm.toggleAutoNightMode()
        assertTrue(restartedVm.uiState.value.isAutoNightModeEnabled)
        assertTrue(CameraViewModel(app).uiState.value.isAutoNightModeEnabled)
    }

    @Test
    fun `video mode settings are persisted across app restarts`() {
        val prefs = InMemorySharedPreferences()
        val app = object : Application() {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

        val firstSessionVm = CameraViewModel(app)
        assertEquals(Quality.FHD, firstSessionVm.uiState.value.videoQuality)
        assertEquals(FpsMode.AUTO, firstSessionVm.uiState.value.videoFps)
        assertTrue(firstSessionVm.uiState.value.isVideoStabilizationEnabled)
        assertFalse(firstSessionVm.uiState.value.isVideoHdrEnabled)
        assertTrue(firstSessionVm.uiState.value.isAudioEnabled)

        firstSessionVm.updateVideoCapabilities(
            isHdrSupported = true,
            isSdr60FpsSupported = true,
            isHdr60FpsSupported = true
        )
        firstSessionVm.setVideoQuality(Quality.UHD)
        firstSessionVm.toggleVideoHdr()
        firstSessionVm.setVideoFps(FpsMode.FPS_60)
        firstSessionVm.toggleVideoStabilization()
        firstSessionVm.toggleAudioEnabled()

        val restartedVm = CameraViewModel(app)
        assertEquals(Quality.UHD, restartedVm.uiState.value.videoQuality)
        assertEquals(FpsMode.FPS_60, restartedVm.uiState.value.videoFps)
        assertFalse(restartedVm.uiState.value.isVideoStabilizationEnabled)
        assertTrue(restartedVm.uiState.value.isVideoHdrEnabled)
        assertFalse(restartedVm.uiState.value.isAudioEnabled)

        // Capability-driven fallback must NOT overwrite the saved 60 FPS preference
        restartedVm.updateVideoCapabilities(
            isHdrSupported = true,
            isSdr60FpsSupported = true,
            isHdr60FpsSupported = false
        )
        assertEquals(FpsMode.AUTO, restartedVm.uiState.value.videoFps)
        assertEquals(FpsMode.FPS_60, CameraViewModel(app).uiState.value.videoFps)

        // Invalid persisted values safely fall back to defaults
        prefs.edit()
            .putString(CameraViewModel.KEY_VIDEO_QUALITY, "UNKNOWN")
            .putString(CameraViewModel.KEY_VIDEO_FPS, "FPS_999")
            .apply()
        val sanitizedVm = CameraViewModel(app)
        assertEquals(Quality.FHD, sanitizedVm.uiState.value.videoQuality)
        assertEquals(FpsMode.AUTO, sanitizedVm.uiState.value.videoFps)
    }

    @Test
    fun `computeSceneLuxFromCaptureMetadata accurately estimates scene lux and removes EV bias`() {
        // Bright outdoor scene: ISO 50, 1/2000s (500,000 ns), f/1.68
        val daylightLux = CameraViewModel.computeSceneLuxFromCaptureMetadata(
            iso = 50,
            exposureTimeNs = 500_000L,
            aperture = 1.68f
        )
        assertNotNull(daylightLux)
        assertTrue(daylightLux!! > 10_000f)

        // Low-light scene on Pixel Pro wide lens: ISO 1600, 1/20s (50,000,000 ns), f/1.68 -> ~8.8 lux
        val nightSceneLux = CameraViewModel.computeSceneLuxFromCaptureMetadata(
            iso = 1600,
            exposureTimeNs = 50_000_000L,
            aperture = 1.68f
        )
        assertNotNull(nightSceneLux)
        assertTrue(nightSceneLux!! < CameraViewModel.SCENE_LUX_ENTER_THRESHOLD)

        // EV compensation invariance: ~60 lux indoor scene at 0 EV vs +2 EV (4x ISO boost)
        val zeroEvLux = CameraViewModel.computeSceneLuxFromCaptureMetadata(
            iso = 400,
            exposureTimeNs = 30_000_000L,
            aperture = 1.7f,
            aeCompensationIndex = 0,
            exposureCompensationStep = 0.5f
        )
        val plusTwoEvLux = CameraViewModel.computeSceneLuxFromCaptureMetadata(
            iso = 1600,
            exposureTimeNs = 30_000_000L,
            aperture = 1.7f,
            aeCompensationIndex = 4,
            exposureCompensationStep = 0.5f
        )
        assertNotNull(zeroEvLux)
        assertNotNull(plusTwoEvLux)
        assertEquals(zeroEvLux!!, plusTwoEvLux!!, 0.5f)
        assertTrue(plusTwoEvLux > CameraViewModel.SCENE_LUX_ENTER_THRESHOLD)

        // Manual AE_MODE_OFF or uninitialized AE_STATE_INACTIVE returns null
        assertNull(
            CameraViewModel.computeSceneLuxFromCaptureMetadata(
                iso = 3200,
                exposureTimeNs = 66_666_667L,
                aperture = 1.68f,
                aeMode = CameraMetadata.CONTROL_AE_MODE_OFF
            )
        )
        assertNull(
            CameraViewModel.computeSceneLuxFromCaptureMetadata(
                iso = 100,
                exposureTimeNs = 33_333_333L,
                aperture = 1.68f,
                aeState = CameraMetadata.CONTROL_AE_STATE_INACTIVE
            )
        )

        // Pixel Tensor ISP low-light split gain: analog ISO 350 + post-RAW boost 400 (total ISO 1400)
        // at 1/30s on f/1.68 -> ~15.1 lux (< SCENE_LUX_ENTER_THRESHOLD), whereas ignoring boost would read ~60.5 lux
        val pixelBoostedNightLux = CameraViewModel.computeSceneLuxFromCaptureMetadata(
            iso = 350,
            exposureTimeNs = 33_333_333L,
            aperture = 1.68f,
            postRawSensitivityBoost = 400
        )
        assertNotNull(pixelBoostedNightLux)
        assertTrue(pixelBoostedNightLux!! < CameraViewModel.SCENE_LUX_ENTER_THRESHOLD)
    }

    @Test
    fun `auto night activates from rear camera scene lux even when front ambient sensor is lit and avoids ping-pong`() {
        // Front screen ambient sensor reads 75 lux (lit room / display glow), while rear camera sees 8 lux dark target
        viewModel.updateAmbientLux(75f)
        viewModel.updateCameraSceneLux(8f, fromExtensionSession = false)

        assertEquals(true, viewModel.evaluateAutoNightTarget())

        // Activate Night Mode; baseline ambient lux (75f) is recorded
        viewModel.setNightModeActive(true)
        assertTrue(viewModel.uiState.value.isNightModeActive)

        // Steady 75 lux ambient sensor must NOT falsely exit Night Mode when extension omits AE keys
        assertNull(viewModel.evaluateAutoNightTarget())

        // If extension session reports bright live scene lux (> 80 lux), Auto Night requests exit
        viewModel.updateCameraSceneLux(95f, fromExtensionSession = true)
        assertEquals(false, viewModel.evaluateAutoNightTarget())

        // Reset and verify adaptive ambient exit when walking into bright daylight (> 75 * 2.2 + 15 = 180 lux)
        viewModel.setNightModeActive(false)
        viewModel.updateCameraSceneLux(6f, fromExtensionSession = false)
        viewModel.setNightModeActive(true)
        viewModel.updateAmbientLux(220f)
        assertEquals(false, viewModel.evaluateAutoNightTarget())
    }

    @Test
    fun `auto night activates in dark ambient rooms even if cameraSceneLux is non-null and avoids ping-pong`() {
        // Dark room (3 lux on light sensor) while camera AE scene lux reads 95 lux (e.g. lamp/TV in frame or ISP gain)
        viewModel.updateAmbientLux(3f)
        viewModel.updateCameraSceneLux(95f, fromExtensionSession = false)
        assertEquals(true, viewModel.evaluateAutoNightTarget())

        // Once active in a dark room, 95 lux extension scene lux must NOT cause exit ping-pong while ambient is 3 lux
        viewModel.setNightModeActive(true)
        viewModel.updateCameraSceneLux(95f, fromExtensionSession = true)
        assertNull(viewModel.evaluateAutoNightTarget())

        // Covering the bezel sensor (0 lux) in bright daylight (800 scene lux) must NOT falsely trigger Night Sight
        viewModel.setNightModeActive(false)
        viewModel.updateAmbientLux(0f)
        viewModel.updateCameraSceneLux(800f, fromExtensionSession = false)
        assertNull(viewModel.evaluateAutoNightTarget())
    }

    @Test
    fun `front camera FLASH_MODE_AUTO allows auto night and suppresses screen flash while Night Sight is active`() {
        viewModel.toggleLens()
        assertEquals(CameraSelector.LENS_FACING_FRONT, viewModel.uiState.value.lensFacing)

        // Cycle front flash OFF -> AUTO
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_AUTO, viewModel.uiState.value.photoFlashMode)

        // In low light, Auto Night still activates even with front flash set to AUTO
        viewModel.updateAmbientLux(4f)
        viewModel.updateCameraSceneLux(12f)
        assertEquals(true, viewModel.evaluateAutoNightTarget())

        // Once Night Sight is active on front camera with FLASH_MODE_AUTO, white screen flash is suppressed
        viewModel.setNightModeActive(true)
        assertFalse(viewModel.shouldTriggerFrontScreenFlash())

        // Explicit FLASH_MODE_ON overrides Auto Night and forces screen flash
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_ON, viewModel.uiState.value.photoFlashMode)
        assertFalse(viewModel.uiState.value.isNightModeActive)
        assertTrue(viewModel.shouldTriggerFrontScreenFlash())
    }

    @Test
    fun `auto night yields to forced flash and deactivates when leaving PHOTO mode`() {
        viewModel.updateAmbientLux(5f)
        viewModel.updateCameraSceneLux(5f)
        assertEquals(true, viewModel.evaluateAutoNightTarget())
        viewModel.setNightModeActive(true)
        assertTrue(viewModel.uiState.value.isNightModeActive)

        // Rear camera: cycling from AUTO -> ON forces hardware LED flash and immediately clears Night Sight
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_ON, viewModel.uiState.value.photoFlashMode)
        assertFalse(viewModel.uiState.value.isNightModeActive)
        assertNull(viewModel.evaluateAutoNightTarget())

        // Cycling ON -> OFF allows Auto Night Sight again
        viewModel.cyclePhotoFlashMode()
        assertEquals(ImageCapture.FLASH_MODE_OFF, viewModel.uiState.value.photoFlashMode)
        assertEquals(true, viewModel.evaluateAutoNightTarget())
        viewModel.setNightModeActive(true)

        // Switching from PHOTO to VIDEO or PRO deactivates Night Sight
        viewModel.setCameraMode(CameraMode.VIDEO)
        assertFalse(viewModel.uiState.value.isNightModeActive)
    }

    @Test
    fun `dedicated NIGHT mode stays active in bright light across lens switches and exits cleanly to PHOTO`() {
        assertEquals(
            listOf(CameraMode.NIGHT, CameraMode.PHOTO, CameraMode.VIDEO, CameraMode.PRO),
            CameraMode.entries
        )

        // Disable Auto Night in PHOTO mode and simulate bright daylight (500 lux)
        viewModel.toggleAutoNightMode()
        assertFalse(viewModel.uiState.value.isAutoNightModeEnabled)
        viewModel.updateAmbientLux(500f)
        viewModel.updateCameraSceneLux(500f)

        // Selecting dedicated NIGHT mode immediately activates Night Sight regardless of brightness or Auto Night setting
        viewModel.setCameraMode(CameraMode.NIGHT)
        assertEquals(CameraMode.NIGHT, viewModel.uiState.value.cameraMode)
        assertTrue(viewModel.uiState.value.isNightModeActive)
        assertNull(viewModel.evaluateAutoNightTarget())

        // Flipping to front lens in NIGHT mode keeps Night Sight active and suppresses front screen flash
        viewModel.toggleLens()
        assertEquals(CameraSelector.LENS_FACING_FRONT, viewModel.uiState.value.lensFacing)
        assertTrue(viewModel.uiState.value.isNightModeActive)
        viewModel.cyclePhotoFlashMode() // AUTO
        viewModel.cyclePhotoFlashMode() // ON
        assertFalse(viewModel.shouldTriggerFrontScreenFlash())

        // Switching back to PHOTO mode clears forced Night Sight cleanly
        viewModel.setCameraMode(CameraMode.PHOTO)
        assertEquals(CameraMode.PHOTO, viewModel.uiState.value.cameraMode)
        assertFalse(viewModel.uiState.value.isNightModeActive)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = map.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            map[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }
            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}
    }
}
