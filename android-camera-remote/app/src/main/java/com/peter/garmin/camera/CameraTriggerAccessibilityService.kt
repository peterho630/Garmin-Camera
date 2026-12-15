package com.peter.garmin.camera

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.app.KeyguardManager
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

class CameraTriggerAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private var capsule: TextView? = null
    private var capsuleParams: WindowManager.LayoutParams? = null
    private var calibrationRoot: FrameLayout? = null
    private var calibrationDot: TextView? = null
    private var calibrationFrame: FrameLayout? = null
    private var calibrationPreview: ImageView? = null
    private var calibrationProfile: MainActivity.CalibrationProfile? = null
    private var calibrationKind = CalibrationKind.SHUTTER
    private var stopConfirmUntil = 0L
    private var thumbnailGeneration = 0

    override fun onServiceConnected() {
        instance = this
        updateCapsule()
        pendingCalibration?.let { pending ->
            pendingCalibration = null
            showCalibration(pending.profile, pending.kind)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateCapsulePosition()
        calibrationProfile?.let {
            val kind = calibrationKind
            removeCalibrationOverlay()
            showCalibration(it, kind)
        }
    }

    override fun onDestroy() {
        thumbnailGeneration++
        handler.removeCallbacksAndMessages(null)
        removeCalibrationOverlay()
        removeCapsule()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            handler.removeCallbacks(refreshCamera)
            handler.postDelayed(refreshCamera, 80L)
        }
    }

    private val refreshCamera = Runnable { updateCapsule() }

    // Inspect only the owner and window ID. Never traverse or log the node tree.
    private fun cameraWindow(): Int? {
        val target = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
            .getString(MainActivity.KEY_CAMERA_PACKAGE, null)
        if (controlScreenVisible || target == null || !isActive()) return null
        val node = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val owner = node.packageName?.toString()
        val id = node.windowId
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 33) node.recycle()
        val unlocked = !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
            getSystemService(PowerManager::class.java).isInteractive
        return id.takeIf { it >= 0 && CapturePolicy.canTrigger(true, unlocked, target, owner) }
    }
    override fun onInterrupt() = Unit

    private fun isActive(): Boolean =
        getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
            .getBoolean(MainActivity.KEY_ACTIVE, true)

    private fun isCurrentOrientationCalibrated(): Boolean {
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        return if (isLandscape()) {
            prefs.getBoolean(MainActivity.KEY_LANDSCAPE_CALIBRATED, false)
        } else {
            prefs.getBoolean(MainActivity.KEY_PORTRAIT_CALIBRATED, false)
        }
    }

    private fun trigger(callback: (Boolean) -> Unit) {
        if (calibrationRoot != null || !isActive() || !isCurrentOrientationCalibrated()) {
            callback(false)
            return
        }
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        val xKey = if (isLandscape()) MainActivity.KEY_LANDSCAPE_X else MainActivity.KEY_PORTRAIT_X
        val yKey = if (isLandscape()) MainActivity.KEY_LANDSCAPE_Y else MainActivity.KEY_PORTRAIT_Y
        dispatchAt(
            prefs.getInt(xKey, if (isLandscape()) 91 else 50),
            prefs.getInt(yKey, if (isLandscape()) 50 else 88),
            callback
        )
    }

    private fun dispatchAt(xPercent: Int, yPercent: Int, callback: (Boolean) -> Unit) {
        if (cameraWindow() == null) return callback(false)
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels * xPercent / 100f
        val y = metrics.heightPixels * yPercent / 100f
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 70))
            .build()
        showCapsuleText(getString(R.string.overlay_shoot))
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    showCapsuleText(getString(R.string.overlay_ready))
                    callback(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    showCapsuleText(getString(R.string.overlay_error))
                    callback(false)
                }
            },
            null
        )
        if (!accepted) callback(false)
    }

    private fun updateCapsule() {
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        if (cameraWindow() == null ||
            !prefs.getBoolean(MainActivity.KEY_OVERLAY, true)) {
            removeCapsule()
            return
        }
        if (capsule == null) {
            capsule = TextView(this).apply {
                text = getString(R.string.overlay_ready)
                setTextColor(Color.WHITE)
                textSize = 10.5f
                gravity = Gravity.CENTER
                includeFontPadding = false
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(14), dp(9), dp(14), dp(9))
                background = roundedBackground(Color.argb(225, 18, 20, 23), 0xFF00A9E0.toInt(), 24)
                setOnTouchListener(CapsuleDragListener(this))
            }
            capsuleParams = WindowManager.LayoutParams(
                dp(160),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            updateCapsulePosition()
            windowManager.addView(capsule, capsuleParams)
        } else {
            updateCapsulePosition()
        }
    }

    private fun updateCapsulePosition() {
        val params = capsuleParams ?: return
        val metrics = resources.displayMetrics
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        val xKey = if (isLandscape()) {
            MainActivity.KEY_CAPSULE_LANDSCAPE_X
        } else {
            MainActivity.KEY_CAPSULE_PORTRAIT_X
        }
        val yKey = if (isLandscape()) {
            MainActivity.KEY_CAPSULE_LANDSCAPE_Y
        } else {
            MainActivity.KEY_CAPSULE_PORTRAIT_Y
        }
        val savedX = prefs.getInt(xKey, -1)
        val savedY = prefs.getInt(yKey, -1)

        params.gravity = Gravity.TOP or Gravity.START
        params.x = if (savedX >= 0) {
            metrics.widthPixels * savedX / 100
        } else if (isLandscape()) {
            dp(14)
        } else {
            (metrics.widthPixels - dp(160)).coerceAtLeast(dp(14))
        }
        params.y = if (savedY >= 0) metrics.heightPixels * savedY / 100 else dp(54)
        val capsuleWidth = capsule?.width?.takeIf { it > 0 } ?: dp(140)
        val capsuleHeight = capsule?.height?.takeIf { it > 0 } ?: dp(42)
        params.x = params.x.coerceIn(0, (metrics.widthPixels - capsuleWidth).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (metrics.heightPixels - capsuleHeight).coerceAtLeast(0))
        capsule?.let { runCatching { windowManager.updateViewLayout(it, params) } }
    }

    private fun handleCapsuleTap() {
        val now = System.currentTimeMillis()
        if (now < stopConfirmUntil) {
            MainActivity.stopFromOverlay()
            stopSession()
        } else {
            stopConfirmUntil = now + 3_000L
            capsule?.text = getString(R.string.overlay_tap_again)
            handler.postDelayed({
                if (System.currentTimeMillis() >= stopConfirmUntil) {
                    capsule?.text = getString(R.string.overlay_ready)
                }
            }, 3_100L)
        }
    }

    private fun saveCapsulePosition() {
        val params = capsuleParams ?: return
        val metrics = resources.displayMetrics
        val x = (params.x * 100f / metrics.widthPixels).roundToInt().coerceIn(0, 100)
        val y = (params.y * 100f / metrics.heightPixels).roundToInt().coerceIn(0, 100)
        val editor = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit()
        if (isLandscape()) {
            editor.putInt(MainActivity.KEY_CAPSULE_LANDSCAPE_X, x)
                .putInt(MainActivity.KEY_CAPSULE_LANDSCAPE_Y, y)
        } else {
            editor.putInt(MainActivity.KEY_CAPSULE_PORTRAIT_X, x)
                .putInt(MainActivity.KEY_CAPSULE_PORTRAIT_Y, y)
        }
        editor.apply()
        showCapsuleText(getString(R.string.overlay_position_saved))
    }

    private fun showCapsuleText(text: String) {
        updateCapsule()
        capsule?.text = text
        if (text != getString(R.string.overlay_ready)) {
            handler.postDelayed({ capsule?.text = getString(R.string.overlay_ready) }, 1_200L)
        }
    }

    private fun removeCapsule() {
        capsule?.let { runCatching { windowManager.removeView(it) } }
        capsule = null
        capsuleParams = null
    }

    private fun showCalibration(
        profile: MainActivity.CalibrationProfile,
        kind: CalibrationKind = CalibrationKind.SHUTTER
    ) {
        if (kind == CalibrationKind.PREVIEW) {
            showPreviewCalibration(profile)
        } else {
            showShutterCalibration(profile)
        }
    }

    private fun showShutterCalibration(profile: MainActivity.CalibrationProfile) {
        if (calibrationRoot != null) return
        calibrationProfile = profile
        calibrationKind = CalibrationKind.SHUTTER
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        val x = prefs.getInt(
            if (profile == MainActivity.CalibrationProfile.PORTRAIT) MainActivity.KEY_PORTRAIT_X
            else MainActivity.KEY_LANDSCAPE_X,
            if (profile == MainActivity.CalibrationProfile.PORTRAIT) 50 else 91
        )
        val y = prefs.getInt(
            if (profile == MainActivity.CalibrationProfile.PORTRAIT) MainActivity.KEY_PORTRAIT_Y
            else MainActivity.KEY_LANDSCAPE_Y,
            if (profile == MainActivity.CalibrationProfile.PORTRAIT) 88 else 50
        )

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(28, 0, 0, 0))
        }
        val title = TextView(this).apply {
            text = getString(
                if (profile == MainActivity.CalibrationProfile.PORTRAIT) {
                    R.string.calibrate_overlay_portrait
                } else {
                    R.string.calibrate_overlay_landscape
                }
            )
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = roundedBackground(Color.argb(225, 18, 20, 23), 0xFF00A9E0.toInt(), 18)
        }
        root.addView(title, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(54) })

        val dot = TextView(this).apply {
            text = "＋"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBackground(Color.argb(155, 0, 169, 224), Color.WHITE, 36)
            setOnTouchListener(DragListener(root, this))
        }
        calibrationDot = dot
        root.addView(dot, FrameLayout.LayoutParams(dp(72), dp(72)).apply {
            leftMargin = (resources.displayMetrics.widthPixels * x / 100f - dp(36)).roundToInt()
            topMargin = (resources.displayMetrics.heightPixels * y / 100f - dp(36)).roundToInt()
        })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = roundedBackground(Color.argb(235, 18, 20, 23), 0xFF3A4148.toInt(), 20)
        }
        controls.addView(actionButton(R.string.calibrate_cancel) {
            removeCalibrationOverlay()
            returnToBridge()
        })
        controls.addView(actionButton(R.string.calibrate_test) { testCalibration() })
        controls.addView(actionButton(R.string.calibrate_save) {
            saveCalibration()
            removeCalibrationOverlay()
            showCapsuleText(getString(R.string.overlay_calibrated))
            returnToBridge()
        })
        root.addView(controls, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(28) })

        calibrationRoot = root
        windowManager.addView(
            root,
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
        )
    }

    private fun showPreviewCalibration(profile: MainActivity.CalibrationProfile) {
        if (calibrationRoot != null) return
        calibrationProfile = profile
        calibrationKind = CalibrationKind.PREVIEW
        val region = savedPreviewRegion(profile)
        val metrics = resources.displayMetrics

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(30, 0, 0, 0))
        }
        val title = TextView(this).apply {
            text = getString(
                if (profile == MainActivity.CalibrationProfile.PORTRAIT) {
                    R.string.preview_overlay_portrait
                } else {
                    R.string.preview_overlay_landscape
                }
            )
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(9), dp(16), dp(9))
            background = roundedBackground(Color.argb(230, 18, 20, 23), 0xFF129FDB.toInt(), 18)
        }
        root.addView(
            title,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(48) }
        )

        val selection = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(36, 18, 159, 219))
                setStroke(dp(3), 0xFF129FDB.toInt())
                cornerRadius = dp(12).toFloat()
            }
        }
        val selectionParams = FrameLayout.LayoutParams(
            (metrics.widthPixels * region.width / 100f).roundToInt().coerceAtLeast(dp(72)),
            (metrics.heightPixels * region.height / 100f).roundToInt().coerceAtLeast(dp(72))
        ).apply {
            leftMargin = (metrics.widthPixels * region.left / 100f).roundToInt()
            topMargin = (metrics.heightPixels * region.top / 100f).roundToInt()
        }
        selection.setOnTouchListener(FrameMoveScaleListener(root, selection))
        root.addView(selection, selectionParams)
        calibrationFrame = selection

        val moveLabel = TextView(this).apply {
            text = "拖曳"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
        }
        selection.addView(
            moveLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val resizeHandle = TextView(this).apply {
            text = "↘"
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            background = roundedBackground(0xFF129FDB.toInt(), Color.WHITE, 18)
            setOnTouchListener(ResizeListener(root, selection))
        }
        selection.addView(
            resizeHandle,
            FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM or Gravity.END)
        )

        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            background = roundedBackground(Color.BLACK, 0xFF129FDB.toInt(), 12)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        calibrationPreview = preview
        root.addView(
            preview,
            FrameLayout.LayoutParams(dp(112), dp(112), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(104)
                rightMargin = dp(16)
            }
        )

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = roundedBackground(Color.argb(235, 18, 20, 23), 0xFF3A4148.toInt(), 20)
        }
        controls.addView(actionButton(R.string.calibrate_cancel) {
            removeCalibrationOverlay()
            returnToBridge()
        })
        controls.addView(actionButton(R.string.calibrate_test) { testPreviewCalibration() })
        controls.addView(actionButton(R.string.calibrate_save) {
            savePreviewCalibration()
            removeCalibrationOverlay()
            showCapsuleText(getString(R.string.overlay_calibrated))
            returnToBridge()
        })
        root.addView(
            controls,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(28) }
        )

        calibrationRoot = root
        windowManager.addView(
            root,
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
        )
    }

    private fun savedPreviewRegion(profile: MainActivity.CalibrationProfile): PreviewRegion {
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        return if (profile == MainActivity.CalibrationProfile.PORTRAIT) {
            PreviewRegion(
                prefs.getInt(MainActivity.KEY_PREVIEW_PORTRAIT_LEFT, 4),
                prefs.getInt(MainActivity.KEY_PREVIEW_PORTRAIT_TOP, 72),
                prefs.getInt(MainActivity.KEY_PREVIEW_PORTRAIT_WIDTH, 20),
                prefs.getInt(MainActivity.KEY_PREVIEW_PORTRAIT_HEIGHT, 13)
            )
        } else {
            PreviewRegion(
                prefs.getInt(MainActivity.KEY_PREVIEW_LANDSCAPE_LEFT, 4),
                prefs.getInt(MainActivity.KEY_PREVIEW_LANDSCAPE_TOP, 66),
                prefs.getInt(MainActivity.KEY_PREVIEW_LANDSCAPE_WIDTH, 15),
                prefs.getInt(MainActivity.KEY_PREVIEW_LANDSCAPE_HEIGHT, 25)
            )
        }
    }

    private fun currentPreviewRegion(): PreviewRegion? {
        val frame = calibrationFrame ?: return null
        val params = frame.layoutParams as FrameLayout.LayoutParams
        val metrics = resources.displayMetrics
        return PreviewRegion(
            (params.leftMargin * 100f / metrics.widthPixels).roundToInt().coerceIn(0, 95),
            (params.topMargin * 100f / metrics.heightPixels).roundToInt().coerceIn(0, 95),
            (params.width * 100f / metrics.widthPixels).roundToInt().coerceIn(5, 95),
            (params.height * 100f / metrics.heightPixels).roundToInt().coerceIn(5, 95)
        )
    }

    private fun savePreviewCalibration() {
        val profile = calibrationProfile ?: return
        val region = currentPreviewRegion() ?: return
        val editor = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit()
        if (profile == MainActivity.CalibrationProfile.PORTRAIT) {
            editor.putInt(MainActivity.KEY_PREVIEW_PORTRAIT_LEFT, region.left)
                .putInt(MainActivity.KEY_PREVIEW_PORTRAIT_TOP, region.top)
                .putInt(MainActivity.KEY_PREVIEW_PORTRAIT_WIDTH, region.width)
                .putInt(MainActivity.KEY_PREVIEW_PORTRAIT_HEIGHT, region.height)
                .putBoolean(MainActivity.KEY_PREVIEW_PORTRAIT_CALIBRATED, true)
        } else {
            editor.putInt(MainActivity.KEY_PREVIEW_LANDSCAPE_LEFT, region.left)
                .putInt(MainActivity.KEY_PREVIEW_LANDSCAPE_TOP, region.top)
                .putInt(MainActivity.KEY_PREVIEW_LANDSCAPE_WIDTH, region.width)
                .putInt(MainActivity.KEY_PREVIEW_LANDSCAPE_HEIGHT, region.height)
                .putBoolean(MainActivity.KEY_PREVIEW_LANDSCAPE_CALIBRATED, true)
        }
        editor.apply()
    }

    private fun testPreviewCalibration() {
        val region = currentPreviewRegion() ?: return
        val root = calibrationRoot ?: return
        root.visibility = View.GONE
        capsule?.visibility = View.GONE
        handler.postDelayed({
            takeScreenshotRegion(region) { bitmap ->
                root.visibility = View.VISIBLE
                capsule?.visibility = View.VISIBLE
                bitmap?.let {
                    calibrationPreview?.setImageBitmap(it)
                    calibrationPreview?.visibility = View.VISIBLE
                    MainActivity.showCalibrationPreview(it)
                }
            }
        }, 120L)
    }

    private fun actionButton(textRes: Int, action: () -> Unit): Button =
        Button(this).apply {
            text = getString(textRes)
            setTextColor(Color.WHITE)
            textSize = 13f
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF235D73.toInt())
            setOnClickListener { action() }
        }

    private fun testCalibration() {
        val position = currentDotPosition() ?: return
        calibrationRoot?.visibility = View.GONE
        handler.postDelayed({
            dispatchAt(position.first, position.second) {
                handler.postDelayed({ calibrationRoot?.visibility = View.VISIBLE }, 350L)
            }
        }, 120L)
    }

    private fun saveCalibration() {
        val profile = calibrationProfile ?: return
        val position = currentDotPosition() ?: return
        val editor = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit()
        if (profile == MainActivity.CalibrationProfile.PORTRAIT) {
            editor.putInt(MainActivity.KEY_PORTRAIT_X, position.first)
                .putInt(MainActivity.KEY_PORTRAIT_Y, position.second)
                .putBoolean(MainActivity.KEY_PORTRAIT_CALIBRATED, true)
        } else {
            editor.putInt(MainActivity.KEY_LANDSCAPE_X, position.first)
                .putInt(MainActivity.KEY_LANDSCAPE_Y, position.second)
                .putBoolean(MainActivity.KEY_LANDSCAPE_CALIBRATED, true)
        }
        editor.apply()
    }

    private fun currentDotPosition(): Pair<Int, Int>? {
        val dot = calibrationDot ?: return null
        val params = dot.layoutParams as FrameLayout.LayoutParams
        val metrics = resources.displayMetrics
        val centerX = params.leftMargin + dot.width / 2
        val centerY = params.topMargin + dot.height / 2
        return Pair(
            (centerX * 100f / metrics.widthPixels).roundToInt().coerceIn(0, 100),
            (centerY * 100f / metrics.heightPixels).roundToInt().coerceIn(0, 100)
        )
    }

    private fun isCurrentPreviewCalibrated(): Boolean {
        val prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
        return if (isLandscape()) {
            prefs.getBoolean(MainActivity.KEY_PREVIEW_LANDSCAPE_CALIBRATED, false)
        } else {
            prefs.getBoolean(MainActivity.KEY_PREVIEW_PORTRAIT_CALIBRATED, false)
        }
    }

    private fun configuredPreviewRegion(): PreviewRegion =
        savedPreviewRegion(
            if (isLandscape()) {
                MainActivity.CalibrationProfile.LANDSCAPE
            } else {
                MainActivity.CalibrationProfile.PORTRAIT
            }
        )

    private fun triggerWithThumbnail(
        onTriggered: (Boolean) -> Unit,
        onThumbnailStatus: () -> Unit,
        onThumbnail: (Bitmap?) -> Unit
    ) {
        val generation = ++thumbnailGeneration
        if (!isCurrentPreviewCalibrated()) {
            trigger { success ->
                onTriggered(success)
                if (success) onThumbnail(null)
            }
            return
        }
        captureConfiguredPreview { baseline ->
            if (generation != thumbnailGeneration) {
                baseline?.recycle()
                return@captureConfiguredPreview
            }
            val baselineSignature = baseline?.let { ThumbnailChange(thumbnailSignature(it)) }
            baseline?.recycle()
            trigger { success ->
                onTriggered(success)
                if (!success) return@trigger
                onThumbnailStatus()
                if (baselineSignature == null) {
                    onThumbnail(null)
                } else {
                    pollForUpdatedThumbnail(
                        generation,
                        baselineSignature,
                        0,
                        onThumbnail
                    )
                }
            }
        }
    }

    private fun pollForUpdatedThumbnail(
        generation: Int,
        baseline: ThumbnailChange,
        attempt: Int,
        callback: (Bitmap?) -> Unit
    ) {
        if (generation != thumbnailGeneration) return
        if (attempt >= 15) {
            callback(null)
            return
        }
        val delay = if (attempt == 0) 540L else 380L
        handler.postDelayed({
            if (generation != thumbnailGeneration) return@postDelayed
            if (cameraWindow() == null) return@postDelayed callback(null)
            captureConfiguredPreview { bitmap ->
                if (generation != thumbnailGeneration) {
                    bitmap?.recycle()
                    return@captureConfiguredPreview
                }
                if (bitmap == null) {
                    pollForUpdatedThumbnail(generation, baseline, attempt + 1, callback)
                    return@captureConfiguredPreview
                }
                val changed = baseline.updated(thumbnailSignature(bitmap))
                if (changed) {
                    callback(bitmap)
                } else {
                    bitmap.recycle()
                    pollForUpdatedThumbnail(generation, baseline, attempt + 1, callback)
                }
            }
        }, delay)
    }

    private fun captureConfiguredPreview(callback: (Bitmap?) -> Unit) {
        if (!isCurrentPreviewCalibrated()) {
            callback(null)
            return
        }
        takeScreenshotRegion(configuredPreviewRegion(), callback)
    }

    private fun takeScreenshotRegion(region: PreviewRegion, callback: (Bitmap?) -> Unit) {
        val window = cameraWindow() ?: return callback(null)
        if (Build.VERSION.SDK_INT < 34) return callback(null)
        val orientation = isLandscape()
        val listener = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                val buffer = screenshot.hardwareBuffer
                val result = try {
                    if (window != cameraWindow() || orientation != isLandscape()) return callback(null)
                    val bitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        ?: return callback(null)
                    val left = (bitmap.width * region.left / 100f).roundToInt()
                        .coerceIn(0, bitmap.width - 1)
                    val top = (bitmap.height * region.top / 100f).roundToInt()
                        .coerceIn(0, bitmap.height - 1)
                    val right = (left + bitmap.width * region.width / 100f).roundToInt()
                        .coerceIn(left + 1, bitmap.width)
                    val bottom = (top + bitmap.height * region.height / 100f).roundToInt()
                        .coerceIn(top + 1, bitmap.height)
                    val cropped = Bitmap.createBitmap(
                        bitmap,
                        left,
                        top,
                        right - left,
                        bottom - top
                    )
                    try {
                        cropped.copy(Bitmap.Config.ARGB_8888, false)
                    } finally {
                        if (cropped !== bitmap) cropped.recycle()
                        bitmap.recycle()
                    }
                } catch (_: RuntimeException) {
                    null
                } finally {
                    buffer.close()
                }
                callback(result)
            }

            override fun onFailure(errorCode: Int) = callback(null)
        }
        try {
            takeScreenshotOfWindow(window, mainExecutor, listener)
        } catch (_: RuntimeException) {
            callback(null)
        }
    }

    private fun thumbnailSignature(bitmap: Bitmap): IntArray {
        val signature = IntArray(64)
        var index = 0
        for (row in 0 until 8) {
            val y = ((row + 0.5f) * bitmap.height / 8f).toInt()
                .coerceIn(0, bitmap.height - 1)
            for (column in 0 until 8) {
                val x = ((column + 0.5f) * bitmap.width / 8f).toInt()
                    .coerceIn(0, bitmap.width - 1)
                signature[index++] = bitmap.getPixel(x, y)
            }
        }
        return signature
    }

    private fun removeCalibrationOverlay() {
        calibrationRoot?.let { runCatching { windowManager.removeView(it) } }
        calibrationRoot = null
        calibrationDot = null
        calibrationFrame = null
        calibrationPreview = null
        calibrationProfile = null
        calibrationKind = CalibrationKind.SHUTTER
    }

    private fun returnToBridge() {
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        })
    }

    private fun stopSession() {
        getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).edit()
            .putBoolean(MainActivity.KEY_ACTIVE, false)
            .apply()
        handler.removeCallbacksAndMessages(null)
        removeCalibrationOverlay()
        removeCapsule()
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun roundedBackground(fill: Int, stroke: Int, radiusDp: Int) =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private inner class DragListener(
        private val parent: FrameLayout,
        private val target: View
    ) : View.OnTouchListener {
        private var offsetX = 0f
        private var offsetY = 0f

        override fun onTouch(view: View?, event: MotionEvent): Boolean {
            val params = target.layoutParams as FrameLayout.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    offsetX = event.rawX - params.leftMargin
                    offsetY = event.rawY - params.topMargin
                }
                MotionEvent.ACTION_MOVE -> {
                    params.leftMargin = (event.rawX - offsetX).roundToInt()
                        .coerceIn(0, (parent.width - target.width).coerceAtLeast(0))
                    params.topMargin = (event.rawY - offsetY).roundToInt()
                        .coerceIn(0, (parent.height - target.height).coerceAtLeast(0))
                    target.layoutParams = params
                }
            }
            return true
        }
    }

    private inner class FrameMoveScaleListener(
        private val parent: FrameLayout,
        private val target: View
    ) : View.OnTouchListener {
        private var offsetX = 0f
        private var offsetY = 0f
        private val scaleDetector = ScaleGestureDetector(
            this@CameraTriggerAccessibilityService,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val params = target.layoutParams as FrameLayout.LayoutParams
                    val newWidth = (params.width * detector.scaleFactor).roundToInt()
                        .coerceIn(dp(64), parent.width.coerceAtLeast(dp(64)))
                    val newHeight = (params.height * detector.scaleFactor).roundToInt()
                        .coerceIn(dp(64), parent.height.coerceAtLeast(dp(64)))
                    params.width = newWidth
                    params.height = newHeight
                    params.leftMargin = params.leftMargin.coerceIn(
                        0,
                        (parent.width - newWidth).coerceAtLeast(0)
                    )
                    params.topMargin = params.topMargin.coerceIn(
                        0,
                        (parent.height - newHeight).coerceAtLeast(0)
                    )
                    target.layoutParams = params
                    return true
                }
            }
        )

        override fun onTouch(view: View?, event: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(event)
            val params = target.layoutParams as FrameLayout.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    offsetX = event.rawX - params.leftMargin
                    offsetY = event.rawY - params.topMargin
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                        params.leftMargin = (event.rawX - offsetX).roundToInt()
                            .coerceIn(0, (parent.width - params.width).coerceAtLeast(0))
                        params.topMargin = (event.rawY - offsetY).roundToInt()
                            .coerceIn(0, (parent.height - params.height).coerceAtLeast(0))
                        target.layoutParams = params
                    }
                }
            }
            return true
        }
    }

    private inner class ResizeListener(
        private val parent: FrameLayout,
        private val target: View
    ) : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startWidth = 0
        private var startHeight = 0

        override fun onTouch(view: View?, event: MotionEvent): Boolean {
            val params = target.layoutParams as FrameLayout.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startWidth = params.width
                    startHeight = params.height
                }
                MotionEvent.ACTION_MOVE -> {
                    params.width = (startWidth + event.rawX - downX).roundToInt()
                        .coerceIn(dp(64), (parent.width - params.leftMargin).coerceAtLeast(dp(64)))
                    params.height = (startHeight + event.rawY - downY).roundToInt()
                        .coerceIn(dp(64), (parent.height - params.topMargin).coerceAtLeast(dp(64)))
                    target.layoutParams = params
                }
            }
            return true
        }
    }

    private inner class CapsuleDragListener(
        private val target: View
    ) : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false

        override fun onTouch(view: View?, event: MotionEvent): Boolean {
            val params = capsuleParams ?: return false
            val metrics = resources.displayMetrics
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    params.x = (startX + dx).roundToInt()
                        .coerceIn(0, (metrics.widthPixels - target.width).coerceAtLeast(0))
                    params.y = (startY + dy).roundToInt()
                        .coerceIn(0, (metrics.heightPixels - target.height).coerceAtLeast(0))
                    windowManager.updateViewLayout(target, params)
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) saveCapsulePosition() else handleCapsuleTap()
                    target.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) saveCapsulePosition()
                }
            }
            return true
        }
    }

    private enum class CalibrationKind { SHUTTER, PREVIEW }

    private data class PendingCalibration(
        val profile: MainActivity.CalibrationProfile,
        val kind: CalibrationKind
    )

    private data class PreviewRegion(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    )

    companion object {
        @Volatile private var instance: CameraTriggerAccessibilityService? = null
        private var pendingCalibration: PendingCalibration? = null
        @Volatile private var controlScreenVisible = false

        fun isRunning(): Boolean = instance != null
        fun isCameraForeground() = instance?.cameraWindow() != null
        fun isReadyForCapture(): Boolean =
            instance?.let { it.calibrationRoot == null && it.isActive() && it.isCurrentOrientationCalibrated() } == true

        fun triggerShutter(callback: (Boolean) -> Unit) {
            instance?.trigger(callback) ?: callback(false)
        }

        fun triggerShutterWithThumbnail(
            onTriggered: (Boolean) -> Unit,
            onThumbnailStatus: () -> Unit,
            onThumbnail: (Bitmap?) -> Unit
        ) {
            instance?.triggerWithThumbnail(onTriggered, onThumbnailStatus, onThumbnail)
                ?: onTriggered(false)
        }

        fun cancelPendingThumbnail() {
            instance?.thumbnailGeneration = (instance?.thumbnailGeneration ?: 0) + 1
        }

        fun refreshOverlay() {
            instance?.handler?.post { instance?.updateCapsule() }
        }

        fun setControlScreenVisible(visible: Boolean) {
            controlScreenVisible = visible
            instance?.handler?.post { instance?.updateCapsule() }
        }

        fun showStatus(text: String) {
            instance?.handler?.post { instance?.showCapsuleText(text) }
        }

        fun beginCalibration(profile: MainActivity.CalibrationProfile) {
            pendingCalibration = PendingCalibration(profile, CalibrationKind.SHUTTER)
            instance?.handler?.post {
                pendingCalibration = null
                instance?.removeCalibrationOverlay()
                instance?.showCalibration(profile, CalibrationKind.SHUTTER)
            }
        }

        fun beginPreviewCalibration(profile: MainActivity.CalibrationProfile) {
            pendingCalibration = PendingCalibration(profile, CalibrationKind.PREVIEW)
            instance?.handler?.post {
                pendingCalibration = null
                instance?.removeCalibrationOverlay()
                instance?.showCalibration(profile, CalibrationKind.PREVIEW)
            }
        }

        fun startRemoteSession() {
            instance?.handler?.post { instance?.updateCapsule() }
        }

        fun stopRemoteSession() {
            instance?.handler?.post { instance?.stopSession() }
        }

        fun disableService() {
            instance?.handler?.post {
                instance?.stopSession()
                instance?.disableSelf()
            }
        }
    }
}
