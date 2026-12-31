package id.surya.smartteleprompter.data

import android.Manifest.permission.CAMERA
import android.Manifest.permission.RECORD_AUDIO
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import id.surya.smartteleprompter.*
import id.surya.smartteleprompter.recording.CameraXEngine
import id.surya.smartteleprompter.recording.CameraXEngine.Companion.RecoveryAction
import id.surya.smartteleprompter.speech.styleActions
import id.surya.smartteleprompter.recording.TakeSpace

internal class StudioCapture(private val host: ReaderActivity) {
    private val prefs = host.getSharedPreferences("studio", 0)
    private var engine: CameraXEngine? = null
    private var ready = false
    private var recording = false
    private var counting = false
    private var countdownId = 0
    private var remaining = 0
    private var pendingRecord = false
    private var foreground = false
    private var topResumed = !BuildConfig.TEMPO_ONLY
    private var pendingResult: Uri? = null
    private val cameraEnabled get() = prefs.getBoolean("camera", true)
    private fun allowed(permission: String) = host.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun notice(message: String) = Toast.makeText(host, message, Toast.LENGTH_LONG).show()
    private val cameraPermission = host.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) readOnly() else if (foreground) bind()
    }
    private val micPermission = host.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingRecord = it
        if (!it) denied("Mikrofon diperlukan untuk merekam suara. Kamu tetap bisa latihan.")
        else if (foreground && available) record()
    }

    val preview = PreviewView(host).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    }
    private val personal = BuildConfig.TEMPO_ONLY
    private val shutter = Shutter()
    val flip = host.control(if (personal) "" else "Ganti", Indigo.overlay) {
        val camera = engine ?: return@control
        if (available) {
            val next = camera.cameras.keys.firstOrNull { it != camera.lens } ?: return@control
            prefs.edit().putString("lens", next).apply()
            bind()
        }
    }.apply {
        contentDescription = "Ganti kamera"
        if (personal) {
            background = host.touch(Indigo.container, Indigo.outline, 24)
            setPadding(host.dp(12), 0, host.dp(12), 0)
        }
        textSize = 13f
        compoundDrawablePadding = if (personal) 0 else host.dp(5)
        setCompoundDrawablesWithIntrinsicBounds(Glyph(host.dp(if (personal) 24 else 20), Mark.FLIP, Indigo.paper), null, null, null)
    }
    val action = host.control("", Indigo.recording) {
        when {
            recording -> engine?.stop()
            !locked && ready -> record()
            !locked -> enableCamera()
        }
    }.apply {
        textSize = 14f
        setTextColor(Indigo.paper)
        val pad = host.dp(if (personal) 18 else 24)
        setPadding(pad, 0, pad, 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val status = TextView(host).apply {
        fontFeatureSettings = "tnum"
        textSize = 14f
        setTextColor(Indigo.text)
        background = host.shape(Indigo.surface)
        gravity = Gravity.CENTER
        setPadding(host.dp(10), host.dp(6), host.dp(10), host.dp(6))
    }
    val controls = LinearLayout(host).apply {
        if (personal) return@apply
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        addView(flip, LinearLayout.LayoutParams(if (personal) host.dp(48) else -2, host.dp(48)).apply { marginStart = host.dp(8) })
        addView(action, LinearLayout.LayoutParams(if (personal) host.dp(60) else -2,
            host.dp(if (personal) 60 else 48)).apply { marginStart = host.dp(if (personal) 16 else 8) })
    }
    private val number = TextView(host).apply {
        textSize = 80f
        fontFeatureSettings = "tnum"
        setTextColor(Indigo.paper)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val countdown = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(0xaa000000.toInt())
        isClickable = true
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
        addView(number, -2, -2)
        addView(host.control("Batal") { cancel() }, host.dp(120), host.dp(48))
    }
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (counting) cancel()
            else if (recording) AlertDialog.Builder(host)
                .setTitle("Hentikan rekaman?")
                .setNegativeButton("Lanjut rekam", null)
                .setPositiveButton("Hentikan & simpan") { _, _ -> engine?.stop() }.show()
        }
    }
    val locked get() = counting || engine?.busy == true
    val enabled get() = engine != null
    private val streaming get() = preview.previewStreamState.value == PreviewView.StreamState.STREAMING
    val available get() = canStartTake(ready, streaming, locked || engine?.acceptsTake != true, topResumed)
    private val clearStatus = Runnable {
        if (!locked && ready) {
            status.visibility = View.GONE
            if (!personal && host.resources.configuration.fontScale <= 1.25f) flip.setText(R.string.flip_camera)
        }
    }

    private var readyMessage = ""
    private val previewTimeout = Runnable {
        if (foreground && engine != null && !locked && !streaming) {
            readOnly()
            render("Kamera belum siap. Ketuk Kamera untuk mencoba lagi.")
        }
    }

    init {
        host.onBackPressedDispatcher.addCallback(host, back)
        preview.previewStreamState.observe(host) {
            if (foreground && engine != null) {
                if (counting && !streaming) cancel()
                refreshPreview()
            }
        }
    }

    private fun refreshPreview() {
        status.removeCallbacks(previewTimeout)
        if (!foreground || engine == null || locked) return
        if (!streaming) {
            render("Menyiapkan kamera")
            status.postDelayed(previewTimeout, 12000)
        } else if (ready) {
            render(readyMessage)
            if (pendingRecord && available) record()
        }
    }

    private fun render(label: String) {
        status.removeCallbacks(clearStatus)
        status.setTextColor(Indigo.text)
        status.accessibilityLiveRegion = if (ready && !locked) View.ACCESSIBILITY_LIVE_REGION_POLITE
            else View.ACCESSIBILITY_LIVE_REGION_NONE
        val message = if (personal && (label == "Siap merekam video dan suara" || label == "Baca saja")) "" else label
        status.text = message
        status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        if (ready && !locked && message.isNotBlank()) {
            val timeout = host.getSystemService(AccessibilityManager::class.java)
                .getRecommendedTimeoutMillis(5000, AccessibilityManager.FLAG_CONTENT_TEXT)
            status.postDelayed(clearStatus, timeout.toLong())
        }
        flip.visibility = if (available && (engine?.cameras?.size ?: 0) > 1) View.VISIBLE else if (personal) View.INVISIBLE else View.GONE
        action.isEnabled = recording || available || (!locked && engine == null)
        action.alpha = if (action.isEnabled) 1f else 0.55f
        if (personal) {
            shutter.recording = recording
            if (engine != null) {
                action.background = shutter
                action.setCompoundDrawables(null, null, null, null)
            } else {
                action.background = host.touch(Indigo.container, Indigo.outline, 30)
                val inset = (action.layoutParams.width - host.dp(24)) / 2
                action.setPadding(inset, 0, inset, 0)
                action.setCompoundDrawablesWithIntrinsicBounds(Glyph(host.dp(24), Mark.CAMERA, Indigo.paper), null, null, null)
            }
        } else {
            flip.text = if (label.isNotBlank() || host.resources.configuration.fontScale > 1.25f) "" else host.getString(R.string.flip_camera)
            action.text = if (engine == null) "Kamera" else ""
            val icon = if (engine == null) null else Glyph(host.dp(24), if (recording) Mark.STOP else Mark.CAMERA, Indigo.paper)
            action.setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null)
        }
        action.contentDescription = when {
            recording -> "Hentikan rekaman"
            engine == null -> "Aktifkan kamera"
            else -> "Rekam"
        }
        action.keepScreenOn = locked
        back.isEnabled = locked
        host.lockNavigation(locked)
    }

    fun resume() {
        foreground = true
        if (!cameraEnabled) readOnly()
        else if (!allowed(CAMERA)) {
            readOnly()
            if (!prefs.getBoolean("asked", false)) enableCamera()
        } else if (engine == null) bind()
        refreshPreview()
        pendingResult?.let { showResult(it) }
    }

    fun topResumedChanged(top: Boolean) {
        topResumed = top
        if (top) refreshPreview() else interrupt()
    }

    fun pause() {
        foreground = false
        status.removeCallbacks(previewTimeout)
        interrupt()
    }

    private fun interrupt() {
        pendingRecord = false
        if (counting) cancel()
        engine?.stop(interrupted = true)
    }

    fun recover(action: RecoveryAction = RecoveryAction.Inspect, source: java.io.File? = null) {
        if (locked || !foreground) return
        notice(if (action == RecoveryAction.Save) "Memeriksa dan menyimpan video…" else "Memeriksa rekaman…")
        CameraXEngine.recover(host, action, source) result@{ message, candidate, valid ->
            if (!foreground) return@result
            val dialog = AlertDialog.Builder(host).setTitle("Pulihkan rekaman").setMessage(message)
                .setNegativeButton("Tutup", null)
            if (candidate != null) {
                if (valid) dialog.setPositiveButton("Simpan ke galeri") { _, _ ->
                    recover(RecoveryAction.Save, candidate)
                } else dialog.setPositiveButton("Matikan pengingat") { _, _ ->
                    recover(RecoveryAction.Acknowledge, candidate)
                }
            }
            dialog.show().styleActions()
        }
    }

    fun retryExports() {
        if (locked || !foreground) return
        CameraXEngine.retryExports(host) { message ->
            if (foreground) {
                if (ready) render(message) else notice(message)
            }
        }
    }

    fun destroy() {
        status.removeCallbacks(previewTimeout)
        action.removeCallbacks(timer)
        status.removeCallbacks(clearStatus)
        engine?.detach()
    }

    private fun readOnly() {
        if (locked) return
        status.removeCallbacks(previewTimeout)
        pendingRecord = false
        val previous = engine
        engine = null
        previous?.detach()
        preview.visibility = View.INVISIBLE
        ready = false
        render(if (personal && cameraEnabled && !allowed(CAMERA) && prefs.getBoolean("asked", false))
            "Izin kamera belum diberikan" else "Baca saja")
    }

    fun toggleCamera() {
        if (engine == null) enableCamera() else {
            prefs.edit().putBoolean("camera", false).apply()
            readOnly()
        }
    }

    private fun enableCamera() {
        prefs.edit().putBoolean("camera", true).apply()
        when {
            allowed(CAMERA) -> bind()
            !prefs.getBoolean("asked", false) || host.shouldShowRequestPermissionRationale(CAMERA) -> {
                prefs.edit().putBoolean("asked", true).apply()
                cameraPermission.launch(CAMERA)
            }
            else -> denied("Izinkan kamera untuk melihat pratinjau sambil membaca.")
        }
    }

    private fun denied(reason: String) {
        AlertDialog.Builder(host).setMessage(reason).setNegativeButton("Latihan", null)
            .setPositiveButton("Buka setelan") { _, _ ->
                host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${host.packageName}")))
            }.show()
    }

    private fun bind() {
        if (locked || !foreground || !allowed(CAMERA)) return
        val previous = engine
        engine = null
        ready = false
        previous?.detach()
        preview.visibility = View.VISIBLE
        val lens = prefs.getString("lens", "Depan")
        val quality = prefs.getString("quality:$lens", null)
        val mirror = prefs.getBoolean("mirror", false)
        lateinit var camera: CameraXEngine
        camera = CameraXEngine(host, lens, quality, mirror) { label, enabled, active ->
            if (engine === camera && !host.isDestroyed) {
                val started = active && !recording
                if (recording && !active) host.takeEnded()
                recording = active
                ready = enabled && !active
                if (ready) {
                    prefs.edit().putString("lens", camera.lens).apply()
                    host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
                if (!enabled && !camera.busy && (!camera.bound || !allowed(CAMERA) || !allowed(RECORD_AUDIO))) {
                    prefs.edit().remove("quality:$lens").apply()
                    host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    readOnly()
                }
                if (ready) {
                    readyMessage = label
                    refreshPreview()
                } else render(label)
                if (started) action.requestFocusFromTouch()
            }
        }
        engine = camera
        camera.onStarted = { if (camera === engine) host.takeStarted() }
        camera.elapsed = { seconds ->
            if (recording && camera === engine) {
                val value = "●  %02d:%02d".format(seconds / 60, seconds % 60)
                if (status.text != value) status.text = value
                status.setTextColor(Indigo.primary)
            }
        }
        camera.onPublished = { raw ->
            val uri = Uri.parse(raw)
            if (uri.scheme == "content" && uri.authority == "media") {
                if (foreground) showResult(uri) else pendingResult = uri
            }
        }
        render("Menyiapkan kamera")
        camera.bind(preview)
        refreshPreview()
    }

    fun videoOptions() {
        val camera = engine ?: return
        val lens = camera.lens
        val choices = listOf("Otomatis") + camera.cameras[lens].orEmpty()
        val key = "quality:$lens"
        var index = choices.indexOf(prefs.getString(key, null)).coerceAtLeast(0)
        val mirror = CheckBox(host).apply {
            text = "Cerminkan video kamera depan"
            isChecked = prefs.getBoolean("mirror", false)
        }
        AlertDialog.Builder(host).setTitle("Kamera $lens")
            .setSingleChoiceItems(choices.toTypedArray(), index) { _, selected -> index = selected }
            .setView(mirror).setNegativeButton("Batal", null)
            .setPositiveButton("Terapkan") { _, _ ->
                prefs.edit().putString(key, choices[index]).putBoolean("mirror", mirror.isChecked).apply()
                bind()
            }.show()
    }

    private fun record() {
        pendingRecord = false
        if (!available || !foreground || !allowed(CAMERA)) return
        if (!host.allowRecording { record() }) return
        if (!prefs.getBoolean("informed", false)) {
            AlertDialog.Builder(host).setTitle("Simpan video di galeri?")
                .setMessage("Video yang lolos pemeriksaan disimpan di Movies/BACAM. Aplikasi galeri bisa mencadangkannya sesuai setelan HP.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Lanjut") { _, _ ->
                    prefs.edit().putBoolean("informed", true).apply()
                    record()
                }.show()
            return
        }
        if (!allowed(RECORD_AUDIO)) {
            micPermission.launch(RECORD_AUDIO)
            return
        }
        if (!TakeSpace.canRecord(host.noBackupFilesDir.usableSpace, 0)) {
            notice("Ruang penyimpanan tidak cukup untuk merekam.")
            return
        }
        remaining = host.delay
        counting = true
        host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        render("")
        val id = ++countdownId
        host.releasePractice {
            if (counting && foreground && countdownId == id && !host.isDestroyed) timer.run()
        }
    }

    private val timer = object : Runnable {
        override fun run() {
            if (!counting || !foreground) return
            if (!streaming || !allowed(CAMERA) || !allowed(RECORD_AUDIO)) {
                cancel()
                notice("Kamera atau mikrofon tidak tersedia. Rekaman dibatalkan.")
                refreshPreview()
                return
            }
            if (remaining > 0) {
                number.text = remaining.toString()
                if (countdown.visibility != View.VISIBLE) host.showCountdown(true)
                remaining--
                action.postDelayed(this, 1000L)
            } else {
                host.showCountdown(false)
                counting = false
                engine?.start()
            }
        }
    }

    private fun cancel() {
        action.removeCallbacks(timer)
        host.showCountdown(false)
        counting = false
        host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        render("")
        action.requestFocusFromTouch()
    }

    private fun showResult(uri: Uri) {
        pendingResult = null
        val image = ImageView(host).apply { visibility = View.GONE }
        val dialog = AlertDialog.Builder(host).setTitle("Video tersimpan")
            .setMessage("Movies/BACAM").setView(image)
            .setNegativeButton("Tutup", null)
            .setPositiveButton("Buka") { _, _ ->
                try {
                    host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (_: ActivityNotFoundException) {
                    notice("Pemutar tidak tersedia. Buka Movies/BACAM di galeri.")
                } catch (_: SecurityException) {
                    notice("Video tidak bisa dibuka. Periksa Movies/BACAM di galeri.")
                }
            }.show()
        dialog.window?.setGravity(Gravity.BOTTOM)
        (host.application as id.surya.smartteleprompter.recording.LiveApplication).library.run(host, {
            host.contentResolver.loadThumbnail(uri, Size(360, 240), null)
        }) { result ->
            if (dialog.isShowing) result.onSuccess {
                image.setImageBitmap(it)
                image.visibility = View.VISIBLE
            }
        }
    }
}
