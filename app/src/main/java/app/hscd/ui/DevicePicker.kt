package app.hscd.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hscd.models.DiscoveredDevice
import app.hscd.utils.Brands
import kotlinx.coroutines.delay

private const val LEAVE_MS = 250

/** Round pictures of the phones nearby. They pop in when found and pop out when out of reach. */
@Composable
fun DevicePicker(
    devices: List<DiscoveredDevice>, onPick: (DiscoveredDevice) -> Unit, modifier: Modifier = Modifier
) {
    // Also holds phones that are just leaving, so there is something to animate.
    val shown = remember { mutableStateListOf<DiscoveredDevice>() }
    LaunchedEffect(devices) {
        for (d in devices) {
            val i = shown.indexOfFirst { it.id == d.id }
            if (i < 0) shown.add(d) else shown[i] = d
        }
        delay(LEAVE_MS + 100L)
        shown.removeAll { s -> devices.none { it.id == s.id } }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(96.dp),
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(shown, key = { it.id }) { device ->
            val present = devices.any { it.id == device.id }
            val state = remember { MutableTransitionState(false) }
            state.targetState = present
            AnimatedVisibility(
                visibleState = state,
                modifier = Modifier.animateItem(),
                enter = fadeIn() + scaleIn(
                    spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), initialScale = 0.2f
                ),
                exit = fadeOut(tween(LEAVE_MS)) + scaleOut(tween(LEAVE_MS), targetScale = 0.2f),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = present) { onPick(device) }
                        .padding(8.dp)
                ) {
                    DeviceAvatar(device.brand)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        device.name,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (device.isHscd && device.brand != "HSCD") {
                        Text(
                            "HSCD",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private fun brandColor(brand: String?) = when (brand) {
    null -> Color(0xFF6B7280)
    "HSCD" -> Color(0xFFC4623F)
    else -> Color(Brands.byName(brand)?.color ?: 0xFF3F5BD9)
}

/** A phone with the brand below it, or a plug when we can't tell what the device is. */
@Composable
fun DeviceAvatar(brand: String?) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(brandColor(brand))
    ) {
        if (brand == null) {
            Canvas(Modifier.size(36.dp)) { plug() }
        } else {
            Canvas(Modifier.size(width = 18.dp, height = 28.dp)) { phone() }
            Spacer(Modifier.height(3.dp))
            Text(
                brand.uppercase(), color = Color.White,
                fontSize = when {
                    brand.length <= 8 -> 10.sp
                    brand.length <= 10 -> 8.5.sp
                    else -> 7.sp
                },
                lineHeight = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
            )
        }
    }
}

private fun DrawScope.phone() {
    val w = 2.dp.toPx()
    val at = Offset(w / 2, w / 2)
    val s = Size(size.width - w, size.height - w)
    val r = CornerRadius(3.5.dp.toPx())
    drawRoundRect(Color.White.copy(alpha = 0.35f), at, s, r)
    drawRoundRect(Color.White, at, s, r, style = Stroke(w))
}

private fun DrawScope.plug() {
    val u = size.width / 24f
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
        Color.White, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), 2.4f * u, StrokeCap.Round
    )
    line(8.5f, 2.5f, 8.5f, 8f)
    line(15.5f, 2.5f, 15.5f, 8f)
    drawRoundRect(Color.White, Offset(4.5f * u, 8f * u), Size(15f * u, 4f * u), CornerRadius(1f * u))
    drawArc(Color.White, 0f, 180f, true, Offset(5.5f * u, 5.5f * u), Size(13f * u, 12f * u))
    line(12f, 17f, 12f, 22f)
}
