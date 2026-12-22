package com.knj.keyweave.runtime

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.knj.keyweave.BuildConfig
import com.knj.keyweave.model.PockRefLinkSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal class PockRefLink(private val context: Context, private val onClosed: () -> Unit) {
    val routing = PockRefRouting()
    private val handler = Handler(Looper.getMainLooper())
    private var connection: ServiceConnection? = null
    private var remote: Messenger? = null
    private var session = 0
    private var highlighted = false
    private var sequence = 0
    private val pending = mutableMapOf<Int, CompletableDeferred<String>>()
    private val refresh = Runnable { updateHighlight() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = bind()
    }

    fun configure(settings: PockRefLinkSettings) {
        if (routing.settings == settings) return
        if (routing.settings.enabled) {
            context.unregisterReceiver(receiver)
            disconnect()
        }
        routing.configure(settings)
        if (settings.enabled) {
            ContextCompat.registerReceiver(context, receiver, IntentFilter("com.knj.keyweave.POCKREF_AVAILABLE"),
                ContextCompat.RECEIVER_EXPORTED)
            bind()
        }
    }

    private fun bind() {
        if (!routing.settings.enabled || connection != null) return
        val pm = context.packageManager
        val uid = try {
            pm.getPackageUid(POCKREF_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return
        }
        val debugPeer = BuildConfig.DEBUG && pm.checkSignatures(context.packageName, POCKREF_PACKAGE) == PackageManager.SIGNATURE_MATCH
        if (!debugPeer && !pm.hasSigningCertificate(POCKREF_PACKAGE, certificate, PackageManager.CERT_INPUT_SHA256)) return
        val listener = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (connection !== this) return
                remote = Messenger(service)
                val reply = Messenger(Handler(Looper.getMainLooper()) { msg ->
                    if (connection === this && msg.sendingUid == uid) receive(msg)
                    true
                })
                send(Message.obtain(null, 1).apply { replyTo = reply })
            }
            override fun onServiceDisconnected(name: ComponentName) {
                if (connection === this) disconnect()
            }
            override fun onBindingDied(name: ComponentName) {
                if (connection === this) disconnect()
            }
            override fun onNullBinding(name: ComponentName) {
                if (connection === this) disconnect()
            }
        }
        val intent = Intent().setClassName(POCKREF_PACKAGE, "$POCKREF_PACKAGE.KeyWeaveBridgeService")
        connection = listener
        val bound = runCatching { context.bindService(intent, listener, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) disconnect()
    }

    private fun disconnect() {
        val previous = connection
        connection = null
        remote = null
        previous?.let { runCatching { context.unbindService(it) } }
        handler.removeCallbacks(refresh)
        highlighted = false
        routing.event(0, "close", SystemClock.uptimeMillis())
        if (session != 0) {
            session = 0
            onClosed()
        }
        pending.values.toList().forEach { it.complete("PockRef 已断开") }
    }

    private fun receive(msg: Message) {
        when (msg.what) {
            10 -> {
                val id = msg.data.getInt("session")
                val event = msg.data.getString("event") ?: return
                if (id == 0) return disconnect()
                if (session != 0 && id != session) onClosed()
                session = id
                val lastTouchInside = if (msg.data.containsKey("lastTouchInside")) {
                    msg.data.getBoolean("lastTouchInside")
                } else null
                routing.event(id, event, SystemClock.uptimeMillis(), lastTouchInside)
                updateHighlight()
            }
            11 -> pending[msg.arg1]?.complete(
                if (msg.arg2 == 1) EXECUTED else "PockRef · ${failureMessage(msg.data.getString("reason"))}"
            )
        }
    }

    private fun failureMessage(reason: String?) = when (reason) {
        "requires_main_window" -> "请在主窗口执行此操作"
        "restricted" -> "当前画布状态限制了此操作"
        "nothing_to_undo" -> "没有可撤销的操作"
        "nothing_to_redo" -> "没有可重做的操作"
        "no_images" -> "没有可用的图片"
        "invalid_group" -> "当前选择无法执行此分组操作"
        "select_one_image" -> "请选择一张图片"
        "select_multiple" -> "请至少选择两张图片"
        "no_selection" -> "请先选择对象"
        "locked" -> "所选图片已锁定"
        "unknown_action", "unsupported_action" -> "当前版本不支持此操作"
        else -> "当前无法执行此操作"
    }

    fun updateHighlight() {
        if (session == 0) return
        val now = SystemClock.uptimeMillis()
        val active = routing.highlighted(now)
        if (active != highlighted) {
            highlighted = active
            if (!send(Message.obtain(null, 3, if (active) 1 else 0, 0))) return
        }
        handler.removeCallbacks(refresh)
        val at = routing.nextChange(now)
        if (at != Long.MAX_VALUE) handler.postAtTime(refresh, at)
    }

    private fun send(message: Message): Boolean = try {
        remote?.send(message) != null
    } catch (_: android.os.RemoteException) {
        disconnect()
        false
    }

    suspend fun execute(id: Int, action: String): String {
        if (id == 0 || id != session) return "PockRef 悬浮窗已关闭"
        val request = ++sequence
        val result = CompletableDeferred<String>()
        pending[request] = result
        return try {
            val message = Message.obtain(null, 2, request, 0).apply {
                data.putInt("session", id)
                data.putString("action", action)
            }
            if (!send(message)) return "PockRef 已断开"
            withTimeoutOrNull(1000) { result.await() } ?: "PockRef 响应超时"
        } finally {
            pending.remove(request)
        }
    }

    companion object {
        const val EXECUTED = "PockRef 已执行"
        private val certificate = "3e1a63d51efacd354e8cb779837f96d5f9f0aa19380698d8fdd2f9ce3a547f69".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
