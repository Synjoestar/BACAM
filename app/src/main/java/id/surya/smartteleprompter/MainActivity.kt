package id.surya.smartteleprompter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import id.surya.smartteleprompter.recording.CameraXEngine

internal interface ReaderHost {
    fun attachReader(activity: ComponentActivity, stage: FrameLayout): (Boolean) -> Unit
}

class MainActivity : ComponentActivity() {
    private lateinit var engine: CameraXEngine
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var action: Button
    private val permissions = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    private lateinit var cameraOptions: Button
    private fun configureCamera() {
        val names = engine.cameras.keys.toList()
        if (names.isEmpty() || recordingNow) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val lens = android.widget.Spinner(this)
        val quality = android.widget.Spinner(this)
        val mirror = android.widget.CheckBox(this).apply {
            text = "Cerminkan rekaman kamera depan"
            isChecked = intent.getBooleanExtra("mirror", false)
        }
        fun adapter(items: List<String>) = android.widget.ArrayAdapter(this,
            android.R.layout.simple_spinner_dropdown_item, items)
        lens.adapter = adapter(names)
        lens.setSelection(names.indexOf(engine.lens))
        fun refresh(name: String) {
            val choices = listOf("Otomatis") + engine.cameras.getValue(name)
            quality.adapter = adapter(choices)
            quality.setSelection(choices.indexOf(intent.getStringExtra("resolution")).coerceAtLeast(0))
            mirror.visibility = if (name == "Depan") android.view.View.VISIBLE else android.view.View.GONE
        }
        refresh(engine.lens)
        lens.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>, v: android.view.View?, i: Int, id: Long) {
                refresh(names[i])
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>) {}
        }
        box.addView(TextView(this).apply { text = "Kamera" })
        box.addView(lens, -1, dp(52))
        box.addView(TextView(this).apply { text = "Kualitas rekaman" })
        box.addView(quality, -1, dp(52))
        box.addView(mirror, -1, -2)
        android.app.AlertDialog.Builder(this).setTitle("Video")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setNegativeButton("Batal", null)
            .setPositiveButton("Terapkan") { _, _ ->
                intent.putExtra("lens", lens.selectedItem.toString())
                    .putExtra("resolution", quality.selectedItem.toString())
                    .putExtra("mirror", mirror.isChecked)
                recreate()
            }.show()
    }

    private var recordingNow = false
    private var counting = false
    private var seconds = 0
    private var readyMessage = ""
    private val timer = object : Runnable {
        override fun run() {
            if (seconds > 0) {
                status.text = "Mulai dalam $seconds detik"
                seconds--
                action.postDelayed(this, 1000)
            } else {
                counting = false
                action.isEnabled = false
                engine.start()
            }
        }
    }

    private fun startOrCancel() {
        if (counting) {
            cancelCountdown()
            return
        }
        seconds = intent.getIntExtra("delay", 0).coerceIn(0, 10)
        if (seconds > 0) {
            counting = true
            action.text = "Batal"
            cameraOptions.isEnabled = false
        }
        timer.run()
    }

    private fun cancelCountdown() {
        action.removeCallbacks(timer)
        if (counting) {
            counting = false
            action.text = "Mulai merekam"
            status.text = readyMessage
            cameraOptions.isEnabled = true
        }
    }

    private var bindingStarted = false
    private val request = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        checkAccess()
    }

    private fun hasAccess() = permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun checkAccess() {
        if (bindingStarted) return
        if (hasAccess()) {
            bindingStarted = true
            status.text = "Menyiapkan kamera"
            action.text = "Mulai merekam"
            action.isEnabled = false
            engine.bind(preview)
            return
        }
        status.text = "Izinkan kamera dan mikrofon di setelan aplikasi."
        action.text = "Buka setelan"
        action.isEnabled = true
        action.setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = PreviewView(this)
        status = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        action = Button(this).apply {
            isEnabled = false
            isAllCaps = false
        }
        cameraOptions = Button(this).apply {
            text = "Video"
            isAllCaps = false
            background = touch(Indigo.container)
            isEnabled = false
            setOnClickListener { configureCamera() }
        }
        val gap = (16 * resources.displayMetrics.density).toInt()
        val stage = FrameLayout(this).apply { addView(preview, -1, -1) }
        val updateReader = (application as? ReaderHost)?.attachReader(this, stage)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            status.setPadding(gap, gap, gap, gap)
            addView(status, -1, -2)
            addView(LinearLayout(this@MainActivity).apply {
                setPadding(gap,0,gap,gap)
                addView(cameraOptions, -2, dp(50))
                addView(action, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = gap })
            })
        })
        engine = CameraXEngine(this) { message, enabled, recording ->
            cameraOptions.visibility = if (recording) android.view.View.GONE else android.view.View.VISIBLE
            cameraOptions.isEnabled = enabled && !recording
            recordingNow = recording
            action.keepScreenOn = recording
            if (!recording) readyMessage = message
            action.setTextColor(if (recording) Indigo.background else Indigo.text)
            action.background = touch(if (recording) Indigo.recording else Indigo.selected)
            updateReader?.invoke(recording)
            status.text = message
            action.isEnabled = enabled
            action.text = if (recording) "Selesai" else "Mulai merekam"
            action.setOnClickListener { if (recordingNow) engine.stop() else startOrCancel() }
        }
        engine.elapsed = { seconds ->
            if (recordingNow) {
                val value = "● Merekam %02d:%02d".format(seconds / 60, seconds % 60)
                if (status.text != value) status.text = value
            }
        }
        if (savedInstanceState == null && !hasAccess()) request.launch(permissions)
    }

    override fun onResume() {
        super.onResume()
        checkAccess()
    }

    override fun onDestroy() {
        engine.detach()
        super.onDestroy()
    }

    override fun onPause() {
        cancelCountdown()
        engine.stop()
        super.onPause()
    }
}
