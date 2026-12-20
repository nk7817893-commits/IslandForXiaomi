package com.aircapsule.hyperos.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.viewpager2.widget.ViewPager2
import com.aircapsule.hyperos.R
import com.aircapsule.hyperos.data.CapsuleItem
import com.aircapsule.hyperos.data.CapsulePrefs
import com.aircapsule.hyperos.data.CapsuleStateManager
import com.aircapsule.hyperos.databinding.ViewCapsuleOverlayBinding
import kotlin.math.roundToInt

/**
 * Manages the pure AMOLED Air Capsule overlay rendered inside AccessibilityService
 * using WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY.
 *
 * Features:
 * - Spring-physics morphing between collapsed punch-hole pill and expanded rectangular card
 * - Multi-activity ViewPager2 horizontal swipe in BOTH collapsed & expanded states
 * - Strict zero-latency Call timer reset on CALL_STATE_IDLE
 * - Live Media progress ticker running only when playing & expanded
 */
class CapsuleOverlayController(
    private val context: Context,
    private val prefs: CapsulePrefs
) : CapsulePagerAdapter.Callbacks {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density

    private val callTimerHandler = Handler(Looper.getMainLooper())
    private val mediaProgressHandler = Handler(Looper.getMainLooper())

    private var binding: ViewCapsuleOverlayBinding? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var capsuleBackground: GradientDrawable? = null
    private var isAttached = false
    private var isExpanded = false
    private var currentItems: List<CapsuleItem> = emptyList()

    private val adapter = CapsulePagerAdapter(this)

    private var widthSpring: SpringAnimation? = null
    private var heightSpring: SpringAnimation? = null
    private var radiusSpring: SpringAnimation? = null

    private var animatedWidthPx = 0f
    private var animatedHeightPx = 0f
    private var animatedRadiusPx = 0f

    private val callTimerRunnable = object : Runnable {
        override fun run() {
            if (currentItems.none { it is CapsuleItem.CallItem }) {
                stopAndResetCallTimer()
                return
            }
            adapter.tickCallTimer()
            callTimerHandler.postDelayed(this, CALL_TICK_MS)
        }
    }

    private val mediaProgressRunnable = object : Runnable {
        override fun run() {
            if (!isExpanded || currentItems.none { it is CapsuleItem.MediaItem && it.isPlaying }) {
                stopMediaProgressTicker()
                return
            }
            adapter.tickMediaProgress()
            mediaProgressHandler.postDelayed(this, MEDIA_TICK_MS)
        }
    }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            updatePageDots(currentItems.size, position)
            if (isExpanded) {
                animateCapsuleShape(expanded = true)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun initialize() {
        if (binding != null) return
        val inflated = ViewCapsuleOverlayBinding.inflate(LayoutInflater.from(context))
        binding = inflated

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ContextCompat.getColor(context, R.color.capsule_bg))
            setStroke(dpToPx(1f).roundToInt(), ContextCompat.getColor(context, R.color.capsule_border))
            cornerRadius = dpToPx(COLLAPSED_RADIUS_DP)
        }
        capsuleBackground = bg
        inflated.capsuleCard.background = bg
        inflated.capsuleCard.clipToOutline = true

        // Configure ViewPager2 for silky horizontal swipe in both collapsed & expanded modes
        inflated.capsulePager.adapter = adapter
        inflated.capsulePager.orientation = ViewPager2.ORIENTATION_HORIZONTAL
        inflated.capsulePager.offscreenPageLimit = 3
        inflated.capsulePager.registerOnPageChangeCallback(pageChangeCallback)

        // Collapse smoothly when user touches outside the expanded card
        inflated.root.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE && isExpanded) {
                collapse()
                true
            } else {
                false
            }
        }

        val initialW = getTargetWidthPx(expanded = false)
        val initialH = getTargetHeightPx(expanded = false)
        val initialR = getTargetRadiusPx(expanded = false)
        animatedWidthPx = initialW
        animatedHeightPx = initialH
        animatedRadiusPx = initialR
        applyCapsuleDimensions(initialW, initialH, initialR)

        windowParams = buildWindowParams()
        setupSpringAnimations(inflated.capsuleCard)
    }

    fun updateItems(items: List<CapsuleItem>) {
        if (!prefs.capsuleEnabled) {
            stopAndResetCallTimer()
            stopMediaProgressTicker()
            hideOverlay()
            currentItems = emptyList()
            return
        }

        val hadCall = currentItems.any { it is CapsuleItem.CallItem }
        val hasCall = items.any { it is CapsuleItem.CallItem }
        val previousActiveId = adapter.getItemAt(binding?.capsulePager?.currentItem ?: 0)?.id

        currentItems = items

        if (items.isEmpty()) {
            stopAndResetCallTimer()
            stopMediaProgressTicker()
            isExpanded = false
            adapter.setExpanded(false)
            adapter.submitItems(emptyList())
            hideOverlay()
            return
        }

        // Strict instant call timer reset the millisecond CALL_STATE_IDLE clears the CallItem
        if (hadCall && !hasCall) {
            stopAndResetCallTimer()
            if (previousActiveId == CapsuleItem.CallItem.ID && isExpanded) {
                isExpanded = false
                adapter.setExpanded(false)
            }
        }

        if (binding == null) {
            initialize()
        }

        adapter.submitItems(items)
        showOverlay()

        // If a Call just started, jump to it immediately for instant visibility
        val pager = binding?.capsulePager
        if (pager != null) {
            val targetIndex = when {
                !hadCall && hasCall -> items.indexOfFirst { it is CapsuleItem.CallItem }
                previousActiveId != null -> items.indexOfFirst { it.id == previousActiveId }.takeIf { it >= 0 } ?: 0
                else -> 0
            }
            if (pager.currentItem != targetIndex) {
                pager.setCurrentItem(targetIndex, false)
            }
            updatePageDots(items.size, targetIndex)
        }

        // Sync Call timer ticker
        if (hasCall) {
            startCallTimerTicker()
        } else {
            stopAndResetCallTimer()
        }

        // Sync Media progress ticker
        val hasPlayingMedia = items.any { it is CapsuleItem.MediaItem && it.isPlaying }
        if (hasPlayingMedia && isExpanded) {
            startMediaProgressTicker()
        } else {
            stopMediaProgressTicker()
        }

        // Ensure capsule size matches current state & page
        animateCapsuleShape(isExpanded)
    }

    fun applyPrefsUpdate() {
        val params = windowParams ?: return
        params.x = dpToPx(prefs.offsetXDp).roundToInt()
        params.y = dpToPx(prefs.offsetYDp).roundToInt()
        if (isAttached) {
            try {
                windowManager.updateViewLayout(binding?.root, params)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed updating overlay position", t)
            }
        }
        animateCapsuleShape(isExpanded)
        if (!prefs.capsuleEnabled) {
            hideOverlay()
        }
    }

    fun release() {
        stopAndResetCallTimer()
        stopMediaProgressTicker()
        widthSpring?.cancel()
        heightSpring?.cancel()
        radiusSpring?.cancel()
        binding?.capsulePager?.unregisterOnPageChangeCallback(pageChangeCallback)
        hideOverlay()
        binding = null
        windowParams = null
        capsuleBackground = null
    }

    override fun onToggleExpand() {
        if (isExpanded) collapse() else expand()
    }

    override fun onCollapse() {
        collapse()
    }

    override fun onEndCall() {
        CapsuleStateManager.endCall()
        // Actual dismissal happens instantly when CALL_STATE_IDLE fires;
        // collapse right away for crisp haptic/visual feedback
        collapse()
    }

    override fun onToggleSpeakerphone() {
        CapsuleStateManager.toggleSpeakerphone()
    }

    override fun onMediaPrevious() {
        CapsuleStateManager.mediaPrevious()
    }

    override fun onMediaPlayPause() {
        CapsuleStateManager.mediaPlayPause()
    }

    override fun onMediaNext() {
        CapsuleStateManager.mediaNext()
    }

    override fun onTurnOffTorch() {
        CapsuleStateManager.turnOffTorch()
        collapse()
    }

    override fun onTurnOffOrOpenHotspot() {
        collapse()
        CapsuleStateManager.turnOffOrOpenHotspotSettings()
    }

    private fun expand() {
        if (isExpanded || currentItems.isEmpty()) return
        isExpanded = true
        adapter.setExpanded(true)
        updateOutsideTouchFlag(watchOutside = true)
        animateCapsuleShape(expanded = true)
        if (currentItems.any { it is CapsuleItem.MediaItem && it.isPlaying }) {
            startMediaProgressTicker()
        }
    }

    private fun collapse() {
        if (!isExpanded) return
        isExpanded = false
        adapter.setExpanded(false)
        stopMediaProgressTicker()
        updateOutsideTouchFlag(watchOutside = false)
        animateCapsuleShape(expanded = false)
    }

    private fun startCallTimerTicker() {
        callTimerHandler.removeCallbacksAndMessages(null)
        callTimerHandler.post(callTimerRunnable)
    }

    private fun stopAndResetCallTimer() {
        callTimerHandler.removeCallbacksAndMessages(null)
        adapter.resetCallTimerToZero()
    }

    private fun startMediaProgressTicker() {
        mediaProgressHandler.removeCallbacksAndMessages(null)
        mediaProgressHandler.post(mediaProgressRunnable)
    }

    private fun stopMediaProgressTicker() {
        mediaProgressHandler.removeCallbacksAndMessages(null)
    }

    private fun showOverlay() {
        val view = binding?.root ?: return
        val params = windowParams ?: return
        params.x = dpToPx(prefs.offsetXDp).roundToInt()
        params.y = dpToPx(prefs.offsetYDp).roundToInt()
        if (!isAttached) {
            try {
                windowManager.addView(view, params)
                isAttached = true
                // Subtle pop-in spring scale matching Realme UI 7.0
                binding?.capsuleCard?.apply {
                    scaleX = 0.72f
                    scaleY = 0.72f
                    alpha = 0f
                    animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(220L)
                        .start()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed adding TYPE_ACCESSIBILITY_OVERLAY view", t)
            }
        }
    }

    private fun hideOverlay() {
        val view = binding?.root ?: return
        if (isAttached) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Throwable) {
                try {
                    windowManager.removeView(view)
                } catch (_: Throwable) {
                }
            } finally {
                isAttached = false
                updateOutsideTouchFlag(watchOutside = false)
            }
        }
    }

    private fun buildWindowParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = dpToPx(prefs.offsetXDp).roundToInt()
            y = dpToPx(prefs.offsetYDp).roundToInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun updateOutsideTouchFlag(watchOutside: Boolean) {
        val params = windowParams ?: return
        val newFlags = if (watchOutside) {
            params.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        }
        if (newFlags == params.flags) return
        params.flags = newFlags
        if (isAttached) {
            try {
                windowManager.updateViewLayout(binding?.root, params)
            } catch (_: Throwable) {
            }
        }
    }

    private fun setupSpringAnimations(target: View) {
        val springForceFactory = {
            SpringForce().apply {
                stiffness = SpringForce.STIFFNESS_MEDIUM
                dampingRatio = 0.72f
            }
        }

        widthSpring = SpringAnimation(
            target,
            object : FloatPropertyCompat<View>("capsuleWidth") {
                override fun getValue(view: View): Float = animatedWidthPx
                override fun setValue(view: View, value: Float) {
                    animatedWidthPx = value
                    applyCapsuleDimensions(animatedWidthPx, animatedHeightPx, animatedRadiusPx)
                }
            }
        ).apply { spring = springForceFactory() }

        heightSpring = SpringAnimation(
            target,
            object : FloatPropertyCompat<View>("capsuleHeight") {
                override fun getValue(view: View): Float = animatedHeightPx
                override fun setValue(view: View, value: Float) {
                    animatedHeightPx = value
                    applyCapsuleDimensions(animatedWidthPx, animatedHeightPx, animatedRadiusPx)
                }
            }
        ).apply { spring = springForceFactory() }

        radiusSpring = SpringAnimation(
            target,
            object : FloatPropertyCompat<View>("capsuleRadius") {
                override fun getValue(view: View): Float = animatedRadiusPx
                override fun setValue(view: View, value: Float) {
                    animatedRadiusPx = value
                    capsuleBackground?.cornerRadius = value.coerceAtLeast(0f)
                }
            }
        ).apply { spring = springForceFactory() }
    }

    private fun animateCapsuleShape(expanded: Boolean) {
        val targetW = getTargetWidthPx(expanded)
        val targetH = getTargetHeightPx(expanded)
        val targetR = getTargetRadiusPx(expanded)

        if (!isAttached) {
            animatedWidthPx = targetW
            animatedHeightPx = targetH
            animatedRadiusPx = targetR
            applyCapsuleDimensions(targetW, targetH, targetR)
            return
        }

        widthSpring?.animateToFinalPosition(targetW)
        heightSpring?.animateToFinalPosition(targetH)
        radiusSpring?.animateToFinalPosition(targetR)
    }

    private fun applyCapsuleDimensions(widthPx: Float, heightPx: Float, radiusPx: Float) {
        val card = binding?.capsuleCard ?: return
        val lp = card.layoutParams ?: return
        lp.width = widthPx.roundToInt().coerceAtLeast(1)
        lp.height = heightPx.roundToInt().coerceAtLeast(1)
        card.layoutParams = lp
        capsuleBackground?.cornerRadius = radiusPx.coerceAtLeast(0f)
    }

    private fun getScaleFactor(): Float = (prefs.scalePercent / 100f).coerceIn(0.7f, 1.4f)

    private fun getTargetWidthPx(expanded: Boolean): Float {
        val screenWidthPx = context.resources.displayMetrics.widthPixels.toFloat()
        val scale = getScaleFactor()
        return if (expanded) {
            val desired = dpToPx(EXPANDED_WIDTH_DP) * scale
            desired.coerceAtMost(screenWidthPx - dpToPx(24f))
        } else {
            val desired = dpToPx(COLLAPSED_WIDTH_DP) * scale
            desired.coerceAtMost(screenWidthPx - dpToPx(48f))
        }
    }

    private fun getTargetHeightPx(expanded: Boolean): Float {
        val scale = getScaleFactor()
        val activeItem = adapter.getItemAt(binding?.capsulePager?.currentItem ?: 0)
        val extraDotSpace = if (currentItems.size > 1) dpToPx(6f) else 0f
        return if (expanded) {
            val baseDp = when (activeItem) {
                is CapsuleItem.MediaItem -> EXPANDED_MEDIA_HEIGHT_DP
                is CapsuleItem.CallItem -> EXPANDED_CALL_HEIGHT_DP
                else -> EXPANDED_COMPACT_HEIGHT_DP
            }
            (dpToPx(baseDp) * scale) + extraDotSpace
        } else {
            (dpToPx(COLLAPSED_HEIGHT_DP) * scale) + if (currentItems.size > 1) dpToPx(4f) else 0f
        }
    }

    private fun getTargetRadiusPx(expanded: Boolean): Float {
        val scale = getScaleFactor()
        return dpToPx(if (expanded) EXPANDED_RADIUS_DP else COLLAPSED_RADIUS_DP) * scale
    }

    private fun updatePageDots(count: Int, selectedIndex: Int) {
        val container = binding?.pageIndicator ?: return
        if (count <= 1) {
            container.visibility = View.GONE
            container.removeAllViews()
            return
        }
        container.visibility = View.VISIBLE
        if (container.childCount != count) {
            container.removeAllViews()
            repeat(count) {
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.WHITE)
                    }
                }
                val lp = LinearLayout.LayoutParams(dpToPx(4f).roundToInt(), dpToPx(4f).roundToInt()).apply {
                    marginStart = dpToPx(2.5f).roundToInt()
                    marginEnd = dpToPx(2.5f).roundToInt()
                }
                container.addView(dot, lp)
            }
        }
        for (i in 0 until container.childCount) {
            val dot = container.getChildAt(i)
            val isSelected = i == selectedIndex
            val sizePx = dpToPx(if (isSelected) 10f else 4f).roundToInt()
            val heightPx = dpToPx(4f).roundToInt()
            val lp = dot.layoutParams as LinearLayout.LayoutParams
            lp.width = sizePx
            lp.height = heightPx
            dot.layoutParams = lp
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(2f)
                setColor(if (isSelected) Color.WHITE else Color.parseColor("#55FFFFFF"))
            }
        }
    }

    private fun dpToPx(dp: Float): Float = dp * density

    companion object {
        private const val TAG = "CapsuleOverlayCtrl"

        private const val COLLAPSED_WIDTH_DP = 176f
        private const val COLLAPSED_HEIGHT_DP = 34f
        private const val COLLAPSED_RADIUS_DP = 17f

        private const val EXPANDED_WIDTH_DP = 344f
        private const val EXPANDED_MEDIA_HEIGHT_DP = 152f
        private const val EXPANDED_CALL_HEIGHT_DP = 124f
        private const val EXPANDED_COMPACT_HEIGHT_DP = 108f
        private const val EXPANDED_RADIUS_DP = 28f

        private const val CALL_TICK_MS = 500L
        private const val MEDIA_TICK_MS = 500L
    }
}
