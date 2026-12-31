package id.surya.smartteleprompter.recording

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.Video.Media
import java.io.File
import java.security.MessageDigest

internal class MediaGallery(private val resolver: ContentResolver, private val owner: String) : Gallery {
    private val collection = Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val folder = if (owner == "id.surya.bacam") "Movies/BACAM/" else "Movies/Smart Teleprompter/"

    @Suppress("DEPRECATION")
    override fun find(name: String): Row? {
        val cursor = checkNotNull(resolver.query(
            MediaStore.setIncludePending(collection),
            arrayOf(Media._ID, Media.IS_PENDING, Media.OWNER_PACKAGE_NAME),
            "${Media.DISPLAY_NAME} = ? AND ${Media.RELATIVE_PATH} = ?",
            arrayOf(name, folder), null
        ))
        cursor.use {
            if (!it.moveToFirst()) return null
            check(it.count == 1 && it.getString(2) == owner)
            return Row(ContentUris.withAppendedId(collection, it.getLong(0)).toString(), it.getInt(1) == 1)
        }
    }

    override fun insert(name: String): Row {
        val values = ContentValues().apply {
            put(Media.DISPLAY_NAME, name)
            put(Media.MIME_TYPE, "video/mp4")
            put(Media.RELATIVE_PATH, folder)
            put(Media.IS_PENDING, 1)
        }
        return Row(checkNotNull(resolver.insert(collection, values)).toString(), true)
    }

    override fun copy(uri: String, file: File) {
        checkNotNull(resolver.openOutputStream(Uri.parse(uri), "wt")).use { output ->
            file.inputStream().use { it.copyTo(output) }
        }
    }

    // Byte identity carries the decoded source verdict across both URI reopens.
    override fun matches(uri: String, file: File): Boolean {
        val buffer = ByteArray(65536)
        fun digest(input: java.io.InputStream) = input.use {
            val hash = MessageDigest.getInstance("SHA-256")
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
            hash.digest()
        }
        val expected = digest(file.inputStream())
        return expected.contentEquals(digest(checkNotNull(resolver.openInputStream(Uri.parse(uri)))))
    }

    override fun reveal(uri: String) {
        val values = ContentValues().apply { put(Media.IS_PENDING, 0) }
        check(resolver.update(Uri.parse(uri), values, null, null) == 1)
    }
}
