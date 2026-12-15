package com.peter.garmin.camera

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.peter.garmin.camera.databinding.ActivityMainBinding
import java.lang.ref.WeakReference
import android.app.AlertDialog
import android.os.Build
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), GarminBridge.Listener {
    private lateinit var binding: ActivityMainBinding
    private lateinit var garminBridge: GarminBridge
    private lateinit var previewRelayClient: PreviewRelayClient
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbnailExecutor = Executors.newSingleThreadExecutor()
    private val commands = CommandHistory()
    private var watchSession = 0
    private var currentCapture = 0
    private var watchSessionActive = false
    private var captureInProgress = false
    private var bridgeStopped = false
    private var thumbnailTransferGeneration = 0
    private var awaitingThumbnailAckId = 0
    private var awaitingPreviewPartCount = 0
    private var awaitingPreviewSummary: String? = null
    private var thumbnailTimeout: Runnable? = null
    private var lastThumbnailBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        currentActivity = WeakReference(this)
        applySafeAreaLayout()

        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, true).apply()
        CameraTriggerAccessibilityService.startRemoteSession()

        garminBridge = GarminBridge(this, this)
        previewRelayClient = PreviewRelayClient(this)
        bindControls()
        refreshCalibrationStatus()
        garminBridge.start()
    }

    override fun onResume() {
        super.onResume()
        CameraTriggerAccessibilityService.setControlScreenVisible(true)
        refreshServiceStatus()
        refreshCalibrationStatus()
    }

    override fun onPause() {
        CameraTriggerAccessibilityService.setControlScreenVisible(false)
        super.onPause()
    }

    override fun onDestroy() {
        CameraTriggerAccessibilityService.setControlScreenVisible(false)
        mainHandler.removeCallbacksAndMessages(null)
        lastThumbnailBitmap?.recycle()
        lastThumbnailBitmap = null
        thumbnailTransferGeneration++
        CameraTriggerAccessibilityService.cancelPendingThumbnail()
        previewRelayClient.close()
        thumbnailExecutor.shutdownNow()
        if (!bridgeStopped) garminBridge.stop()
        if (currentActivity?.get() === this) currentActivity = null
        super.onDestroy()
    }

    private fun applySafeAreaLayout() {
        val root = binding.root
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                baseLeft + safeArea.left,
                baseTop + safeArea.top,
                baseRight + safeArea.right,
                baseBottom + safeArea.bottom
            )
            view.post(::resizePreviewForAvailableHeight)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun resizePreviewForAvailableHeight() {
        val usableHeight =
            binding.root.height - binding.root.paddingTop - binding.root.paddingBottom
        if (usableHeight <= 0) return
        val otherHeight = (0 until binding.contentColumn.childCount).sumOf { i ->
            val child = binding.contentColumn.getChildAt(i)
            val margins = child.layoutParams as android.view.ViewGroup.MarginLayoutParams
            margins.topMargin + margins.bottomMargin + if (child === binding.previewCard) 0 else child.measuredHeight
        }
        val desiredHeight = (usableHeight - otherHeight).coerceIn(dp(90), dp(310))
        val params = binding.previewCard.layoutParams
        if (params.height != desiredHeight) {
            params.height = desiredHeight
            binding.previewCard.layoutParams = params
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun bindControls() {
        binding.enableServiceButton.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.openCameraButton.setOnClickListener { openSonyCamera() }
        binding.calibratePortraitButton.setOnClickListener {
            beginCalibration(CalibrationProfile.PORTRAIT)
        }
        binding.calibrateLandscapeButton.setOnClickListener {
            beginCalibration(CalibrationProfile.LANDSCAPE)
        }
        binding.previewPortraitButton.setOnClickListener {
            beginPreviewCalibration(CalibrationProfile.PORTRAIT)
        }
        binding.previewLandscapeButton.setOnClickListener {
            beginPreviewCalibration(CalibrationProfile.LANDSCAPE)
        }
        binding.overlaySwitch.setOnCheckedChangeListener { _, checked ->
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_OVERLAY, checked)
                .apply()
            CameraTriggerAccessibilityService.refreshOverlay()
        }
        binding.previewSwitch.setOnCheckedChangeListener { _, checked ->
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            if (checked && !prefs.getBoolean(KEY_PREVIEW_CONSENT, false)) {
                binding.previewSwitch.isChecked = false
                AlertDialog.Builder(this).setTitle(R.string.preview_title)
                    .setMessage(R.string.preview_notice)
                    .setPositiveButton(R.string.preview_accept) { _, _ ->
                        prefs.edit().putBoolean(KEY_PREVIEW_CONSENT, true).apply()
                        binding.previewSwitch.isChecked = true
                    }.setNegativeButton(android.R.string.cancel, null).show()
                return@setOnCheckedChangeListener
            }
            prefs.edit()
                .putBoolean(KEY_SEND_PREVIEW, checked)
                .apply()
            if (!checked) {
                if (captureInProgress) {
                    captureInProgress = false
                    sendError(currentCapture, "preview_disabled")
                    currentCapture = 0
                } else if (currentCapture > 0) {
                    sendToWatch(RemoteProtocol.previewFailed(currentCapture, "preview_disabled"))
                }
                previewRelayClient.select(++thumbnailTransferGeneration)
                awaitingThumbnailAckId = 0
                clearThumbnailTimeout()
                CameraTriggerAccessibilityService.cancelPendingThumbnail()
            }
        }
        binding.stopRemoteButton.setOnClickListener { stopAndClose() }
        binding.disableServiceButton.setOnClickListener {
            CameraTriggerAccessibilityService.disableService()
            stopAndClose()
        }
    }

    private fun beginCalibration(profile: CalibrationProfile) {
        if (!CameraTriggerAccessibilityService.isRunning()) {
            Toast.makeText(this, R.string.action_service_required, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (openSonyCamera()) CameraTriggerAccessibilityService.beginCalibration(profile)
    }

    private fun beginPreviewCalibration(profile: CalibrationProfile) {
        if (!CameraTriggerAccessibilityService.isRunning()) {
            Toast.makeText(this, R.string.action_service_required, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (openSonyCamera()) CameraTriggerAccessibilityService.beginPreviewCalibration(profile)
    }

    private fun refreshServiceStatus() {
        val manager = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = manager.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_GENERIC
        ).any { it.resolveInfo.serviceInfo.packageName == packageName }

        binding.serviceStatus.text =
            getString(if (enabled) R.string.service_ready else R.string.service_off)
        binding.serviceDot.setBackgroundResource(
            if (enabled) R.drawable.status_dot_ready else R.drawable.status_dot_warning
        )
    }

    private fun refreshCalibrationStatus() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        binding.calibratePortraitButton.text = calibrationButtonText(
            R.string.calibrate_portrait,
            prefs.getBoolean(KEY_PORTRAIT_CALIBRATED, false)
        )
        binding.calibrateLandscapeButton.text = calibrationButtonText(
            R.string.calibrate_landscape,
            prefs.getBoolean(KEY_LANDSCAPE_CALIBRATED, false)
        )
        binding.previewPortraitButton.text = calibrationButtonText(
            R.string.calibrate_preview_portrait,
            prefs.getBoolean(KEY_PREVIEW_PORTRAIT_CALIBRATED, false)
        )
        binding.previewLandscapeButton.text = calibrationButtonText(
            R.string.calibrate_preview_landscape,
            prefs.getBoolean(KEY_PREVIEW_LANDSCAPE_CALIBRATED, false)
        )
        binding.overlaySwitch.isChecked = prefs.getBoolean(KEY_OVERLAY, true)
        binding.previewSwitch.isEnabled = Build.VERSION.SDK_INT >= 34
        if (!binding.previewSwitch.isEnabled) binding.previewSwitchRow.visibility = View.GONE
        binding.previewSwitch.isChecked = binding.previewSwitch.isEnabled &&
            prefs.getBoolean(KEY_SEND_PREVIEW, false) && prefs.getBoolean(KEY_PREVIEW_CONSENT, false)
    }

    private fun calibrationButtonText(labelRes: Int, calibrated: Boolean): String =
        if (calibrated) "${getString(labelRes)} ✓" else getString(labelRes)

    private fun openSonyCamera(): Boolean {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            val target = intent.resolveActivity(packageManager)
            if (target == null || target.packageName == "android") {
                Toast.makeText(this, "請先將 Sony 相機設為預設相機", Toast.LENGTH_LONG).show()
                return false
            }
            intent.component = target
            startActivity(intent)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_CAMERA_PACKAGE, target.packageName).apply()
            CameraTriggerAccessibilityService.refreshOverlay()
            binding.lastAction.text = getString(R.string.action_camera_opened)
            return true
        } catch (_: Exception) {
            Toast.makeText(this, R.string.camera_not_found, Toast.LENGTH_LONG).show()
            return false
        }
    }

    override fun onGarminStatus(status: String) {
        runOnUiThread { binding.garminStatus.text = status }
    }

    override fun onWatchCommand(command: RemoteProtocol.WatchCommand) {
        runOnUiThread {
            if (bridgeStopped || isDestroyed) return@runOnUiThread
            if (command.type != RemoteProtocol.TYPE_HELLO && command.session != watchSession) {
                if (command.type == RemoteProtocol.TYPE_CAPTURE) {
                    garminBridge.send(RemoteProtocol.phoneMessage(
                        RemoteProtocol.TYPE_ERROR, command.id, message = "reconnect"
                    ) + ("session" to command.session))
                }
                return@runOnUiThread
            }
            when (command.type) {
                RemoteProtocol.TYPE_HELLO -> {
                    if (watchSession != command.session) {
                        watchSession = command.session
                        currentCapture = 0
                        captureInProgress = false
                        awaitingThumbnailAckId = 0
                        clearThumbnailTimeout()
                        previewRelayClient.select(++thumbnailTransferGeneration)
                        CameraTriggerAccessibilityService.cancelPendingThumbnail()
                    }
                    watchSessionActive = true
                    binding.garminStatus.text = getString(R.string.garmin_ready)
                    sendReady()
                }
                RemoteProtocol.TYPE_CAPTURE -> {
                    watchSessionActive = true
                    if (commands.accept(watchSession, command.id)) {
                        requestCapture(command.id, if (command.requestedDelaySeconds == 3) 3 else 0)
                    }
                }
                RemoteProtocol.TYPE_THUMBNAIL_ACK,
                RemoteProtocol.TYPE_PREVIEW_ACK -> {
                    if (command.id != 0 && command.id == awaitingThumbnailAckId) {
                        awaitingThumbnailAckId = 0
                        clearThumbnailTimeout()
                        binding.lastAction.text = awaitingPreviewSummary
                            ?.let { "預覽完成 · $it" }
                            ?: getString(R.string.action_thumbnail_sent)
                        awaitingPreviewPartCount = 0
                        awaitingPreviewSummary = null
                    }
                }
                RemoteProtocol.TYPE_PREVIEW_NACK -> {
                    if (command.id != 0 && command.id == awaitingThumbnailAckId) {
                        awaitingThumbnailAckId = 0
                        clearThumbnailTimeout()
                        val part = if (command.sequence >= 0) {
                            "第 ${command.sequence + 1}/$awaitingPreviewPartCount 片 · "
                        } else {
                            ""
                        }
                        binding.lastAction.text =
                            "手錶預覽失敗 · $part${command.message ?: "unknown"}"
                        awaitingPreviewPartCount = 0
                        awaitingPreviewSummary = null
                    }
                }
            }
        }
    }

    private fun requestCapture(commandId: Int, delaySeconds: Int) {
        if (captureInProgress) {
            sendError(commandId, "capture_busy")
            return
        }
        if (!CameraTriggerAccessibilityService.isReadyForCapture()) {
            binding.lastAction.text = getString(R.string.action_service_required)
            sendError(commandId, "service_not_ready")
            return
        }

        if (!CameraTriggerAccessibilityService.isCameraForeground()) {
            binding.lastAction.text = getString(R.string.camera_required)
            sendError(commandId, "open_camera")
            return
        }
        currentCapture = commandId
        val previewGeneration = ++thumbnailTransferGeneration
        previewRelayClient.select(previewGeneration)
        awaitingThumbnailAckId = 0
        awaitingPreviewPartCount = 0
        awaitingPreviewSummary = null
        clearThumbnailTimeout()
        CameraTriggerAccessibilityService.cancelPendingThumbnail()
        captureInProgress = true
        sendToWatch(RemoteProtocol.phoneMessage(RemoteProtocol.TYPE_CAPTURE_STARTED, commandId))
        if (delaySeconds == 0) triggerNow(commandId, false, previewGeneration)
        else showCountdown(commandId, delaySeconds, previewGeneration)
    }

    private fun showCountdown(commandId: Int, remaining: Int, previewGeneration: Int) {
        if (currentCapture != commandId || !captureInProgress || previewGeneration != thumbnailTransferGeneration) return
        if (remaining <= 0) {
            triggerNow(commandId, true, previewGeneration)
            return
        }
        binding.lastAction.text = getString(R.string.action_countdown, remaining)
        CameraTriggerAccessibilityService.showStatus("$remaining")
        mainHandler.postDelayed(
            { showCountdown(commandId, remaining - 1, previewGeneration) },
            1_000L
        )
    }

    private fun triggerNow(commandId: Int, delayed: Boolean, previewGeneration: Int) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val previewEnabled = previewGeneration == thumbnailTransferGeneration &&
            Build.VERSION.SDK_INT >= 34 && prefs.getBoolean(KEY_SEND_PREVIEW, false) &&
            prefs.getBoolean(KEY_PREVIEW_CONSENT, false)
        val session = watchSession
        if (!CameraTriggerAccessibilityService.isCameraForeground()) {
            captureInProgress = false
            sendError(commandId, "open_camera")
            return
        }
        val onTriggered: (Boolean) -> Unit = { success ->
            runOnUiThread {
                if (session != watchSession || commandId != currentCapture || bridgeStopped || isDestroyed) return@runOnUiThread
                captureInProgress = false
                if (success) {
                    binding.lastAction.text = getString(
                        if (delayed) R.string.action_delayed_done else R.string.action_now_done
                    )
                    sendToWatch(RemoteProtocol.captured(commandId, previewEnabled))
                } else {
                    binding.lastAction.text = getString(R.string.action_trigger_failed)
                    sendError(commandId, "gesture_failed")
                }
            }
        }

        if (!previewEnabled) {
            CameraTriggerAccessibilityService.triggerShutter(onTriggered)
            return
        }

        CameraTriggerAccessibilityService.triggerShutterWithThumbnail(
            onTriggered = onTriggered,
            onThumbnailStatus = {
                runOnUiThread {
                    if (previewGeneration == thumbnailTransferGeneration) {
                        binding.lastAction.text = getString(R.string.action_thumbnail_waiting)
                    }
                }
            },
            onThumbnail = { bitmap ->
                runOnUiThread {
                    if (previewGeneration != thumbnailTransferGeneration) {
                        bitmap?.recycle()
                        return@runOnUiThread
                    }
                    if (bitmap == null) {
                        binding.lastAction.text = getString(R.string.action_thumbnail_failed)
                        sendToWatch(
                            RemoteProtocol.previewFailed(commandId, "preview_not_detected")
                        )
                    } else {
                        showThumbnail(bitmap)
                        uploadAndSendPreview(previewGeneration, commandId, bitmap)
                    }
                }
            }
        )
    }

    private fun showThumbnail(bitmap: Bitmap) {
        if (isDestroyed || bridgeStopped) return
        val previous = lastThumbnailBitmap
        lastThumbnailBitmap = bitmap
        binding.lastThumbnail.setImageBitmap(bitmap)
        binding.lastThumbnail.visibility = View.VISIBLE
        binding.previewPlaceholder.visibility = View.GONE
        if (previous !== bitmap) previous?.recycle()
    }

    private fun uploadAndSendPreview(
        generation: Int,
        commandId: Int,
        bitmap: Bitmap
    ) {
        if (generation != thumbnailTransferGeneration) return
        val transferBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        awaitingThumbnailAckId = commandId
        binding.lastAction.text = getString(R.string.action_thumbnail_sending)
        startPreviewUploadTimeout(generation)
        thumbnailExecutor.execute {
            val uploadResult = runCatching {
                previewRelayClient.uploadBundle(transferBitmap, generation)
            }
            val uploaded = uploadResult.getOrNull()
            val uploadFailure = uploadResult.exceptionOrNull()
            transferBitmap.recycle()
            runOnUiThread {
                if (generation != thumbnailTransferGeneration) return@runOnUiThread
                if (uploaded == null) {
                    failThumbnailTransfer(
                        generation,
                        describePreviewUploadFailure(uploadFailure)
                    )
                    return@runOnUiThread
                }
                awaitingPreviewPartCount = uploaded.parts.size
                val largestPartKb = String.format(
                    Locale.US,
                    "%.1f",
                    uploaded.parts.maxOf { it.byteCount } / 1024.0
                )
                awaitingPreviewSummary =
                    "${uploaded.parts.size}片 · " +
                        "${uploaded.canvasWidth}×${uploaded.canvasHeight} · " +
                        "Q${uploaded.jpegQuality} · 最大 ${largestPartKb}KB"
                binding.lastAction.text = "預覽已上傳 · $awaitingPreviewSummary"
                startWatchPreviewAckTimeout(generation)
                garminBridge.send(
                    RemoteProtocol.previewManifest(commandId, uploaded) + ("session" to watchSession)
                ) { success ->
                    runOnUiThread {
                        if (generation != thumbnailTransferGeneration || awaitingThumbnailAckId != commandId) return@runOnUiThread
                        if (!success) {
                            failThumbnailTransfer(
                                generation,
                                "preview_manifest_send_failed"
                            )
                        }
                    }
                }
            }
        }
    }

    private fun startPreviewUploadTimeout(generation: Int) {
        clearThumbnailTimeout()
        val timeout = Runnable {
            if (generation == thumbnailTransferGeneration) {
                failThumbnailTransfer(generation, "preview_upload_timeout")
            }
        }
        thumbnailTimeout = timeout
        mainHandler.postDelayed(timeout, PREVIEW_UPLOAD_TIMEOUT_MS)
    }

    private fun startWatchPreviewAckTimeout(generation: Int) {
        clearThumbnailTimeout()
        val timeout = Runnable {
            if (generation == thumbnailTransferGeneration &&
                awaitingThumbnailAckId != 0
            ) {
                thumbnailTimeout = null
                binding.lastAction.text = awaitingPreviewSummary
                    ?.let { "未確認顯示 · $it" }
                    ?: "未收到手錶顯示確認"
            }
        }
        thumbnailTimeout = timeout
        mainHandler.postDelayed(timeout, PREVIEW_ACK_STATUS_TIMEOUT_MS)
    }

    private fun clearThumbnailTimeout() {
        thumbnailTimeout?.let(mainHandler::removeCallbacks)
        thumbnailTimeout = null
    }

    private fun failThumbnailTransfer(generation: Int, reason: String) {
        if (generation != thumbnailTransferGeneration) return
        clearThumbnailTimeout()
        val failedId = awaitingThumbnailAckId
        awaitingThumbnailAckId = 0
        awaitingPreviewPartCount = 0
        awaitingPreviewSummary = null
        previewRelayClient.select(++thumbnailTransferGeneration)
        binding.lastAction.text = "預覽失敗 · $reason"
        if (failedId != 0) {
            sendToWatch(RemoteProtocol.previewFailed(failedId, reason))
        }
    }

    private fun describePreviewUploadFailure(error: Throwable?): String =
        when (error) {
            is PreviewRelayClient.RelayException -> {
                if (error.status > 0) {
                    "${error.reason} · HTTP ${error.status}"
                } else {
                    error.reason
                }
            }
            null -> "preview_upload_unknown"
            else -> "preview_upload_${error.javaClass.simpleName}"
        }

    private fun stopAndClose() {
        captureInProgress = false
        previewRelayClient.select(++thumbnailTransferGeneration)
        awaitingThumbnailAckId = 0
        awaitingPreviewPartCount = 0
        awaitingPreviewSummary = null
        clearThumbnailTimeout()
        CameraTriggerAccessibilityService.cancelPendingThumbnail()
        mainHandler.removeCallbacksAndMessages(null)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, false).apply()
        CameraTriggerAccessibilityService.stopRemoteSession()
        if (!bridgeStopped) {
            garminBridge.stop()
            bridgeStopped = true
        }
        finishAndRemoveTask()
    }

    private fun sendReady() {
        sendToWatch(RemoteProtocol.phoneMessage(RemoteProtocol.TYPE_READY, camera = "sony"))
    }

    private fun sendError(id: Int, message: String) {
        sendToWatch(RemoteProtocol.phoneMessage(RemoteProtocol.TYPE_ERROR, id, message = message))
    }

    private fun sendToWatch(payload: Map<String, Any>) {
        if (watchSessionActive && !bridgeStopped) garminBridge.send(payload + ("session" to watchSession))
    }

    enum class CalibrationProfile { PORTRAIT, LANDSCAPE }

    companion object {
        private var currentActivity: WeakReference<MainActivity>? = null

        fun showCalibrationPreview(bitmap: Bitmap) {
            currentActivity?.get()?.let { activity ->
                activity.runOnUiThread { activity.showThumbnail(bitmap) }
            }
        }

        fun stopFromOverlay() {
            currentActivity?.get()?.let { activity ->
                activity.runOnUiThread { activity.stopAndClose() }
            }
        }

        const val KEY_PREVIEW_CONSENT = "preview_consent_015"
        const val KEY_CAMERA_PACKAGE = "chosen_camera_package"
        const val PREFS = "camera_bridge"
        const val KEY_ACTIVE = "remote_active"
        const val KEY_OVERLAY = "overlay_enabled"
        const val KEY_SEND_PREVIEW = "send_watch_preview"
        const val KEY_PORTRAIT_X = "portrait_x_percent"
        const val KEY_PORTRAIT_Y = "portrait_y_percent"
        const val KEY_LANDSCAPE_X = "landscape_x_percent"
        const val KEY_LANDSCAPE_Y = "landscape_y_percent"
        const val KEY_PORTRAIT_CALIBRATED = "portrait_calibrated"
        const val KEY_LANDSCAPE_CALIBRATED = "landscape_calibrated"
        const val KEY_PREVIEW_PORTRAIT_LEFT = "preview_portrait_left_percent"
        const val KEY_PREVIEW_PORTRAIT_TOP = "preview_portrait_top_percent"
        const val KEY_PREVIEW_PORTRAIT_WIDTH = "preview_portrait_width_percent"
        const val KEY_PREVIEW_PORTRAIT_HEIGHT = "preview_portrait_height_percent"
        const val KEY_PREVIEW_LANDSCAPE_LEFT = "preview_landscape_left_percent"
        const val KEY_PREVIEW_LANDSCAPE_TOP = "preview_landscape_top_percent"
        const val KEY_PREVIEW_LANDSCAPE_WIDTH = "preview_landscape_width_percent"
        const val KEY_PREVIEW_LANDSCAPE_HEIGHT = "preview_landscape_height_percent"
        const val KEY_PREVIEW_PORTRAIT_CALIBRATED = "preview_portrait_calibrated"
        const val KEY_PREVIEW_LANDSCAPE_CALIBRATED = "preview_landscape_calibrated"
        const val KEY_CAPSULE_PORTRAIT_X = "capsule_portrait_x_percent"
        const val KEY_CAPSULE_PORTRAIT_Y = "capsule_portrait_y_percent"
        const val KEY_CAPSULE_LANDSCAPE_X = "capsule_landscape_x_percent"
        const val KEY_CAPSULE_LANDSCAPE_Y = "capsule_landscape_y_percent"
        private const val PREVIEW_UPLOAD_TIMEOUT_MS = 90_000L
        private const val PREVIEW_ACK_STATUS_TIMEOUT_MS = 120_000L
    }
}
