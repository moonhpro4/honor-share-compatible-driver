package app.hscd.tv

import android.graphics.ImageDecoder
import android.text.format.Formatter
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.hscd.R
import app.hscd.services.P2pReceiverService.Asking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class Honor { NO_BLUETOOTH, UNSUPPORTED, OFF, ON }

data class TvState(
    /** Port and code part of the page's address, once the server runs. */
    val page: String? = null,
    val serverFailed: Boolean = false,
    val address: String? = null,
    val hasWifi: Boolean = true,
    val ownWifi: OwnWifi? = null,
    val makingWifi: Boolean = false,
    val honor: Honor = Honor.NO_BLUETOOTH,
    val files: List<TvFile> = emptyList(),
    val incoming: Incoming? = null,
    val offered: Int = 0,
    val asking: Asking? = null,
)

@Composable
fun TvScreen(
    state: TvState,
    onOwnWifi: () -> Unit = {},
    onHonor: () -> Unit = {},
    onOpenOther: (TvFile) -> Unit = {},
    onDelete: (TvFile) -> Unit = {},
    onAnswer: (Asking, Boolean) -> Unit = { _, _ -> },
) {
    var viewing by remember { mutableStateOf<TvFile?>(null) }
    var deleting by remember { mutableStateOf<TvFile?>(null) }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        val open = viewing
        if (open != null) {
            BackHandler { viewing = null }
            Viewer(open)
        } else {
            // TVs may cut off the edges of the picture.
            Row(
                Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
                horizontalArrangement = Arrangement.spacedBy(40.dp)
            ) {
                Connect(state, onOwnWifi, onHonor, Modifier.weight(1.15f).fillMaxHeight())
                Files(
                    state, Modifier.weight(1f).fillMaxHeight(), onDelete = { deleting = it },
                    onOpen = {
                        if (it.type.substringBefore('/') in listOf("image", "video", "audio")) viewing = it
                        else onOpenOther(it)
                    })
            }
        }
        deleting?.let { f ->
            Ask(stringResource(R.string.tv_delete_ask, f.name), stringResource(R.string.tv_delete)) {
                if (it) onDelete(f)
                deleting = null
            }
        }
        state.asking?.let { a ->
            Ask(
                stringResource(R.string.tv_ask, a.senderName, a.fileCount), stringResource(R.string.accept)
            ) { onAnswer(a, it) }
        }
    }
}

@Composable
private fun Connect(state: TvState, onOwnWifi: () -> Unit, onHonor: () -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    FocusFirst(focus)

    Column(modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.tv_title),
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold
        )
        val own = state.ownWifi
        val address = own?.address ?: state.address
        val url = if (address != null && state.page != null) "http://$address:${state.page}" else null
        when {
            state.serverFailed -> Text(stringResource(R.string.tv_server_failed))
            own != null && url != null -> {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.tv_join), fontWeight = FontWeight.Bold)
                        QrCode(wifiQr(own), Modifier.size(150.dp))
                        Text(
                            stringResource(R.string.tv_join_detail, own.name, own.password),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.tv_open_page), fontWeight = FontWeight.Bold)
                        QrCode(url, Modifier.size(150.dp))
                        Text(stringResource(R.string.tv_or_type), style = MaterialTheme.typography.bodySmall)
                        Text(url, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    }
                }
            }

            url != null -> Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                QrCode(url, Modifier.size(190.dp))
                Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.tv_same_wifi))
                    Text(stringResource(R.string.tv_scan))
                    Text(stringResource(R.string.tv_or_type))
                    Text(url, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }

            state.address == null && own == null -> Text(
                stringResource(if (state.hasWifi) R.string.tv_no_network else R.string.tv_no_wifi_hw)
            )
        }
        if (state.offered > 0) Text(stringResource(R.string.tv_offering, state.offered))

        if (state.hasWifi) {
            FocusCard(onOwnWifi, Modifier.fillMaxWidth().focusRequester(focus)) {
                Text(
                    stringResource(
                        when {
                            state.makingWifi -> R.string.tv_making_wifi
                            own != null -> R.string.tv_stop_wifi
                            else -> R.string.tv_make_wifi
                        }
                    ), Modifier.padding(16.dp)
                )
            }
        }
        when (state.honor) {
            Honor.NO_BLUETOOTH -> Note(R.string.tv_honor_none)
            Honor.UNSUPPORTED -> Note(R.string.tv_honor_unsupported)
            else -> FocusCard(onHonor, Modifier.fillMaxWidth()) {
                Text(
                    stringResource(if (state.honor == Honor.ON) R.string.tv_honor_on else R.string.tv_honor_off),
                    Modifier.padding(16.dp)
                )
            }
        }
    }
}

