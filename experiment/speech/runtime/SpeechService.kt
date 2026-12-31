package id.surya.smartteleprompter.speech

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException

// Separate component identities keep a late bind from reusing the other language's engine.
class IndonesianSpeechService : SpeechService()

open class SpeechService : Service() {
    private val worker = HandlerThread("Sherpa").apply { start() }
    private var engine: SherpaEngine? = null
    private var readyNanos = 0L
    private val handler = Handler(worker.looper) { request ->
        val reply = request.replyTo ?: return@Handler true
        val result = Message.obtain(null, ACK, request.arg1, 0)
        try {
            val recognizer = checkNotNull(engine)
            val hypothesis = when (request.what) {
                PREPARE -> null
                AUDIO -> with(request.data) {
                    recognizer.accept(Packet(request.arg1, getInt("rate"), getInt("channels"),
                        getBoolean("reset"), checkNotNull(getByteArray("pcm")), end = getBoolean("end")))
                }
                else -> error("Unknown speech request")
            }
            if (hypothesis != null) result.data = Bundle().apply {
                putString("text", hypothesis.text)
                putBoolean("final", hypothesis.final)
            }
            if (request.arg1 == 1) result.data.putLong("ready", readyNanos)
        } catch (_: Exception) {
            result.what = FAILED
        } catch (_: LinkageError) {
            result.what = FAILED
        }
        try {
            reply.send(result)
        } catch (_: RemoteException) {
            // Recorder has already exited.
        }
        true
    }

    override fun onBind(intent: Intent): IBinder {
        // Initialization and packets share the same serial worker.
        handler.post {
            engine = try {
                val indonesian = this is IndonesianSpeechService
                val directory = if (indonesian) filesDir.resolve("id") else filesDir
                check(directory.isDirectory || directory.mkdirs())
                SherpaEngine(directory, indonesian) { assets.open(if (indonesian) "id/$it" else it) }.also {
                    try {
                        it.warmUp()
                        readyNanos = System.nanoTime()
                    } catch (failure: Throwable) {
                        it.release()
                        throw failure
                    }
                }
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
        }
        return Messenger(handler).binder
    }

    override fun onDestroy() {
        handler.post { engine?.release() }
        worker.quitSafely()
        super.onDestroy()
    }
}
