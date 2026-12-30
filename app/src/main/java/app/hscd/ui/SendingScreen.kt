package app.hscd.ui

import app.hscd.utils.Diag
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hscd.R
import app.hscd.utils.SendPhase
import app.hscd.utils.SendState

@Composable
fun SendingScreen(state: SendState, onCancel: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(state)

    var now by remember(state.taskId) { mutableFloatStateOf(0f) }
    var driveAt by remember(state.taskId) { mutableStateOf<Float?>(null) }
    var returnAt by remember(state.taskId) { mutableStateOf<Float?>(null) }

    LaunchedEffect(state.taskId) {
        var start = -1L
        while (true) {
            withFrameNanos { frame ->
                if (start < 0) start = frame
                now = (frame - start) / 1e9f
                // He leaves when the file really starts moving, but never before he's in the car.
                val phase = latest.phase
                if (driveAt == null && now >= LOADED_AT &&
                    (phase == SendPhase.SENDING || phase == SendPhase.DONE)
                ) {
                    driveAt = now
                }
                if (returnAt == null && phase == SendPhase.FAILED && now >= LOADED_AT) {
                    // If he's on his way out, let him get off screen before he turns round.
                    val left = driveAt
                    if (left == null || now - left > 1.8f) returnAt = now
                }
            }
        }
    }

    // Small files finish before Clawd is out of the drive; let him leave first.
    val delivered = state.phase == SendPhase.DONE && driveAt?.let { now - it > DRIVE_OFF_TIME } == true
    val failed = state.phase == SendPhase.FAILED
    val night = isSystemInDarkTheme()

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .systemBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(SCENE_W / SCENE_H)
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (night) Color(0xFF1A2236) else Color(0xFFDDE8F7))
                    .clearAndSetSemantics { }
            ) {
                drawClawdScene(now, driveAt?.let { now - it }, returnAt?.let { now - it }, night)
            }

            Spacer(Modifier.height(32.dp))
            Text(
                text = when {
                    delivered -> stringResource(R.string.sending_done, state.target)
                    state.declined -> stringResource(R.string.sending_declined, state.target)
                    failed -> stringResource(R.string.sending_failed)
                    state.phase == SendPhase.CONNECTING ->
                        stringResource(R.string.sending_connecting, state.target)

                    state.phase == SendPhase.WAITING ->
                        stringResource(R.string.sending_waiting, state.target)

                    else -> stringResource(R.string.sending_to, state.target)
                },
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(16.dp))
            when {
                failed -> Text(
                    if (state.declined) stringResource(R.string.sending_declined_desc)
                    else state.error.orEmpty(),
                    textAlign = TextAlign.Center
                )
                delivered -> {}
                state.phase >= SendPhase.SENDING && state.total > 0 -> {
                    LinearProgressIndicator(
                        progress = { (state.sent.toFloat() / state.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(
                            R.string.sending_progress,
                            Formatter.formatShortFileSize(context, state.sent),
                            Formatter.formatShortFileSize(context, state.total)
                        )
                    )
                }

                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            Spacer(Modifier.height(32.dp))
            if (delivered || failed) {
                if (failed && !state.declined) {
                    OutlinedButton(onClick = { Diag.share(context) }) {
                        Text(stringResource(R.string.share_report))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Button(onClick = onClose) { Text(stringResource(R.string.close)) }
            } else if (state.phase != SendPhase.DONE) {
                OutlinedButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) }
            }
        }
    }
}
