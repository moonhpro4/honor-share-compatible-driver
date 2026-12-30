package app.hscd.models

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class TaskInfo(val id: Int, val device: DiscoveredDevice, val files: List<FileInfo>) : Parcelable