@Composable
private fun Note(text: Int) = Text(
    stringResource(text), style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
private fun Files(state: TvState, modifier: Modifier, onOpen: (TvFile) -> Unit, onDelete: (TvFile) -> Unit) {
    val context = LocalContext.current
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.tv_files), style = MaterialTheme.typography.headlineSmall)
        state.incoming?.let {
            if (it.failed) {
                Text(stringResource(R.string.tv_receive_failed, it.name))
            } else {
                Text(
                    stringResource(R.string.tv_receiving, it.name, it.percent),
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator({ it.percent / 100f }, Modifier.fillMaxWidth())
            }
        }
        if (state.files.isEmpty() && state.incoming == null) Text(stringResource(R.string.tv_no_files))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.files, key = { it.uri.toString() }) { f ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FocusCard({ onOpen(f) }, Modifier.weight(1f)) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                Formatter.formatShortFileSize(context, f.size),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    FocusCard({ onDelete(f) }) {
                        Text(stringResource(R.string.tv_delete), Modifier.padding(horizontal = 16.dp, vertical = 20.dp))
                    }
                }
            }
        }
    }
}

/** Puts the remote on something straight away, even if the TV thinks it has a touchscreen. */
@Composable
private fun FocusFirst(focus: FocusRequester) {
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        input.requestInputMode(InputMode.Keyboard)
        runCatching { focus.requestFocus() }
    }
}

/** A card that is easy to spot from the sofa when the remote is on it. */
@Composable
fun FocusCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Card(
        onClick = onClick, modifier = modifier, interactionSource = source,
        border = BorderStroke(3.dp, if (focused) Color.White else Color.Transparent),
        colors = CardDefaults.cardColors(
            containerColor = if (focused) Color(0xFF2456D6) else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (focused) Color.White else MaterialTheme.colorScheme.onSurface
        )
    ) { content() }
}

@Composable
private fun Ask(question: String, yes: String, onAnswer: (Boolean) -> Unit) {
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(question) },
        confirmButton = {
            FocusCard({ onAnswer(true) }) { Text(yes, Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) }
        },
        dismissButton = {
            FocusCard({ onAnswer(false) }, Modifier.focusRequester(focus)) {
                Text(stringResource(android.R.string.cancel), Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
            }
            FocusFirst(focus)
        }
    )
}

@Composable
private fun Viewer(file: TvFile) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        if (failed) {
            Text(stringResource(R.string.tv_cant_play), color = Color.White)
        } else if (file.type.startsWith("image/")) {
            var picture by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(file) {
                picture = withContext(Dispatchers.IO) {
                    try {
                        ImageDecoder.decodeBitmap(
                            ImageDecoder.createSource(context.contentResolver, file.uri)
                        ) { decoder, info, _ ->
                            // TVs have little memory: 1920 wide is all the app's screen can show.
                            val longest = maxOf(info.size.width, info.size.height)
                            decoder.setTargetSampleSize((longest / 1920).coerceAtLeast(1))
                        }.asImageBitmap()
                    } catch (e: Exception) {
                        null
                    }
                }
                failed = picture == null
            }
            picture?.let { Image(it, file.name, Modifier.fillMaxSize()) }
        } else {
            AndroidView(
                factory = { c ->
                    VideoView(c).apply {
                        setMediaController(MediaController(c).also { it.setAnchorView(this) })
                        setOnErrorListener { _, _, _ -> failed = true; true }
                        setOnPreparedListener { start() }
                        setVideoURI(file.uri)
                        requestFocus()
                    }
                },
                onRelease = { it.stopPlayback() }
            )
        }
    }
}
