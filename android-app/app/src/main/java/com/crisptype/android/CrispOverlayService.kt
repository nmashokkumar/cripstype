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
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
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
 * and toggles visibility reactively when the soft keyboard is visible in non-banking/non-password apps.
 */
class CrispOverlayService : LifecycleService() {

    private lateinit var windowManager: WindowManager
    private lateinit var settings: SettingsStore
    private lateinit var engine: DictationEngine
    private var overlayView: ComposeView? = null
    private var overlayLayoutParams: WindowManager.LayoutParams? = null
    private val viewTreeOwner = OverlayViewTreeOwner()

    override fun onCreate() {
        super.onCreate()
        viewTreeOwner.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settings = SettingsStore(applicationContext)
        CrispStateCoordinator.setOverlayEnabled(settings.overlayEnabled)

        engine = DictationEngine(settings, lifecycleScope) { done ->
            HistoryStore.get(applicationContext).recordDictation(done)
            lifecycleScope.launch {
                val inserted = CrispStateCoordinator.insertIntoActiveField(done.result.formattedText)
                if (!inserted) {
                    val clip = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    clip?.setPrimaryClip(
                        android.content.ClipData.newPlainText("CrispType", done.result.formattedText)
                    )
                }
                delay(1100L)
                engine.resetToIdle()
            }
        }

        ensureNotificationChannel()
        startOverlayForeground()
        attachOverlayOnce()
        observeVisibilityAndEngine()
    }

    private fun startOverlayForeground() {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val fgsType = if (hasMic) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        runCatching {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("CrispType ready"),
                fgsType,
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startOverlayForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    override fun onDestroy() {
        overlayView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        overlayView = null
        viewTreeOwner.onDestroy()
        super.onDestroy()
    }

    private fun attachOverlayOnce() {
        if (overlayView != null || !Settings.canDrawOverlays(this)) return

        val metrics = resources.displayMetrics
        val defaultX = metrics.widthPixels - (metrics.density * 72).roundToInt()
        val defaultY = (metrics.heightPixels * 0.44f).roundToInt()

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
                            engine.start(vis.activePackage)
                        }
                    },
                    onCancel = { engine.cancel() },
                    onStopAndSend = { engine.stop() },
                    onDrag = { dx, dy ->
                        val p = this@CrispOverlayService.overlayLayoutParams ?: return@CrispFloatingControl
                        p.x += dx.roundToInt()
                        p.y += dy.roundToInt()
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

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, CrispOverlayService::class.java)
            context.startForegroundService(intent)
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
    val dragModifier = Modifier.pointerInput(Unit) {
        detectDragGestures { change, dragAmount ->
            change.consume()
            onDrag(dragAmount.x, dragAmount.y)
        }
    }

    when (uiState) {
        is DictationUiState.Idle -> {
            // Compact rounded-square CrispType icon trigger (no app name text on the trigger)
            Box(
                modifier = dragModifier
                    .shadow(6.dp, RoundedCornerShape(14.dp))
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF5191917))
                    .border(1.2.dp, Color(0x66FFFFFF), RoundedCornerShape(14.dp))
                    .clickable { onStart() },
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
            // Active recording bar: [X Cancel] [live waveform pill] [✓ Send]
            Row(
                modifier = dragModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .shadow(5.dp, CircleShape)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xF2FAFAF8))
                        .border(1.dp, Color(0xFFE8E6E0), CircleShape)
                        .clickable { onCancel() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        tint = Color(0xFF1C1C1C),
                        modifier = Modifier.size(18.dp),
                    )
                }

                Row(
                    modifier = Modifier
                        .shadow(6.dp, RoundedCornerShape(999.dp))
                        .height(40.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xF5191917))
                        .border(1.2.dp, Color(0xCCFFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    bars.forEach { level ->
                        val h by animateFloatAsState(targetValue = 5f + level * 18f, label = "bar")
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(h.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .shadow(5.dp, CircleShape)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF7C4DDB))
                        .clickable { onStopAndSend() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Finish and insert",
                        tint = Color.White,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }

        is DictationUiState.Transcribing -> {
            Row(
                modifier = dragModifier
                    .shadow(6.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xF5191917))
                    .border(1.2.dp, Color(0xFF9B74F2), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = Color(0xFF9B74F2),
                )
                Text(
                    text = "Polishing…",
                    color = Color(0xFFF2F1EC),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        is DictationUiState.Done -> {
            Row(
                modifier = dragModifier
                    .shadow(6.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF132A1B))
                    .border(1.2.dp, Color(0xFF34D399), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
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
                    .shadow(6.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF3B1214))
                    .border(1.2.dp, Color(0xFFF87171), RoundedCornerShape(999.dp))
                    .clickable { onStart() }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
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
