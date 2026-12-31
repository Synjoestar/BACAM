package id.surya.smartteleprompter.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import id.surya.smartteleprompter.session.SessionCoordinator
import id.surya.smartteleprompter.session.TakeStatus
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class CameraXEngine(
    private val owner: ComponentActivity,
    private val requestedLens: String? = owner.intent.getStringExtra("lens"),
    resolution: String? = owner.intent.getStringExtra("resolution"),
    mirror: Boolean = owner.intent.getBooleanExtra("mirror", false),
    private val show: (String, Boolean, Boolean) -> Unit
) {
    internal companion object {
        private val takeStatus = TakeStatus()
        private val disk = Executors.newSingleThreadExecutor()
        private var checkedPreviousProcess = false // Access only on disk.

        private fun publisher(context: Context) = Publisher(MediaGallery(context.contentResolver, context.packageName)) {
            context.getExternalFilesDir(null)?.usableSpace ?: 0L
        }

        private fun retryPending(context: Context, journal: TakeJournal) =
            publisher(context).retryExports(journal) { OutputValidator(MediaProbe(it)::read).validate() }

        internal enum class RecoveryAction { Inspect, Save, Acknowledge }

        fun recover(owner: ComponentActivity, action: RecoveryAction, source: File? = null,
                    report: (String, File?, Boolean) -> Unit) {
            if (!takeStatus.begin()) {
                report("Rekaman masih diproses.", null, false)
                return
            }
            val app = owner.applicationContext
            disk.execute {
                var candidate: File? = null
                var valid = false
                val message = try {
                    val journal = TakeJournal(File(app.noBackupFilesDir, "takes"))
                    val interrupted = journal.interrupted().filter { it.isFile && it.length() > 0 }
                    val file = if (action == RecoveryAction.Inspect) {
                        interrupted.minWithOrNull(compareBy<File> { it.resolveSibling("reviewed").isFile }
                            .thenBy { it.lastModified() })
                    } else source?.takeIf { it in interrupted }
                    when {
                        file == null -> "Tidak ada rekaman yang perlu diperiksa."
                        action == RecoveryAction.Acknowledge -> {
                            journal.acknowledge(file)
                            "File tetap di aplikasi. Pengingat untuk file ini dimatikan."
                        }
                        else -> {
                            val check = OutputValidator(MediaProbe(file)::read).inspect()
                            valid = check.verdict == Verdict.Valid
                            if (action == RecoveryAction.Save && valid) {
                                journal.markVerifiedExport(file)
                                if (publisher(app).publish(file)) "Video tersimpan di Movies/BACAM."
                                else "Salinan belum terkonfirmasi. File asli tetap di aplikasi."
                            } else {
                                val date = android.text.format.DateFormat.format("dd MMM yyyy HH:mm", file.lastModified())
                                val size = android.text.format.Formatter.formatFileSize(app, file.length())
                                val result = if (valid) "Gambar dan suara lolos pemeriksaan."
                                    else recordingMessage(id.surya.smartteleprompter.session.Result.Failed, check, false)
                                val muted = file.resolveSibling("reviewed").isFile && !valid
                                if (!muted) candidate = file
                                val reminder = if (muted) "\nPengingat sudah dimatikan." else ""
                                "$date · $size\n\n$result$reminder"
                            }
                        }
                    }
                } catch (_: Exception) {
                    "Pemeriksaan gagal. Coba lagi."
                }
                app.mainExecutor.execute {
                    takeStatus.complete("Siap merekam video dan suara")
                    if (!owner.isDestroyed && !owner.isFinishing) report(message, candidate, valid)
                }
            }
        }

        fun retryExports(owner: ComponentActivity, feedback: (String) -> Unit) {
            if (!takeStatus.begin()) {
                feedback("Rekaman masih diproses.")
                return
            }
            feedback("Memeriksa rekaman sebelum menyimpan ke galeri.")
            val app = owner.applicationContext
            disk.execute {
                val message = try {
                    val result = retryPending(app, TakeJournal(File(app.noBackupFilesDir, "takes")))
                    when {
                        result.pending > 0 -> "${result.pending} video belum masuk galeri. Periksa ruang penyimpanan."
                        result.saved > 0 -> "${result.saved} video tersimpan di galeri."
                        else -> "Tidak ada video yang menunggu disimpan."
                    }
                } catch (_: Exception) {
                    "Rekaman gagal diperiksa. Coba lagi."
                }
                app.mainExecutor.execute {
                    takeStatus.complete(message)
                    if (!owner.isDestroyed && !owner.isFinishing) feedback(message)
                }
            }
        }
    }

    private val journal by lazy { TakeJournal(File(owner.noBackupFilesDir, "takes")) }
    private var activeFile: File? = null

    private var finalizing = false
    private val session = SessionCoordinator.process
    private val qualities = linkedMapOf("HD" to Quality.HD, "Full HD" to Quality.FHD, "4K" to Quality.UHD)
    private val setup = RecorderSetup(qualities[resolution])
    private val capture = VideoCapture.Builder(setup.recorder).apply {
        if (mirror) {
            setMirrorMode(androidx.camera.core.MirrorMode.MIRROR_MODE_ON_FRONT_ONLY)
        }
    }.build()
    var cameras = emptyMap<String, List<String>>()
        private set
    var lens = ""
        private set
    var elapsed: (Long) -> Unit = {}
    var onStarted: () -> Unit = {}
    var onPublished: (String) -> Unit = {}
    private var releaseCamera: (() -> Unit)? = null
    private var detached = false
    val busy get() = active != null
    val acceptsTake get() = !takeStatus.pending
    var bound = false
        private set
    private var handle: Recording? = null
    private var active: Long? = null

    private val onReady: (String) -> Unit = { message ->
        if (!owner.isDestroyed) show(message, true, false)
    }

    fun detach() {
        detached = true
        takeStatus.detach(onReady)
        releaseCamera?.invoke()
        releaseCamera = null
    }

    fun bind(view: PreviewView) {
        val future = ProcessCameraProvider.getInstance(owner)
        future.addListener({
            if (owner.isDestroyed || detached) return@addListener
            try {
                val provider = future.get()
                val lenses = linkedMapOf("Depan" to CameraSelector.DEFAULT_FRONT_CAMERA,
                    "Belakang" to CameraSelector.DEFAULT_BACK_CAMERA).filterValues { provider.hasCamera(it) }
                lens = requestedLens?.takeIf { it in lenses } ?: lenses.keys.first()
                val selector = lenses.getValue(lens)
                cameras = lenses.mapValues { (_, camera) ->
                    val info = camera.filter(provider.availableCameraInfos).first()
                    val supported = Recorder.getVideoCapabilities(info)
                        .getSupportedQualities(androidx.camera.core.DynamicRange.SDR)
                    qualities.filterValues { it in supported }.keys.toList()
                }
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(view.surfaceProvider)
                val camera = provider.bindToLifecycle(owner, selector, preview, capture)
                releaseCamera = { provider.unbind(preview, capture) }
                camera.tuneFrontPreview(owner.mainExecutor)
                bound = true
                disk.execute {
                    val message = try {
                        val interrupted = if (checkedPreviousProcess) emptyList() else journal.needsReview()
                        val pending = if (checkedPreviousProcess) 0 else retryPending(owner, journal).pending
                        checkedPreviousProcess = true
                        val count = interrupted.size
                        if (pending > 0) "$pending video belum masuk galeri."
                        else if (count > 0 && owner.packageName == "id.surya.bacam")
                            "$count rekaman perlu diperiksa. Buka Menu → Pulihkan rekaman."
                        else if (count > 0) "Siap merekam. Ada $count rekaman belum terverifikasi di perangkat."
                        else "Siap merekam video dan suara"
                    } catch (e: Exception) {
                        "Riwayat rekaman tidak bisa dibaca. Periksa penyimpanan."
                    }
                    owner.mainExecutor.execute bound@{
                        if (owner.isDestroyed || detached || active != null) return@bound
                        if (!takeStatus.attach(message, onReady)) {
                            show("Memproses rekaman sebelumnya", false, false)
                        }
                    }
                }
            } catch (e: Exception) {
                show("Kamera gagal dibuka. Coba lagi.", false, false)
            }
        }, owner.mainExecutor)
    }

    fun start() {
        if (owner.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            owner.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            show("Aktifkan izin kamera dan mikrofon lalu buka ulang aplikasi.", false, false)
            return
        }
        if (active != null) return
        val id = (if (acceptsTake) session.start() else null) ?: run {
            show("Rekaman sebelumnya masih diproses. Coba lagi sebentar.", true, false)
            return
        }
        takeStatus.begin()
        finalizing = false
        active = id
        show("Menyiapkan rekaman", true, true)
        disk.execute {
            val enough = TakeSpace.canRecord(owner.noBackupFilesDir.usableSpace, 0)
            val file = if (!enough) null else try { journal.begin() } catch (e: IOException) { null }
            owner.mainExecutor.execute ready@{
                if (active != id) return@ready
                if (!session.canPrepare(id) || owner.isDestroyed || file == null) {
                    finish(id, false, lowSpace = !enough)
                } else {
                    prepare(id, file)
                }
            }
        }
    }

    private fun prepare(id: Long, file: File) {
        try {
            if (owner.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
                owner.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                finish(id, false)
                return
            }
            setup.beginTake(id)
            activeFile = file
            val output = FileOutputOptions.Builder(file).build()
            var audioFailed = false
            var checkingSpace = false
            var spaceStop = false
            var silenced = false
            handle = capture.output.prepareRecording(owner, output).withAudioEnabled()
                .start(owner.mainExecutor) { event ->
                    if (active != id || finalizing) return@start
                    val audio = event.recordingStats.audioStats
                    if (audio.hasError()) audioFailed = true
                    if (audio.audioState == AudioStats.AUDIO_STATE_SOURCE_SILENCED) silenced = true
                    when (event) {
                        is VideoRecordEvent.Start -> if (session.started(id)) {
                            show("Merekam", true, true)
                            onStarted()
                        }
                        is VideoRecordEvent.Status -> if (!checkingSpace && !spaceStop) {
                            elapsed(event.recordingStats.recordedDurationNanos / 1_000_000_000)
                            checkingSpace = true
                            val bytes = event.recordingStats.numBytesRecorded
                            disk.execute {
                                val enough = TakeSpace.canRecord(file.usableSpace, maxOf(bytes, file.length()))
                                owner.mainExecutor.execute {
                                    checkingSpace = false
                                    if (!enough && active == id && !finalizing && !session.canCapture(id)) {
                                        spaceStop = true
                                        stop()
                                    }
                                }
                            }
                        }
                        is VideoRecordEvent.Finalize -> {
                            finalizing = true
                            val eligible = session.canCapture(id) && !event.hasError() && !audioFailed
                            handle = null
                            setup.finishTake()
                            show("Memeriksa rekaman", false, false)
                            disk.execute {
                                val inspection = if (eligible) OutputValidator(MediaProbe(file)::read).inspect(silenced)
                                    else Inspection(Verdict.Invalid)
                                val valid = try {
                                    if (inspection.verdict != Verdict.Valid) false
                                    else {
                                        journal.markVerifiedExport(file)
                                        publisher(owner).publish(file)
                                    }
                                } catch (e: IOException) {
                                    false
                                }
                                val uri = if (valid) runCatching { File(file.parentFile, "destination").readText() }.getOrNull() else null
                                owner.mainExecutor.execute {
                                    finish(id, valid, inspection, spaceStop)
                                    if (!detached && uri != null) onPublished(uri)
                                }
                            }
                        }
                    }
                }
        } catch (e: Exception) {
            finish(id, false)
        }
    }

    fun stop(interrupted: Boolean = false) {
        val id = active ?: return
        if (!finalizing && session.stop(id)) {
            if (interrupted && session.canCapture(id)) activeFile?.let { file ->
                disk.execute {
                    try {
                        journal.markInterrupted(file)
                    } catch (_: IOException) {
                        // A missing history label must not stop finalization.
                    }
                }
            }
            show("Menyelesaikan rekaman", false, false)
            setup.beforeStop()
            handle?.stop()
        }
    }

    private fun finish(id: Long, valid: Boolean, inspection: Inspection = Inspection(Verdict.Invalid), lowSpace: Boolean = false) {
        val result = session.finish(id, valid, valid) ?: return
        active = null
        activeFile = null
        val folder = if (owner.packageName == "id.surya.bacam") "BACAM" else "Smart Teleprompter"
        takeStatus.complete(recordingMessage(result, inspection, lowSpace, folder))
    }
}
