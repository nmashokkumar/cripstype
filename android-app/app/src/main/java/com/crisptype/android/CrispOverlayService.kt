package com.crisptype.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.IBinder
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Persistent foreground host that pre-attaches a single ComposeView overlay once via WindowManager
 * with explicit shadow padding so shadows and rounded pill edges render cleanly at full clarity.
 */
class CrispOverlayService : LifecycleService() {

    private lateinit var windowManager: WindowManager
    private lateinit var settings: SettingsStore
    private lateinit var engine: SpeechCaptureController
    private var overlayView: ComposeView? = null
    private var overlayLayoutParams: WindowManager.LayoutParams? = null
    private var warningBannerView: ComposeView? = null
    private val viewTreeOwner = OverlayViewTreeOwner()

    private fun triggerHaptic(heavy: Boolean = false) {
        runCatching {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager ?: return
            val effect = VibrationEffect.createPredefined(
                if (heavy) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_CLICK
            )
            vm.defaultVibrator.vibrate(effect)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        viewTreeOwner.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settings = SettingsStore(applicationContext)
        CrispStateCoordinator.ensureBridgeBound(applicationContext)
        CrispStateCoordinator.setOverlayEnabled(settings.overlayEnabled)
        OverlayRecoveryJobService.schedulePeriodic(applicationContext)

        engine = DictationEngine(
            settings = settings,
            scope = lifecycleScope,
            isNetworkAvailable = { BackgroundPersistenceHelper.isNetworkAvailable(applicationContext) },
            onSessionEvent = { event ->
                when (event) {
                    SessionTimerEvent.WARNING_4_MIN -> triggerHaptic(heavy = false)
                    SessionTimerEvent.CUTOFF_5_MIN -> {
                        triggerHaptic(heavy = true)
                        lifecycleScope.launch {
                            Toast.makeText(
                                applicationContext,
                                "Session ended · 5-minute limit reached",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            },
        ) { done ->
            HistoryStore.get(applicationContext).recordDictation(done)
            lifecycleScope.launch {
                val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                if (settings.pasteMode == SettingsStore.PASTE_MODE_CLIPBOARD) {
                    clip?.setPrimaryClip(
                        android.content.ClipData.newPlainText("CrispType", done.result.formattedText)
                    )
                    DiagnosticsLog.record("PASTE", "Copied to clipboard (clipboard mode)")
                } else {
                    val inserted = CrispStateCoordinator.insertIntoActiveField(done.result.formattedText)
                    if (!inserted) {
                        clip?.setPrimaryClip(
                            android.content.ClipData.newPlainText("CrispType", done.result.formattedText)
                        )
                    }
                }
                delay(1100L)
                engine.resetToIdle()
            }
        }

        ensureNotificationChannel()
        startOverlayForeground(allowMic = false)
        if (!settings.overlayEnabled || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        attachOverlayOnce()
        observeVisibilityAndEngine()
    }

    private fun startOverlayForeground(allowMic: Boolean) {
        val hasMic = allowMic && ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val preferredType = if (hasMic) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        val ok = runCatching {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("CrispType ready"),
                preferredType,
            )
        }.isSuccess
        if (!ok && preferredType != ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) {
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification("CrispType ready"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val allowMic = intent?.getBooleanExtra(EXTRA_ALLOW_MIC_FGS, true) ?: true
        startOverlayForeground(allowMic = allowMic)
        if (!settings.overlayEnabled || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        CrispStateCoordinator.ensureBridgeBound(applicationContext)
        attachOverlayOnce()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val shouldPersist = settings.overlayEnabled &&
            Settings.canDrawOverlays(applicationContext) &&
            BackgroundPersistenceHelper.isAccessibilityServiceEnabled(applicationContext)
        if (shouldPersist) {
            OverlayRecoveryJobService.scheduleImmediateRespawn(applicationContext)
        }
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    override fun onDestroy() {
        isServiceRunning = false
        overlayView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        overlayView = null
        warningBannerView?.let { w ->
            runCatching { windowManager.removeView(w) }
        }
        warningBannerView = null
        viewTreeOwner.onDestroy()
        super.onDestroy()
    }

    private fun attachOverlayOnce() {
        if (overlayView != null || !Settings.canDrawOverlays(this)) return

        val metrics = resources.displayMetrics
        val minX = 0
        val maxX = (metrics.widthPixels - (metrics.density * 72).roundToInt()).coerceAtLeast(minX)
        val minY = (metrics.density * 32).roundToInt()
        val maxY = (metrics.heightPixels - (metrics.density * 110).roundToInt()).coerceAtLeast(minY)
        val savedX = settings.overlayX
        val savedY = settings.overlayY
        val defaultX = if (savedX != SettingsStore.UNSET_COORD) {
            savedX.coerceIn(minX, maxX)
        } else {
            maxX
        }
        val defaultY = if (savedY != SettingsStore.UNSET_COORD) {
            savedY.coerceIn(minY, maxY)
        } else {
            (metrics.heightPixels * 0.42f).roundToInt().coerceIn(minY, maxY)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = defaultX
            y = defaultY
        }

        val view = ComposeView(this).apply {
            visibility = View.GONE
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(viewTreeOwner)
            setViewTreeViewModelStoreOwner(viewTreeOwner)
            setViewTreeSavedStateRegistryOwner(viewTreeOwner)
            setContent {
                val uiState by engine.state.collectAsState()
                val bars by engine.waveformBars.collectAsState()
                val vis by CrispStateCoordinator.visibility.collectAsState()
                CrispFloatingControl(
                    uiState = uiState,
                    bars = bars,
                    onStart = {
                        if (ContextCompat.checkSelfPermission(
                                this@CrispOverlayService,
                                Manifest.permission.RECORD_AUDIO,
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            val openApp = Intent(this@CrispOverlayService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(openApp)
                        } else {
                            // Promote to MICROPHONE FGS while overlay UI is actively tapped
                            triggerHaptic(heavy = false)
                            startOverlayForeground(allowMic = true)
                            engine.start(vis.activePackage)
                        }
                    },
                    onCancel = {
                        triggerHaptic(heavy = false)
                        engine.cancel()
                    },
                    onStopAndSend = {
                        triggerHaptic(heavy = true)
                        engine.stop()
                    },
                    onDrag = { dx, dy ->
                        val p = this@CrispOverlayService.overlayLayoutParams ?: return@CrispFloatingControl
                        val dm = resources.displayMetrics
                        val boundMaxX = (dm.widthPixels - (dm.density * 72).roundToInt()).coerceAtLeast(0)
                        val boundMinY = (dm.density * 32).roundToInt()
                        val boundMaxY = (dm.heightPixels - (dm.density * 110).roundToInt()).coerceAtLeast(boundMinY)
                        p.x = (p.x + dx.roundToInt()).coerceIn(0, boundMaxX)
                        p.y = (p.y + dy.roundToInt()).coerceIn(boundMinY, boundMaxY)
                        settings.overlayX = p.x
                        settings.overlayY = p.y
                        overlayView?.let { v ->
                            runCatching { windowManager.updateViewLayout(v, p) }
                        }
                    },
                )
            }
        }

        overlayLayoutParams = params
        overlayView = view
        runCatching { windowManager.addView(view, params) }

        val warnParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (metrics.density * 56).roundToInt()
        }
        val warnView = ComposeView(this).apply {
            visibility = View.GONE
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(viewTreeOwner)
            setViewTreeViewModelStoreOwner(viewTreeOwner)
            setViewTreeSavedStateRegistryOwner(viewTreeOwner)
            setContent {
                val msg by engine.warningMessage.collectAsState()
                if (!msg.isNullOrBlank()) {
                    SessionWarningPill(message = msg!!)
                }
            }
        }
        warningBannerView = warnView
        runCatching { windowManager.addView(warnView, warnParams) }
    }

    private fun observeVisibilityAndEngine() {
        lifecycleScope.launch {
            combine(CrispStateCoordinator.visibility, engine.state) { vis, eng ->
                vis to eng
            }.collectLatest { (vis, eng) ->
                val v = overlayView ?: return@collectLatest
                val p = overlayLayoutParams ?: return@collectLatest

                val keepVisibleForStatus = eng !is DictationUiState.Idle && !vis.isRestrictedBankingApp
                val visibleNow = vis.shouldShowBubble || keepVisibleForStatus

                val targetVis = if (visibleNow) View.VISIBLE else View.GONE
                val desiredFlags = if (visibleNow) {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                } else {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                }

                if (v.visibility != targetVis || p.flags != desiredFlags) {
                    v.visibility = targetVis
                    p.flags = desiredFlags
                    runCatching { windowManager.updateViewLayout(v, p) }
                }

                if (eng is DictationUiState.Error) {
                    delay(2600L)
                    engine.resetToIdle()
                }
            }
        }

        lifecycleScope.launch {
            engine.warningMessage.collectLatest { msg ->
                val w = warningBannerView ?: return@collectLatest
                val target = if (!msg.isNullOrBlank()) View.VISIBLE else View.GONE
                if (w.visibility != target) {
                    w.visibility = target
                }
            }
        }
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "CrispType Dictation Overlay",
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("CrispType")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "crisptype_overlay"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_STOP = "com.crisptype.android.STOP_OVERLAY"
        private const val EXTRA_ALLOW_MIC_FGS = "allow_mic_fgs"

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun start(context: Context, allowMicForeground: Boolean = true) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, CrispOverlayService::class.java).apply {
                putExtra(EXTRA_ALLOW_MIC_FGS, allowMicForeground)
            }
            runCatching { context.startForegroundService(intent) }
        }
    }
}

@Composable
private fun CrispFloatingControl(
    uiState: DictationUiState,
    bars: List<Float>,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onStopAndSend: () -> Unit,
    onDrag: (Float, Float) -> Unit,
) {
    val hostView = LocalView.current
    val surfaceWarm = Color(0xFFF6F1EE)
    val borderWarm = Color(0xFFE3DBD6)
    val glyphInk = Color(0xFF2B2725)
    val accentPlum = Color(0xFF7C4DDB)

    val dragModifier = Modifier
        .padding(10.dp) // Margin inside WRAP_CONTENT window so soft elevation shadows never clip
        .pointerInput(Unit) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                onDrag(dragAmount.x, dragAmount.y)
            }
        }

    when (uiState) {
        is DictationUiState.Idle -> {
            // CrispType branded floating trigger matching CrispType's logo and #7C4DDB accent
            Box(
                modifier = dragModifier
                    .shadow(4.dp, RoundedCornerShape(13.dp), clip = false)
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color(0xFFFFFFFF))
                    .border(1.5.dp, accentPlum.copy(alpha = 0.75f), RoundedCornerShape(13.dp))
                    .clickable {
                        hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onStart()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.crisptype_icon),
                    contentDescription = "CrispType Dictate",
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
        }

        is DictationUiState.Listening -> {
            Row(
                modifier = dragModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .shadow(4.dp, CircleShape, clip = false)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(surfaceWarm)
                        .border(1.dp, borderWarm, CircleShape)
                        .clickable {
                            hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onCancel()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        tint = glyphInk,
                        modifier = Modifier.size(17.dp),
                    )
                }

                Row(
                    modifier = Modifier
                        .shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
                        .width(108.dp)
                        .height(40.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(surfaceWarm)
                        .border(1.dp, borderWarm, RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    bars.forEachIndexed { idx, level ->
                        val targetDp = (3.5f + level * 14f).dp
                        val h by animateDpAsState(
                            targetValue = targetDp,
                            animationSpec = tween(durationMillis = 70),
                            label = "w$idx",
                        )
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(h)
                                .clip(RoundedCornerShape(999.dp))
                                .background(glyphInk),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .shadow(4.dp, CircleShape, clip = false)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(accentPlum)
                        .clickable {
                            hostView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            onStopAndSend()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Finish and insert",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        is DictationUiState.Transcribing -> {
            Row(
                modifier = dragModifier
                    .shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
                    .height(40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(surfaceWarm)
                    .border(1.dp, accentPlum.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = accentPlum,
                )
                Text(
                    text = "Polishing…",
                    color = glyphInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        is DictationUiState.Done -> {
            Row(
                modifier = dragModifier
                    .shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
                    .height(40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF153222))
                    .border(1.dp, Color(0xFF34D399), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Inserted",
                    tint = Color(0xFF34D399),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Inserted",
                    color = Color(0xFF34D399),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        is DictationUiState.Error -> {
            Row(
                modifier = dragModifier
                    .shadow(4.dp, RoundedCornerShape(999.dp), clip = false)
                    .height(40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF3B1214))
                    .border(1.dp, Color(0xFFF87171), RoundedCornerShape(999.dp))
                    .clickable { onStart() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = uiState.message.take(28),
                    color = Color(0xFFFCA5A5),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun SessionWarningPill(message: String) {
    Row(
        modifier = Modifier
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .shadow(8.dp, RoundedCornerShape(24.dp), clip = false)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFFFFFFFF))
            .border(1.dp, Color(0xFFE8E6E0), RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF141414)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(15.dp)) {
                val heights = floatArrayOf(0.45f, 0.90f, 0.65f, 0.95f)
                val barW = size.width / 7f
                val gap = barW
                val radius = CornerRadius(barW / 2f, barW / 2f)
                heights.forEachIndexed { idx, frac ->
                    val h = size.height * frac
                    val x = idx * (barW + gap)
                    val y = (size.height - h) / 2f
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(x, y),
                        size = Size(barW, h),
                        cornerRadius = radius,
                    )
                }
            }
        }
        Text(
            text = message,
            color = Color(0xFF1C1C1C),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 18.sp,
        )
    }
}

private class OverlayViewTreeOwner : SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    fun onCreate() {
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
    }
}
