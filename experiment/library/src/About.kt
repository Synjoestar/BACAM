package id.surya.smartteleprompter.data

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import id.surya.smartteleprompter.BuildConfig
import id.surya.smartteleprompter.R
import id.surya.smartteleprompter.speech.styleActions

private const val CREATOR = "Synjoestar"

internal fun ComponentActivity.showAbout() {
    AlertDialog.Builder(this)
        .setTitle(R.string.about_bacam)
        .setMessage(getString(R.string.creator_credit, CREATOR, BuildConfig.VERSION_NAME))
        .setNegativeButton("Tutup", null)
        .setPositiveButton("Buka GitHub") { _, _ ->
            val profile = "https://github.com/$CREATOR".toUri()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, profile))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, getString(R.string.profile_unavailable, profile), Toast.LENGTH_LONG).show()
            }
        }
        .show().styleActions(tonal = true)
}
