package app.hscd.models

import android.net.Uri
import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class FileInfo(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val size: Long,
    val textContent: String?,
    /** What to put in the file for brands that receive text as a file. */
    val fileContent: String? = null,
) : Parcelable

