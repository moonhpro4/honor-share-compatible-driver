package app.hscd.tv

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

data class TvFile(val uri: Uri, val name: String, val type: String, val size: Long)

/** Files in Download/HSCD, the same folder that Honor Share transfers go to. */
class TvFiles(private val context: Context) : TvStore {
    private val resolver = context.contentResolver

    override fun create(name: String): TvStore.Entry {
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, typeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, FOLDER)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: error("Can't save files on this TV")
        val stream = try {
            resolver.openOutputStream(uri) ?: error("Can't save files on this TV")
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        return object : TvStore.Entry {
            override val out = stream
            override fun finish() {
                resolver.update(
                    uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null
                )
            }

            override fun discard() {
                resolver.delete(uri, null, null)
            }
        }
    }

    fun list(): List<TvFile> {
        val files = mutableListOf<TvFile>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE, MediaStore.Downloads.SIZE
            ),
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?", arrayOf("$FOLDER%"),
            "${MediaStore.Downloads.DATE_ADDED} DESC, ${MediaStore.Downloads._ID} DESC"
        )?.use {
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                files += TvFile(
                    ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)),
                    name, it.getString(2) ?: typeOf(name), it.getLong(3)
                )
            }
        }
        return files
    }

    fun delete(file: TvFile) {
        resolver.delete(file.uri, null, null)
    }

    fun offer(uri: Uri): Offer {
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return Offer(TvServer.cleanName(name ?: uri.lastPathSegment)) {
            resolver.openInputStream(uri) ?: error("File is gone")
        }
    }

    companion object {
        private val FOLDER = "${Environment.DIRECTORY_DOWNLOADS}/HSCD"

        fun typeOf(name: String): String = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
    }
}
