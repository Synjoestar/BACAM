package id.surya.smartteleprompter.data

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.pdf.PdfRenderer
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

private const val CHANNEL = "id.surya.bacam.Pdf"

private inline fun IBinder.sendPdf(write: Parcel.() -> Unit) {
    val parcel = Parcel.obtain()
    try {
        parcel.writeInterfaceToken(CHANNEL)
        parcel.write()
        check(transact(IBinder.FIRST_CALL_TRANSACTION, parcel, null, IBinder.FLAG_ONEWAY))
    } finally {
        parcel.recycle()
    }
}

// One isolated instance per document. No URI permissions or filesystem paths cross Binder.
class PdfService : Service() {
    @Volatile private var cancelled = false

    override fun onBind(intent: Intent): IBinder? {
        if (!Process.isIsolated() || Build.VERSION.SDK_INT < 35) return null
        return object : Binder(CHANNEL) {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != IBinder.FIRST_CALL_TRANSACTION) return false
                data.enforceInterface(CHANNEL)
                val client = data.readStrongBinder() ?: return false
                val input = data.readTypedObject(ParcelFileDescriptor.CREATOR) ?: return false
                // This one-way transaction runs on an isolated Binder thread, off both main loops.
                val result = try {
                    input.use { fd ->
                        require(fd.statSize in 1L..MAX_DOCUMENT_BYTES.toLong())
                        PdfRenderer(fd).use { pdf ->
                            pdfContents(pdf.pageCount, { cancelled }) { index ->
                                pdf.openPage(index).use { page -> page.textContents.map { it.text } }
                            }
                        }
                    }
                } catch (_: SecurityException) {
                    PdfReply(PdfReply.LOCKED)
                } catch (_: Exception) {
                    PdfReply(PdfReply.FAILED)
                }
                if (!cancelled) try {
                    client.sendPdf {
                        writeInt(result.status)
                        writeString(result.text)
                    }
                } catch (_: RemoteException) {
                    // The importing process has gone away.
                }
                return true
            }
        }
    }

    override fun onDestroy() {
        cancelled = true
        super.onDestroy()
    }
}

internal fun Context.isolatedPdf(input: ParcelFileDescriptor): String {
    val connected = CompletableFuture<IBinder>()
    val result = CompletableFuture<PdfReply>()
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            connected.complete(service)
        }
        override fun onServiceDisconnected(name: ComponentName) {
            connected.completeExceptionally(IOException())
            result.complete(PdfReply(PdfReply.FAILED))
        }
        override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
        override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
    }
    val receiver = object : Binder(CHANNEL) {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION || result.isDone) return false
            val value = try {
                data.enforceInterface(CHANNEL)
                // Status, UTF-16 length, characters, terminator and Parcel alignment.
                require(data.dataAvail() in 8..(2 * MAX_BODY + 12))
                PdfReply(data.readInt(), data.readString()).also { require(data.dataAvail() == 0) }
            } catch (_: RuntimeException) {
                PdfReply(PdfReply.FAILED)
            }
            result.complete(value)
            return true
        }
    }
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
    fun <T> await(future: CompletableFuture<T>) = future.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
    val instance = UUID.randomUUID().toString().replace("-", "")
    val bound = bindIsolatedService(Intent(this, PdfService::class.java), Context.BIND_AUTO_CREATE,
        instance, mainExecutor, connection)
    try {
        check(bound)
        await(connected).sendPdf {
            writeStrongBinder(receiver)
            writeTypedObject(input, 0)
        }
        return await(result).checked()
    } finally {
        // FutureTask.cancel(true) interrupts either wait on cancel, timeout or rotation.
        unbindService(connection)
    }
}
