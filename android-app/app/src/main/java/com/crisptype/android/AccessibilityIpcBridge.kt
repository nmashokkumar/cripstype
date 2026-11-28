package com.crisptype.android

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val MSG_REGISTER_CLIENT = 1
private const val MSG_UNREGISTER_CLIENT = 2
private const val MSG_REQUEST_INSERT = 3
private const val MSG_SET_OVERLAY_PREF = 4

private const val MSG_CONNECTION_CHANGED = 101
private const val MSG_FOCUS_CHANGED = 102
private const val MSG_INSERT_RESULT = 103
private const val MSG_DIAGNOSTIC = 104

private const val KEY_CONNECTED = "connected"
private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
private const val KEY_REQUEST_ID = "request_id"
private const val KEY_TEXT = "text"
private const val KEY_SUCCESS = "success"
private const val KEY_DIAG_KIND = "diag_kind"
private const val KEY_DIAG_MESSAGE = "diag_message"
private const val KEY_DIAG_ERROR = "diag_error"

private const val A11Y_PREFS_NAME = "crisptype_a11y_state"
private const val A11Y_KEY_OVERLAY_ENABLED = "overlay_enabled"

/**
 * Process-local state holder inside the isolated `:accessibility` process.
 * Allows [CrispAccessibilityService] (bound by system_server) and [AccessibilityBridgeService]
 * (bound by the main process) to exchange events cleanly without sharing MutableSharedPreferences.
 */
internal object AccessibilityProcessRuntime {
    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var latestFocus: FocusSnapshot = FocusSnapshot()
        private set

    @Volatile
    var activeInserter: TextInserter? = null

    private val clients = CopyOnWriteArraySet<Messenger>()

    fun registerClient(client: Messenger) {
        clients.add(client)
        sendToClient(
            client,
            MSG_CONNECTION_CHANGED,
            Bundle().apply { putBoolean(KEY_CONNECTED, isConnected) },
        )
        sendToClient(client, MSG_FOCUS_CHANGED, latestFocus.toBundle())
    }

    fun unregisterClient(client: Messenger) {
        clients.remove(client)
    }

    fun hasActiveClient(): Boolean = clients.isNotEmpty()

    fun setConnectionState(connected: Boolean) {
        isConnected = connected
        if (!connected) {
            latestFocus = FocusSnapshot(
                inputFocused = false,
                keyboardVisible = false,
                isPasswordField = false,
                isRestrictedBankingApp = false,
            )
        }
        broadcast(MSG_CONNECTION_CHANGED, Bundle().apply { putBoolean(KEY_CONNECTED, connected) })
    }

    fun publishFocus(snapshot: FocusSnapshot) {
        latestFocus = FocusSnapshot(
            inputFocused = snapshot.inputFocused ?: latestFocus.inputFocused,
            keyboardVisible = snapshot.keyboardVisible ?: latestFocus.keyboardVisible,
            activePackage = snapshot.activePackage ?: latestFocus.activePackage,
            isPasswordField = snapshot.isPasswordField ?: latestFocus.isPasswordField,
            isRestrictedBankingApp = snapshot.isRestrictedBankingApp ?: latestFocus.isRestrictedBankingApp,
        )
        broadcast(MSG_FOCUS_CHANGED, snapshot.toBundle())
    }

    fun emitDiagnostic(kind: String, message: String, isError: Boolean = false) {
        broadcast(
            MSG_DIAGNOSTIC,
            Bundle().apply {
                putString(KEY_DIAG_KIND, kind)
                putString(KEY_DIAG_MESSAGE, message)
                putBoolean(KEY_DIAG_ERROR, isError)
            },
        )
    }

    fun saveOverlayEnabledInA11yProcess(context: Context, enabled: Boolean) {
        context.getSharedPreferences(A11Y_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(A11Y_KEY_OVERLAY_ENABLED, enabled)
            .apply()
    }

    fun isOverlayEnabledInA11yProcess(context: Context): Boolean =
        context.getSharedPreferences(A11Y_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(A11Y_KEY_OVERLAY_ENABLED, true)

    internal fun sendToClient(client: Messenger, what: Int, data: Bundle) {
        val msg = Message.obtain(null, what).apply { this.data = data }
        try {
            client.send(msg)
        } catch (_: RemoteException) {
            clients.remove(client)
        }
    }

    private fun broadcast(what: Int, data: Bundle) {
        if (clients.isEmpty()) return
        for (client in clients) {
            sendToClient(client, what, Bundle(data))
        }
    }
}

/**
 * Bound IPC service running inside the isolated `:accessibility` process so the main UI/overlay
 * process can receive live keyboard/app updates and invoke verified direct text insertion.
 */
class AccessibilityBridgeService : Service() {

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                MSG_REGISTER_CLIENT -> {
                    msg.replyTo?.let { AccessibilityProcessRuntime.registerClient(it) }
                }
                MSG_UNREGISTER_CLIENT -> {
                    msg.replyTo?.let { AccessibilityProcessRuntime.unregisterClient(it) }
                }
                MSG_SET_OVERLAY_PREF -> {
                    val enabled = msg.data.getBoolean(KEY_OVERLAY_ENABLED, true)
                    AccessibilityProcessRuntime.saveOverlayEnabledInA11yProcess(applicationContext, enabled)
                }
                MSG_REQUEST_INSERT -> {
                    val requestId = msg.data.getLong(KEY_REQUEST_ID, -1L)
                    val text = msg.data.getString(KEY_TEXT).orEmpty()
                    val replyTo = msg.replyTo
                    bridgeScope.launch {
                        val ok = runCatching {
                            AccessibilityProcessRuntime.activeInserter?.insertText(text) == true
                        }.getOrDefault(false)
                        if (replyTo != null && requestId >= 0L) {
                            AccessibilityProcessRuntime.sendToClient(
                                replyTo,
                                MSG_INSERT_RESULT,
                                Bundle().apply {
                                    putLong(KEY_REQUEST_ID, requestId)
                                    putBoolean(KEY_SUCCESS, ok)
                                },
                            )
                        }
                    }
                }
                else -> super.handleMessage(msg)
            }
        }
    }

    private val serviceMessenger = Messenger(incomingHandler)

    override fun onBind(intent: Intent?): IBinder = serviceMessenger.binder

    override fun onDestroy() {
        bridgeScope.cancel()
        super.onDestroy()
    }
}

