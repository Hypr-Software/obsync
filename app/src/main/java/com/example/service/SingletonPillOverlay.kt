package com.example.service

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.sync.PillToastBus
import com.example.sync.PillToastEvent
import com.example.sync.PillToastTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Process-wide singleton that renders at most ONE top-positioned pill overlay instance outside
 * Obsync. The WindowManager window stays a fixed full-width transparent host so SurfaceFlinger
 * never reallocates or flashes when the inner pill morphs smoothly between loading, success,
 * warning, error, neutral, and offline states.
 */
object SingletonPillOverlay {

    private data class TonePalette(
        val background: Int,
        val stroke: Int,
    )

    private data class PillMetrics(
        val pillWidth: Int,
        val pillHeight: Int,
        val padH: Int,
        val padV: Int,
        val textWidth: Int,
        val textHeight: Int,
        val maxTextWidth: Int,
        val hasText: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val morphInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val exitInterpolator = PathInterpolator(0.4f, 0f, 1f, 1f)
    private val iconInOvershoot = OvershootInterpolator(1.3f)
    private val iconInSmooth = DecelerateInterpolator()
    private val fadeOutFast = AccelerateInterpolator()

    private var activeService: AccessibilityService? = null
    private var windowManager: WindowManager? = null
    private var observerJob: Job? = null

    private var rootHost: FrameLayout? = null
    private var pillCard: FrameLayout? = null
    private var pillBackground: GradientDrawable? = null
    private var contentRow: LinearLayout? = null
    private var iconSlot: FrameLayout? = null
    private var progressView: ProgressBar? = null
    private var statusIconA: ImageView? = null
    private var statusIconB: ImageView? = null
    private var useIconANext = true
    private var dotView: View? = null
    private var activeIndicatorView: View? = null

    private var labelSlot: FrameLayout? = null
    private var activeLabelView: TextView? = null
    private var inactiveLabelView: TextView? = null
    private var measureLabelView: TextView? = null

    private var isAddedToWindow = false
    private var isAnimatingOut = false
    private var hideGeneration = 0
    private var morphGeneration = 0
    private var lastDisplayWidthPx = 0
    private var lastTopOffsetPx = -1

    private var currentTone: PillToastTone? = null
    private var currentMessage: String = ""
    private var currentHasText: Boolean = false
    private var currentTextWidth: Int = 0
    private var currentTextHeight: Int = 0
    private var currentPadH: Int = 0
    private var currentBgColor: Int = COLOR_BG_DEFAULT
    private var currentStrokeColor: Int = COLOR_STROKE_DEFAULT
    private var syncingShownAtMs: Long = 0L

    private var sizeAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var deferredEvent: PillToastEvent? = null
    private var deferredRunnable: Runnable? = null

    fun attach(service: AccessibilityService) {
        scope.launch {
            if (activeService === service && observerJob?.isActive == true) return@launch
            removeImmediateLocked()
            activeService = service
            windowManager = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

            observerJob?.cancel()
            observerJob = scope.launch {
                combine(
                    PillToastBus.activeToast,
                    PillToastBus.isAppInForeground,
                    PillToastBus.isObsyncWindowActive,
                ) { event, inForeground, obsyncWindowActive ->
                    if (inForeground || obsyncWindowActive) null else event
                }
                    .distinctUntilChanged()
                    .collect { event ->
                        if (event == null) {
                            cancelDeferredEventLocked()
                            if (PillToastBus.isAppInForeground.value || PillToastBus.isObsyncWindowActive.value) {
                                removeImmediateLocked()
                            } else {
                                animateOutAndRemoveLocked()
                            }
                        } else {
                            showOrUpdateInPlaceLocked(event)
                        }
                    }
            }
        }
    }

    fun detach(service: AccessibilityService) {
        scope.launch {
            if (activeService !== service) return@launch
            observerJob?.cancel()
            observerJob = null
            cancelDeferredEventLocked()
            removeImmediateLocked()
            windowManager = null
            activeService = null
        }
    }

    private fun showOrUpdateInPlaceLocked(event: PillToastEvent) {
        val service = activeService ?: return
        val wm = windowManager ?: return

        cancelDeferredEventLocked()

        // Avoid twinkling on ultra-fast syncs by keeping SYNCING visible briefly before morphing
        // into its final outcome, while extending the outcome's deadline to keep full read time.
        if (isAddedToWindow &&
            !isAnimatingOut &&
            currentTone == PillToastTone.SYNCING &&
            (event.tone == PillToastTone.SUCCESS ||
                event.tone == PillToastTone.WARNING ||
                event.tone == PillToastTone.ERROR)
        ) {
            val elapsed = SystemClock.uptimeMillis() - syncingShownAtMs
            val remaining = MIN_SYNCING_DWELL_MS - elapsed
            if (remaining > 16L) {
                deferredEvent = event
                PillToastBus.rescheduleDismiss(event.id, event.durationMs + remaining)
                val runnable = Runnable {
                    if (deferredEvent?.id != event.id) return@Runnable
                    deferredEvent = null
                    deferredRunnable = null
                    if (PillToastBus.activeToast.value?.id == event.id &&
                        !PillToastBus.isAppInForeground.value &&
                        !PillToastBus.isObsyncWindowActive.value
                    ) {
                        val activeSvc = activeService ?: return@Runnable
                        val activeWm = windowManager ?: return@Runnable
                        applyEventLocked(activeSvc, activeWm, event)
                    }
                }
                deferredRunnable = runnable
                mainHandler.postDelayed(runnable, remaining)
                return
            }
        }

        applyEventLocked(service, wm, event)
    }

    private fun applyEventLocked(
        service: AccessibilityService,
        wm: WindowManager,
        event: PillToastEvent,
    ) {
        val metricsInfo = service.resources.displayMetrics
        val density = metricsInfo.density
        val scaledDensity = metricsInfo.scaledDensity
        val displayWidth = getDisplayWidthPx(service, wm)
        val topOffsetPx = computeTopOffsetPx(service, wm, density)
        val hostHeightPx = computeHostHeightPx(density, scaledDensity)
        val maxPillWidth = (displayWidth - dp(density, HOST_SIDE_MARGIN_DP * 2))
            .coerceAtLeast(dp(density, 200f))

        val targetMetrics = measurePillTargetLocked(
            context = service,
            message = event.message,
            maxPillWidth = maxPillWidth,
            density = density,
        )

        if (rootHost == null || pillCard == null || !isAddedToWindow) {
            createPillViewsLocked(service, density)
            val host = rootHost ?: return
            val card = pillCard ?: return

            bindInitialStateLocked(service, event, targetMetrics, density)

            val layoutParams = buildWindowLayoutParams(hostHeightPx, topOffsetPx)
            card.alpha = 0f
            card.translationY = -ENTRANCE_TRANSLATE_DP * density
            card.scaleX = ENTRANCE_SCALE
            card.scaleY = ENTRANCE_SCALE

            val added = runCatching {
                wm.addView(host, layoutParams)
                true
            }.getOrDefault(false)

            if (!added) {
                clearViewReferencesLocked()
                return
            }

            isAddedToWindow = true
            isAnimatingOut = false
            hideGeneration++
            lastDisplayWidthPx = displayWidth
            lastTopOffsetPx = topOffsetPx

            card.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(ENTRANCE_DURATION_MS)
                .setInterpolator(morphInterpolator)
                .start()
        } else {
            val host = rootHost ?: return
            val card = pillCard ?: return
            hideGeneration++
            val wasAnimatingOut = isAnimatingOut
            isAnimatingOut = false

            // Only update the WindowManager layout if screen rotation or display width changed.
            if (displayWidth != lastDisplayWidthPx || topOffsetPx != lastTopOffsetPx) {
                lastDisplayWidthPx = displayWidth
                lastTopOffsetPx = topOffsetPx
                runCatching {
                    wm.updateViewLayout(host, buildWindowLayoutParams(hostHeightPx, topOffsetPx))
                }
            }

            // Smoothly continue or reverse visibility if interrupted mid-enter or mid-exit;
            // never hard-snap alpha or translationY while animating.
            val needsVisibilitySettle = wasAnimatingOut ||
                card.alpha < 0.99f ||
                abs(card.translationY) > 0.5f ||
                abs(card.scaleX - 1f) > 0.005f
            if (needsVisibilitySettle) {
                card.animate().cancel()
                val duration = if (wasAnimatingOut) RESUME_DURATION_MS else ENTRANCE_DURATION_MS
                card.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(duration)
                    .setInterpolator(morphInterpolator)
                    .start()
            }

            morphInPlaceLocked(service, event, targetMetrics, density)
        }
    }

    private fun buildWindowLayoutParams(
        hostHeightPx: Int,
        topOffsetPx: Int,
    ): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        hostHeightPx,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = topOffsetPx
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fitInsetsTypes = 0
        }
    }

    private fun createPillViewsLocked(
        context: Context,
        density: Float,
    ) {
        val shadowTopPad = dp(density, HOST_SHADOW_TOP_PAD_DP)
        val shadowBottomPad = dp(density, HOST_SHADOW_BOTTOM_PAD_DP)
        val slotSize = dp(density, ICON_SLOT_DP)
        val spinnerSize = dp(density, SPINNER_SIZE_DP)
        val iconSize = dp(density, ICON_SIZE_DP)
        val dotSize = dp(density, DOT_SIZE_DP)
        val strokeWidthPx = (1.25f * density).roundToInt().coerceAtLeast(1)

        val host = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(0, shadowTopPad, 0, shadowBottomPad)
        }

        val bgDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(density, PILL_MIN_HEIGHT_DP) / 2f
            setColor(COLOR_BG_DEFAULT)
            setStroke(strokeWidthPx, COLOR_STROKE_DEFAULT)
        }

        val card = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                dp(density, PILL_MIN_HEIGHT_DP),
                dp(density, PILL_MIN_HEIGHT_DP),
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            )
            background = bgDrawable
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                }
            }
            clipToOutline = true
            clipChildren = true
            clipToPadding = false
            elevation = PILL_ELEVATION_DP * density
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = Color.argb(46, 9, 9, 11)
                outlineSpotShadowColor = Color.argb(64, 9, 9, 11)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        val row = LinearLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL or Gravity.START,
            )
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val slot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(slotSize, slotSize)
            clipChildren = false
            clipToPadding = false
        }

        val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
            layoutParams = FrameLayout.LayoutParams(spinnerSize, spinnerSize, Gravity.CENTER)
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(COLOR_PURPLE)
            visibility = View.INVISIBLE
            alpha = 0f
            scaleX = 0.6f
            scaleY = 0.6f
        }

        val iconA = createStatusImageView(context, iconSize)
        val iconB = createStatusImageView(context, iconSize)

        val dot = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_NEUTRAL_DOT)
            }
            visibility = View.INVISIBLE
            alpha = 0f
            scaleX = 0.6f
            scaleY = 0.6f
        }

        slot.addView(spinner)
        slot.addView(iconA)
        slot.addView(iconB)
        slot.addView(dot)

        val textSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT)
            clipChildren = false
            clipToPadding = false
        }

        val labelA = createLabelTextView(context)
        val labelB = createLabelTextView(context)
        textSlot.addView(labelA)
        textSlot.addView(labelB)

        row.addView(slot)
        row.addView(textSlot)
        card.addView(row)
        host.addView(card)

        rootHost = host
        pillCard = card
        pillBackground = bgDrawable
        contentRow = row
        iconSlot = slot
        progressView = spinner
        statusIconA = iconA
        statusIconB = iconB
        useIconANext = true
        dotView = dot
        activeIndicatorView = null
        labelSlot = textSlot
        activeLabelView = labelA
        inactiveLabelView = labelB
        if (measureLabelView == null) {
            measureLabelView = createLabelTextView(context)
        }
    }

    private fun createStatusImageView(context: Context, iconSize: Int): ImageView =
        ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.INVISIBLE
            alpha = 0f
            scaleX = 0.6f
            scaleY = 0.6f
        }

    private fun createLabelTextView(context: Context): TextView =
        TextView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL or Gravity.START,
            )
            setTextColor(COLOR_INK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SIZE_SP)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = -0.01f
            includeFontPadding = false
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.INVISIBLE
            alpha = 0f
        }

    private fun bindInitialStateLocked(
        context: Context,
        event: PillToastEvent,
        metrics: PillMetrics,
        density: Float,
    ) {
        val card = pillCard ?: return
        val bg = pillBackground ?: return
        val row = contentRow ?: return
        val textSlot = labelSlot ?: return
        val label = activeLabelView ?: return
        val idleLabel = inactiveLabelView ?: return

        val palette = paletteForTone(event.tone)
        val strokeWidthPx = (1.25f * density).roundToInt().coerceAtLeast(1)
        currentBgColor = palette.background
        currentStrokeColor = palette.stroke
        bg.setColor(palette.background)
        bg.setStroke(strokeWidthPx, palette.stroke)
        bg.cornerRadius = metrics.pillHeight / 2f

        (card.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.width = metrics.pillWidth
            lp.height = metrics.pillHeight
            card.layoutParams = lp
        }
        row.setPadding(metrics.padH, metrics.padV, metrics.padH, metrics.padV)

        val indicator = prepareIndicatorViewLocked(event.tone)
        resetAllIndicatorsHiddenLocked(except = indicator)
        indicator?.apply {
            animate().cancel()
            visibility = View.VISIBLE
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
        }
        activeIndicatorView = indicator

        val gap = dp(density, ICON_TEXT_GAP_DP)
        (textSlot.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.marginStart = if (metrics.hasText) gap else 0
            lp.width = if (metrics.hasText) metrics.textWidth else 0
            lp.height = if (metrics.hasText) metrics.textHeight else 0
            textSlot.layoutParams = lp
        }

        idleLabel.animate().cancel()
        idleLabel.visibility = View.INVISIBLE
        idleLabel.alpha = 0f
        idleLabel.text = ""

        label.animate().cancel()
        if (metrics.hasText) {
            label.maxWidth = metrics.maxTextWidth
            label.text = event.message
            (label.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.width = metrics.textWidth
                lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
                label.layoutParams = lp
            }
            label.visibility = View.VISIBLE
            label.alpha = 1f
            label.translationY = 0f
        } else {
            label.visibility = View.INVISIBLE
            label.alpha = 0f
            label.text = ""
        }

        currentTone = event.tone
        currentMessage = event.message
        currentHasText = metrics.hasText
        currentTextWidth = metrics.textWidth
        currentTextHeight = metrics.textHeight
        currentPadH = metrics.padH
        if (event.tone == PillToastTone.SYNCING) {
            syncingShownAtMs = SystemClock.uptimeMillis()
        }
        card.contentDescription = contentDescriptionFor(context, event)
    }

    private fun morphInPlaceLocked(
        context: Context,
        event: PillToastEvent,
        metrics: PillMetrics,
        density: Float,
    ) {
        val card = pillCard ?: return
        val bg = pillBackground ?: return
        val row = contentRow ?: return
        val textSlot = labelSlot ?: return
        val gen = ++morphGeneration

        val toneChanged = event.tone != currentTone
        val messageChanged = event.message != currentMessage

        // 1. Crossfade & scale indicator only when tone changes (keeps spinner rotating steadily
        //    across consecutive SYNCING status messages like Checking -> Downloading).
        if (toneChanged) {
            val outgoing = activeIndicatorView
            val incoming = prepareIndicatorViewLocked(event.tone)
            if (outgoing != null && outgoing !== incoming) {
                outgoing.animate().cancel()
                outgoing.animate()
                    .setStartDelay(0L)
                    .alpha(0f)
                    .scaleX(0.6f)
                    .scaleY(0.6f)
                    .setDuration(ICON_OUT_DURATION_MS)
                    .setInterpolator(fadeOutFast)
                    .withEndAction {
                        if (activeIndicatorView !== outgoing) {
                            outgoing.visibility = View.INVISIBLE
                        }
                    }
                    .start()
            }
            if (incoming != null) {
                incoming.animate().cancel()
                incoming.visibility = View.VISIBLE
                incoming.alpha = 0f
                incoming.scaleX = 0.6f
                incoming.scaleY = 0.6f
                val interp = if (event.tone == PillToastTone.SYNCING || event.tone == PillToastTone.NEUTRAL) {
                    iconInSmooth
                } else {
                    iconInOvershoot
                }
                incoming.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(ICON_IN_DELAY_MS)
                    .setDuration(ICON_IN_DURATION_MS)
                    .setInterpolator(interp)
                    .start()
            }
            activeIndicatorView = incoming
        }

        // 2. Crossfade & subtly slide label only when text changes.
        val gap = dp(density, ICON_TEXT_GAP_DP)
        if (messageChanged) {
            val outgoing = activeLabelView
            val incoming = inactiveLabelView
            if (outgoing != null && incoming != null) {
                activeLabelView = incoming
                inactiveLabelView = outgoing

                val slidePx = LABEL_SLIDE_DP * density
                val outWidth = outgoing.width.takeIf { it > 0 } ?: currentTextWidth
                val outHeight = outgoing.height.takeIf { it > 0 } ?: currentTextHeight

                (textSlot.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    lp.marginStart = if (metrics.hasText || currentHasText) gap else 0
                    lp.width = maxOf(outWidth, metrics.textWidth)
                    lp.height = maxOf(outHeight, metrics.textHeight).coerceAtLeast(if (metrics.hasText) 1 else 0)
                    textSlot.layoutParams = lp
                }

                if (currentHasText) {
                    (outgoing.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                        lp.width = outWidth
                        outgoing.layoutParams = lp
                    }
                    outgoing.animate().cancel()
                    outgoing.animate()
                        .setStartDelay(0L)
                        .alpha(0f)
                        .translationY(-slidePx)
                        .setDuration(LABEL_OUT_DURATION_MS)
                        .setInterpolator(fadeOutFast)
                        .withEndAction {
                            if (activeLabelView !== outgoing) {
                                outgoing.visibility = View.INVISIBLE
                                outgoing.text = ""
                                outgoing.translationY = 0f
                            }
                        }
                        .start()
                } else {
                    outgoing.animate().cancel()
                    outgoing.visibility = View.INVISIBLE
                    outgoing.alpha = 0f
                    outgoing.text = ""
                }

                incoming.animate().cancel()
                if (metrics.hasText) {
                    incoming.maxWidth = metrics.maxTextWidth
                    incoming.text = event.message
                    (incoming.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                        lp.width = metrics.textWidth
                        lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
                        incoming.layoutParams = lp
                    }
                    incoming.visibility = View.VISIBLE
                    incoming.alpha = 0f
                    incoming.translationY = slidePx
                    incoming.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay(LABEL_IN_DELAY_MS)
                        .setDuration(LABEL_IN_DURATION_MS)
                        .setInterpolator(morphInterpolator)
                        .start()
                } else {
                    incoming.visibility = View.INVISIBLE
                    incoming.alpha = 0f
                    incoming.text = ""
                    incoming.translationY = 0f
                }
            }
        }

        // 3. Smoothly morph pill width, height, horizontal padding, and capsule radius in-place.
        val startW = card.width.takeIf { it > 0 }
            ?: card.layoutParams.width.takeIf { it > 0 }
            ?: metrics.pillWidth
        val startH = card.height.takeIf { it > 0 }
            ?: card.layoutParams.height.takeIf { it > 0 }
            ?: metrics.pillHeight
        val startPadH = currentPadH.takeIf { it > 0 } ?: metrics.padH

        sizeAnimator?.cancel()
        if (startW != metrics.pillWidth || startH != metrics.pillHeight || startPadH != metrics.padH) {
            sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SIZE_MORPH_DURATION_MS
                interpolator = morphInterpolator
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    val w = (startW + (metrics.pillWidth - startW) * f).roundToInt()
                    val h = (startH + (metrics.pillHeight - startH) * f).roundToInt()
                    val pH = (startPadH + (metrics.padH - startPadH) * f).roundToInt()
                    currentPadH = pH
                    (card.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                        if (lp.width != w || lp.height != h) {
                            lp.width = w
                            lp.height = h
                            card.layoutParams = lp
                        }
                    }
                    if (row.paddingLeft != pH) {
                        row.setPadding(pH, metrics.padV, pH, metrics.padV)
                    }
                    bg.cornerRadius = h / 2f
                    card.invalidateOutline()
                }
                doOnEnd {
                    if (morphGeneration == gen) {
                        finalizeTextSlotBoundsLocked(metrics, gap)
                    }
                }
                start()
            }
        } else {
            currentPadH = metrics.padH
            bg.cornerRadius = metrics.pillHeight / 2f
            card.invalidateOutline()
            mainHandler.postDelayed({
                if (morphGeneration == gen) {
                    finalizeTextSlotBoundsLocked(metrics, gap)
                }
            }, LABEL_IN_DELAY_MS + LABEL_IN_DURATION_MS)
        }

        // 4. Smoothly morph background tint and border stroke color.
        val targetPalette = paletteForTone(event.tone)
        if (currentBgColor != targetPalette.background || currentStrokeColor != targetPalette.stroke) {
            val fromBg = currentBgColor
            val fromStroke = currentStrokeColor
            val strokeWidthPx = (1.25f * density).roundToInt().coerceAtLeast(1)
            colorAnimator?.cancel()
            colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = COLOR_MORPH_DURATION_MS
                interpolator = morphInterpolator
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    val nextBg = ColorUtils.blendARGB(fromBg, targetPalette.background, f)
                    val nextStroke = ColorUtils.blendARGB(fromStroke, targetPalette.stroke, f)
                    currentBgColor = nextBg
                    currentStrokeColor = nextStroke
                    bg.setColor(nextBg)
                    bg.setStroke(strokeWidthPx, nextStroke)
                }
                start()
            }
        }

        if (event.tone == PillToastTone.SYNCING && currentTone != PillToastTone.SYNCING) {
            syncingShownAtMs = SystemClock.uptimeMillis()
        }
        currentTone = event.tone
        currentMessage = event.message
        currentHasText = metrics.hasText
        currentTextWidth = metrics.textWidth
        currentTextHeight = metrics.textHeight
        card.contentDescription = contentDescriptionFor(context, event)
    }

    private fun finalizeTextSlotBoundsLocked(metrics: PillMetrics, gap: Int) {
        val textSlot = labelSlot ?: return
        (textSlot.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.marginStart = if (metrics.hasText) gap else 0
            lp.width = if (metrics.hasText) metrics.textWidth else 0
            lp.height = if (metrics.hasText) metrics.textHeight else 0
            textSlot.layoutParams = lp
        }
    }

    private fun prepareIndicatorViewLocked(tone: PillToastTone): View? = when (tone) {
        PillToastTone.SYNCING -> progressView
        PillToastTone.NEUTRAL -> dotView
        PillToastTone.SUCCESS -> acquireIconView(R.drawable.ic_pill_check, COLOR_SUCCESS)
        PillToastTone.WARNING -> acquireIconView(R.drawable.ic_pill_warning, COLOR_WARNING)
        PillToastTone.ERROR -> acquireIconView(R.drawable.ic_pill_error, COLOR_ERROR)
        PillToastTone.OFFLINE -> acquireIconView(R.drawable.ic_pill_plane, COLOR_INK)
    }

    private fun acquireIconView(drawableRes: Int, tintColor: Int): ImageView? {
        val candidate = if (useIconANext) statusIconA else statusIconB
        val fallback = if (useIconANext) statusIconB else statusIconA
        val chosen = if (candidate !== activeIndicatorView) candidate else fallback
        useIconANext = chosen !== statusIconA
        chosen?.apply {
            setImageResource(drawableRes)
            imageTintList = ColorStateList.valueOf(tintColor)
        }
        return chosen
    }

    private fun resetAllIndicatorsHiddenLocked(except: View?) {
        listOf(progressView, statusIconA, statusIconB, dotView).forEach { view ->
            if (view != null && view !== except) {
                view.animate().cancel()
                view.visibility = View.INVISIBLE
                view.alpha = 0f
                view.scaleX = 0.6f
                view.scaleY = 0.6f
            }
        }
    }

    private fun measurePillTargetLocked(
        context: Context,
        message: String,
        maxPillWidth: Int,
        density: Float,
    ): PillMetrics {
        val hasText = message.isNotBlank()
        val padH = if (hasText) dp(density, PILL_PAD_H_DP) else dp(density, PILL_PAD_H_COMPACT_DP)
        val padV = dp(density, PILL_PAD_V_DP)
        val slotSize = dp(density, ICON_SLOT_DP)
        val gap = dp(density, ICON_TEXT_GAP_DP)
        val minHeight = dp(density, PILL_MIN_HEIGHT_DP)
        val maxTextWidth = (maxPillWidth - padH * 2 - slotSize - gap).coerceAtLeast(dp(density, 120f))

        var textWidth = 0
        var textHeight = 0
        if (hasText) {
            val probe = measureLabelView ?: createLabelTextView(context).also { measureLabelView = it }
            probe.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SIZE_SP)
            probe.maxWidth = maxTextWidth
            probe.text = message
            probe.measure(
                View.MeasureSpec.makeMeasureSpec(maxTextWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            textWidth = probe.measuredWidth
            textHeight = probe.measuredHeight
        }

        val contentWidth = slotSize + if (hasText) gap + textWidth else 0
        val pillWidth = (padH * 2 + contentWidth).coerceIn(minHeight, maxPillWidth)
        val pillHeight = (padV * 2 + maxOf(slotSize, textHeight)).coerceAtLeast(minHeight)
        val finalPadH = if (hasText) padH else ((pillWidth - slotSize) / 2).coerceAtLeast(0)

        return PillMetrics(
            pillWidth = pillWidth,
            pillHeight = pillHeight,
            padH = finalPadH,
            padV = padV,
            textWidth = textWidth,
            textHeight = textHeight,
            maxTextWidth = maxTextWidth,
            hasText = hasText,
        )
    }

    private fun animateOutAndRemoveLocked() {
        val card = pillCard ?: return
        if (!isAddedToWindow || isAnimatingOut) return
        val density = activeService?.resources?.displayMetrics?.density ?: 3f
        isAnimatingOut = true
        val gen = ++hideGeneration
        card.animate().cancel()
        card.animate()
            .alpha(0f)
            .translationY(-EXIT_TRANSLATE_DP * density)
            .scaleX(EXIT_SCALE)
            .scaleY(EXIT_SCALE)
            .setDuration(EXIT_DURATION_MS)
            .setInterpolator(exitInterpolator)
            .withEndAction {
                if (isAnimatingOut && hideGeneration == gen) {
                    removeImmediateLocked()
                }
            }
            .start()
    }

    private fun removeImmediateLocked() {
        isAnimatingOut = false
        hideGeneration++
        morphGeneration++
        sizeAnimator?.cancel()
        sizeAnimator = null
        colorAnimator?.cancel()
        colorAnimator = null

        pillCard?.animate()?.cancel()
        progressView?.animate()?.cancel()
        statusIconA?.animate()?.cancel()
        statusIconB?.animate()?.cancel()
        dotView?.animate()?.cancel()
        activeLabelView?.animate()?.cancel()
        inactiveLabelView?.animate()?.cancel()

        val host = rootHost
        if (host != null && isAddedToWindow) {
            runCatching { windowManager?.removeViewImmediate(host) }
        }
        isAddedToWindow = false
        currentTone = null
        currentMessage = ""
        currentHasText = false
        currentTextWidth = 0
        currentTextHeight = 0
        currentPadH = 0
        lastDisplayWidthPx = 0
        lastTopOffsetPx = -1
        clearViewReferencesLocked()
    }

    private fun clearViewReferencesLocked() {
        rootHost = null
        pillCard = null
        pillBackground = null
        contentRow = null
        iconSlot = null
        progressView = null
        statusIconA = null
        statusIconB = null
        dotView = null
        activeIndicatorView = null
        labelSlot = null
        activeLabelView = null
        inactiveLabelView = null
        measureLabelView = null
    }

    private fun cancelDeferredEventLocked() {
        deferredRunnable?.let { mainHandler.removeCallbacks(it) }
        deferredRunnable = null
        deferredEvent = null
    }

    private fun getDisplayWidthPx(context: Context, wm: WindowManager): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.width()
        } else {
            context.resources.displayMetrics.widthPixels
        }

    private fun computeTopOffsetPx(context: Context, wm: WindowManager, density: Float): Int {
        val safeTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout(),
                )
                .top
        } else {
            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            val statusBarPx = if (resId > 0) {
                context.resources.getDimensionPixelSize(resId)
            } else {
                dp(density, 24f)
            }
            val cutoutTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                wm.defaultDisplay?.cutout?.safeInsetTop ?: 0
            } else {
                0
            }
            maxOf(statusBarPx, cutoutTop)
        }

        val desiredGap = dp(density, TOP_SAFE_GAP_DP)
        val shadowTopPad = dp(density, HOST_SHADOW_TOP_PAD_DP)
        return (safeTop + desiredGap - shadowTopPad).coerceAtLeast(0)
    }

    private fun computeHostHeightPx(density: Float, scaledDensity: Float): Int {
        val estimatedTwoLineText = (LABEL_TEXT_SIZE_SP * 2.8f * scaledDensity).roundToInt()
        val chrome = dp(density, PILL_PAD_V_DP * 2 + HOST_SHADOW_TOP_PAD_DP + HOST_SHADOW_BOTTOM_PAD_DP)
        return maxOf(dp(density, 120f), estimatedTwoLineText + chrome)
    }

    private fun paletteForTone(tone: PillToastTone): TonePalette = when (tone) {
        PillToastTone.SUCCESS -> TonePalette(COLOR_BG_SUCCESS, COLOR_STROKE_SUCCESS)
        PillToastTone.WARNING -> TonePalette(COLOR_BG_WARNING, COLOR_STROKE_WARNING)
        PillToastTone.ERROR -> TonePalette(COLOR_BG_ERROR, COLOR_STROKE_ERROR)
        PillToastTone.SYNCING, PillToastTone.OFFLINE, PillToastTone.NEUTRAL ->
            TonePalette(COLOR_BG_DEFAULT, COLOR_STROKE_DEFAULT)
    }

    private fun contentDescriptionFor(context: Context, event: PillToastEvent): String {
        if (event.message.isNotBlank()) return event.message
        return when (event.tone) {
            PillToastTone.SYNCING -> context.getString(R.string.pill_status_syncing)
            PillToastTone.SUCCESS -> context.getString(R.string.pill_status_synced)
            PillToastTone.OFFLINE -> context.getString(R.string.pill_status_offline)
            PillToastTone.WARNING -> context.getString(R.string.pill_status_warning)
            PillToastTone.ERROR -> context.getString(R.string.pill_status_error)
            PillToastTone.NEUTRAL -> context.getString(R.string.app_name)
        }
    }

    private fun dp(density: Float, value: Float): Int = (value * density).roundToInt()

    private const val PILL_MIN_HEIGHT_DP = 48f
    private const val PILL_PAD_H_DP = 22f
    private const val PILL_PAD_H_COMPACT_DP = 12f
    private const val PILL_PAD_V_DP = 13f
    private const val ICON_SLOT_DP = 24f
    private const val SPINNER_SIZE_DP = 19f
    private const val ICON_SIZE_DP = 21f
    private const val DOT_SIZE_DP = 10f
    private const val ICON_TEXT_GAP_DP = 12f
    private const val LABEL_TEXT_SIZE_SP = 15f
    private const val PILL_ELEVATION_DP = 14f

    private const val HOST_SIDE_MARGIN_DP = 16f
    private const val HOST_SHADOW_TOP_PAD_DP = 24f
    private const val HOST_SHADOW_BOTTOM_PAD_DP = 26f
    private const val TOP_SAFE_GAP_DP = 10f

    private const val ENTRANCE_TRANSLATE_DP = 22f
    private const val ENTRANCE_SCALE = 0.92f
    private const val EXIT_TRANSLATE_DP = 18f
    private const val EXIT_SCALE = 0.94f
    private const val LABEL_SLIDE_DP = 4f

    private const val ENTRANCE_DURATION_MS = 280L
    private const val RESUME_DURATION_MS = 200L
    private const val EXIT_DURATION_MS = 220L
    private const val SIZE_MORPH_DURATION_MS = 280L
    private const val COLOR_MORPH_DURATION_MS = 260L
    private const val ICON_OUT_DURATION_MS = 140L
    private const val ICON_IN_DELAY_MS = 40L
    private const val ICON_IN_DURATION_MS = 230L
    private const val LABEL_OUT_DURATION_MS = 130L
    private const val LABEL_IN_DELAY_MS = 45L
    private const val LABEL_IN_DURATION_MS = 210L
    private const val MIN_SYNCING_DWELL_MS = 300L

    private const val COLOR_BG_DEFAULT = 0xFFFAFAFA.toInt()
    private const val COLOR_STROKE_DEFAULT = 0xFFD4D4D8.toInt()
    private const val COLOR_BG_SUCCESS = 0xFFF3FDF6.toInt()
    private const val COLOR_STROKE_SUCCESS = 0xFF86EFAC.toInt()
    private const val COLOR_BG_WARNING = 0xFFFFFBEB.toInt()
    private const val COLOR_STROKE_WARNING = 0xFFFCD34D.toInt()
    private const val COLOR_BG_ERROR = 0xFFFEF2F2.toInt()
    private const val COLOR_STROKE_ERROR = 0xFFFCA5A5.toInt()

    private const val COLOR_INK = 0xFF09090B.toInt()
    private const val COLOR_PURPLE = 0xFF5227FF.toInt()
    private const val COLOR_SUCCESS = 0xFF16A34A.toInt()
    private const val COLOR_WARNING = 0xFFD97706.toInt()
    private const val COLOR_ERROR = 0xFFDC2626.toInt()
    private const val COLOR_NEUTRAL_DOT = 0xFF52525B.toInt()
}
