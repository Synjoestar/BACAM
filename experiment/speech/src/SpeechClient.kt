package id.surya.smartteleprompter.speech

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import id.surya.smartteleprompter.audio.AudioTap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val AUDIO = 1
internal const val ACK = 2
internal const val FAILED = 3
internal const val PREPARE = 4

internal interface AudioSource {
    val stream: SpeechStream
    fun current(): AudioTap?
    fun prepare() {}
    fun sent() {}
    fun ending() = false
    fun accepted(hypothesis: SpeechEvent?, end: Boolean)
    fun rejected() {}
}

// The recorder owns this connection. Only its background consumer waits for IPC.
internal class SpeechClient(
    private val app: Application, private val source: AudioSource, val indonesian: Boolean = false,
    private val onPrepared: (() -> Unit)? = null
) : ServiceConnection {
    private data class Response(val id: Int, val success: Boolean, val hypothesis: Hypothesis?)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val responses = ArrayBlockingQueue<Response>(1)
    private var bindStart = 0L
    @Volatile private var firstSend = 0L
    // The consumer waits for ACKs, and the UI may be rendering a mode change.
    private val replyThread = HandlerThread("SpeechReplies").apply { start() }
    private val replies = Messenger(Handler(replyThread.looper) {
        if (it.arg1 == 1 && it.what == ACK) {
            val received = System.nanoTime()
            val sent = firstSend
            val ready = it.data.getLong("ready")
            Log.i("SpeechProbe", "workerReadyMs=${(ready - bindStart) / 1000000} " +
                "firstRoundTripMs=${(received - sent) / 1000000} " +
                "afterReadyMs=${(received - maxOf(ready, sent)) / 1000000}")
        }
        responses.offer(Response(it.arg1, it.what == ACK, it.data.getString("text")?.let { text ->
            Hypothesis(text, it.data.getBoolean("final"))
        }))
        true
    })
    private val bindTimeout = Runnable { stop("unavailable") }
    private val drainTimeout = Runnable { stop("unavailable") }
    @Volatile var closed = false
        private set
    private var bound = false
    private var afterStop: (() -> Unit)? = null

    // Main thread only. A new take can cancel this bounded wait immediately.
    fun awaitDrain(done: () -> Unit) {
        if (closed) return done()
        afterStop = done
        main.postDelayed(drainTimeout, 3000)
    }

    private var pending: IBinder? = null
    private var active = false
    private val expire = Runnable { stop("idle") }

    fun start(preload: Boolean = false) {
        active = !preload
        bindStart = System.nanoTime()
        if (preload) main.postDelayed(expire, 60000)
        try {
            val service = if (indonesian) "IndonesianSpeechService" else "SpeechService"
            val intent = Intent().setClassName(app, "id.surya.smartteleprompter.speech.$service")
            bound = app.bindService(intent, this, Application.BIND_AUTO_CREATE)
        } catch (_: RuntimeException) {
            bound = false
        }
        if (bound) main.postDelayed(bindTimeout, 15000) else stop("unavailable")
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (closed) return
        main.removeCallbacks(bindTimeout)
        if (!active) pending = binder else consume(binder)
    }

    fun activate() {
        main.removeCallbacks(expire)
        active = true
        pending?.let { consume(it) }
        pending = null
    }

    private fun consume(binder: IBinder) {
        worker.execute {
            val outcome = try {
                runStream(Messenger(binder))
            } catch (_: Exception) {
                "unavailable"
            }
            main.post { stop(outcome) }
        }
    }

    private fun runStream(remote: Messenger): String {
        // Only word practice waits for the model before opening its microphone.
        if (onPrepared != null) {
            remote.send(Message.obtain(null, PREPARE, 0, 0).apply { replyTo = replies })
            val result = responses.poll(15, TimeUnit.SECONDS)
            if (closed) return "stopped"
            check(result != null && result.success && result.id == 0)
            onPrepared()
        }
        val delivery = source.stream
        while (!closed) {
            source.prepare()
            val ending = source.ending()
            val packet = source.current()?.let { delivery.poll(it, ending) }
            if (packet == null) {
                if (ending) return "no current stream"
                Thread.sleep(10)
                continue
            }
            val request = Message.obtain(null, AUDIO, packet.id, 0).apply {
                replyTo = replies
                data = Bundle().apply {
                    putInt("rate", packet.rate)
                    putInt("channels", packet.channels)
                    putBoolean("end", packet.end)
                    putBoolean("reset", packet.reset)
                    putByteArray("pcm", packet.bytes)
                }
            }
            if (packet.id == 1) firstSend = System.nanoTime()
            remote.send(request)
            source.sent()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            var result = responses.poll(10, TimeUnit.MILLISECONDS)
            while (result == null) {
                check(System.nanoTime() - deadline < 0)
                val tap = source.current()
                if (tap != null && tap.queue.queuedSlots >= 10) delivery.prefetch(tap)
                result = responses.poll(10, TimeUnit.MILLISECONDS)
            }
            if (closed) return "stopped"
            check(result.success && result.id == packet.id)
            val accepted = delivery.receive(packet, source.current(), result.hypothesis, System.nanoTime()) {
                source.accepted(it, packet.end)
            }
            if (!accepted) {
                source.rejected()
                if (packet.end) return "invalidated"
                continue
            }
            if (packet.end) return "drained"
        }
        return "stopped"
    }

    override fun onServiceDisconnected(name: ComponentName) = stop("unavailable")

    fun stop(status: String = "stopped") {
        if (closed) return
        closed = true
        pending = null
        main.removeCallbacks(expire)
        main.removeCallbacks(bindTimeout)
        main.removeCallbacks(drainTimeout)
        worker.shutdownNow()
        replyThread.quit()
        if (bound) app.unbindService(this)
        if (status == "unavailable" && active) (app as? ReaderApplication)?.unavailable()
        Log.i("SpeechProbe", status)
        val done = afterStop
        afterStop = null
        done?.invoke()
    }
}