/**
 * Process-safe IPC client kept in the `main` process by [CrispStateCoordinator].
 */
internal class AccessibilityBridgeClient(
    private val onConnectionChanged: (Boolean) -> Unit,
    private val onFocusChanged: (FocusSnapshot) -> Unit,
    private val onDiagnostic: (String, String, Boolean) -> Unit,
) {
    private var appContext: Context? = null
    @Volatile
    private var remoteMessenger: Messenger? = null
    private val bindingInProgress = AtomicBoolean(false)
    private val requestSeq = AtomicLong(1L)
    private val pendingInserts = ConcurrentHashMap<Long, CompletableDeferred<Boolean>>()
    private val pendingConnectWaiters = CopyOnWriteArraySet<CompletableDeferred<Boolean>>()

    private val clientHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                MSG_CONNECTION_CHANGED -> {
                    onConnectionChanged(msg.data.getBoolean(KEY_CONNECTED, false))
                }
                MSG_FOCUS_CHANGED -> {
                    onFocusChanged(FocusSnapshot.fromBundle(msg.data))
                }
                MSG_DIAGNOSTIC -> {
                    val kind = msg.data.getString(KEY_DIAG_KIND, "INSERT")
                    val message = msg.data.getString(KEY_DIAG_MESSAGE, "")
                    val isError = msg.data.getBoolean(KEY_DIAG_ERROR, false)
                    if (message.isNotEmpty()) {
                        onDiagnostic(kind, message, isError)
                    }
                }
                MSG_INSERT_RESULT -> {
                    val id = msg.data.getLong(KEY_REQUEST_ID, -1L)
                    val ok = msg.data.getBoolean(KEY_SUCCESS, false)
                    pendingInserts.remove(id)?.complete(ok)
                }
                else -> super.handleMessage(msg)
            }
        }
    }

    private val clientMessenger = Messenger(clientHandler)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            bindingInProgress.set(false)
            val remote = Messenger(service)
            remoteMessenger = remote
            sendRegister(remote)
            appContext?.let { ctx ->
                syncOverlayPreference(SettingsStore(ctx).overlayEnabled)
            }
            for (waiter in pendingConnectWaiters) {
                waiter.complete(true)
            }
            pendingConnectWaiters.clear()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteMessenger = null
            bindingInProgress.set(false)
            failAllPending()
            appContext?.let { ensureBound(it) }
        }

        override fun onBindingDied(name: ComponentName?) {
            remoteMessenger = null
            bindingInProgress.set(false)
            failAllPending()
            appContext?.let { ensureBound(it) }
        }
    }

    fun ensureBound(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (remoteMessenger != null || !bindingInProgress.compareAndSet(false, true)) return
        val intent = Intent(ctx, AccessibilityBridgeService::class.java)
        val ok = runCatching {
            ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!ok) {
            bindingInProgress.set(false)
        }
    }

    fun syncOverlayPreference(enabled: Boolean) {
        val remote = remoteMessenger ?: return
        val msg = Message.obtain(null, MSG_SET_OVERLAY_PREF).apply {
            data = Bundle().apply { putBoolean(KEY_OVERLAY_ENABLED, enabled) }
        }
        runCatching { remote.send(msg) }
    }

    suspend fun insertText(text: String): Boolean {
        val ctx = appContext
        var remote = remoteMessenger
        if (remote == null && ctx != null) {
            val waiter = CompletableDeferred<Boolean>()
            pendingConnectWaiters.add(waiter)
            ensureBound(ctx)
            withTimeoutOrNull(1200L) { waiter.await() }
            pendingConnectWaiters.remove(waiter)
            remote = remoteMessenger
        }
        if (remote == null) return false

        val reqId = requestSeq.getAndIncrement()
        val deferred = CompletableDeferred<Boolean>()
        pendingInserts[reqId] = deferred
        val msg = Message.obtain(null, MSG_REQUEST_INSERT).apply {
            replyTo = clientMessenger
            data = Bundle().apply {
                putLong(KEY_REQUEST_ID, reqId)
                putString(KEY_TEXT, text)
            }
        }
        val sent = runCatching { remote.send(msg) }.isSuccess
        if (!sent) {
            pendingInserts.remove(reqId)
            remoteMessenger = null
            ctx?.let { ensureBound(it) }
            delay(50L)
            return false
        }
        return withTimeoutOrNull(4500L) { deferred.await() } ?: run {
            pendingInserts.remove(reqId)
            false
        }
    }

    private fun sendRegister(remote: Messenger) {
        val msg = Message.obtain(null, MSG_REGISTER_CLIENT).apply {
            replyTo = clientMessenger
        }
        runCatching { remote.send(msg) }
    }

    private fun failAllPending() {
        for ((_, def) in pendingInserts) {
            def.complete(false)
        }
        pendingInserts.clear()
    }
}
