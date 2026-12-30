package app.hscd.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * Clawd delivering a file, drawn as a pure function of time so any frame can be redrawn at will.
 *
 * Distances are in "pixels" of the pixel art: the scene is always [SCENE_W] wide.
 */
const val SCENE_W = 64f
const val SCENE_H = 36f

/** Clawd has picked up the file and is sitting in the car, ready to go. */
const val LOADED_AT = 2.1f

/** Seconds after setting off by which the car is out of sight and the smoke has cleared. */
const val DRIVE_OFF_TIME = 3.2f

private const val ROAD_Y = 29f
private const val CAR_X = 27f
private const val CAR_W = 25f
private const val FILE_X = 6f

private val Clay = Color(0xFFD97757)
private val ClayDark = Color(0xFFB95C3F)
private val Ink = Color(0xFF1E1B18)
private val CarBlue = Color(0xFF2F6BFF)
private val CarBlueDark = Color(0xFF1F4DC4)
private val Paper = Color(0xFFFFFDF7)
private val PaperLine = Color(0xFFB9C4DA)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun ramp(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
private fun smooth(t: Float) = t * t * (3 - 2 * t)

/** How far the car has moved [t] seconds after setting off: a little squat back, then gone. */
private fun driven(t: Float): Float {
    if (t <= 0f) return 0f
    val squat = -1.6f * sin(ramp(t, 0f, 0.45f) * PI.toFloat())
    val go = max(0f, t - 0.35f)
    return squat + 34f * go.pow(2.2f)
}

private fun returning(t: Float) = 45f * (1f - ramp(t, 0f, 1.6f)).pow(2)

/**
 * @param loadT seconds since the file was handed to Clawd
 * @param driveT seconds since he set off, or null while he is still waiting
 * @param returnT seconds since the delivery failed and he turned back, or null
 */
fun DrawScope.drawClawdScene(loadT: Float, driveT: Float?, returnT: Float?, night: Boolean) {
    val u = size.width / SCENE_W
    val top = size.height - SCENE_H * u

    fun px(x: Float, y: Float, w: Float, h: Float, c: Color, r: Float = 0f) = drawRoundRect(
        c, Offset(x * u, top + y * u), Size(w * u, h * u), CornerRadius(r * u)
    )

    fun dot(x: Float, y: Float, r: Float, c: Color) =
        drawCircle(c, r * u, Offset(x * u, top + y * u))

    fun drawCar(x: Float, dip: Float, spin: Float) = car(::px, ::dot, x, dip, spin)

    fun file(x: Float, y: Float) {
        px(x, y, 5f, 6.4f, Paper, 0.5f)
        px(x + 3.4f, y, 1.6f, 1.6f, PaperLine)
        for (i in 0..2) px(x + 0.9f, y + 2.4f + i * 1.2f, 3.2f, 0.55f, PaperLine)
    }

    /** [x] is his left edge and [y] the ground under his feet. He is 11 wide and 8 tall. */
    fun clawd(x: Float, y: Float, step: Float, armsUp: Float, blink: Boolean, sad: Boolean) {
        for ((i, lx) in listOf(1.6f, 3.6f, 6.6f, 8.6f).withIndex()) {
            val lift = max(0f, sin(step + if (i % 2 == 0) 0f else PI.toFloat())) * 0.9f
            px(x + lx, y - 2.2f, 1f, 2.2f - lift, ClayDark)
        }
        px(x + 1f, y - 8f, 9f, 6f, Clay)
        val armY = y - lerp(5f, 8.6f, armsUp)
        px(x - 0.2f, armY, 1.3f, 2f + armsUp * 1.2f, Clay)
        px(x + 9.9f, armY, 1.3f, 2f + armsUp * 1.2f, Clay)
        val eyeH = if (blink) 0.4f else 1.6f
        for (ex in listOf(3f, 7f)) {
            px(x + ex, y - 6.4f + (1.6f - eyeH) / 2, 1f, eyeH, Ink)
        }
        if (sad) px(x + 4.6f, y - 3.9f, 1.8f, 0.5f, Ink)
    }

    // ---- road ----
    val road = if (night) Color(0xFF3A3F4B) else Color(0xFF8D94A3)
    px(0f, ROAD_Y, SCENE_W, SCENE_H - ROAD_Y, road)
    for (i in 0..5) px(2f + i * 11f, ROAD_Y + 3.4f, 6f, 0.7f, Color.White.copy(alpha = 0.55f))

    val away = driveT != null
    val carX = CAR_X + when {
        returnT != null && driveT != null -> min(returning(returnT), driven(driveT))
        driveT != null -> driven(driveT)
        else -> 0f
    }
    val engineOn = loadT > 1.75f && returnT == null
    val shake = if (engineOn) sin(loadT * 46f) * (if (away) 0.28f else 0.14f) else 0f

    // ---- smoke, behind the car ----
    clipRect {
        fun puff(seed: Int, age: Float, life: Float, x: Float, y: Float, big: Float) {
            if (age < 0f || age > life) return
            val k = age / life
            // Fixed pseudo-random spread, so a puff keeps its shape from frame to frame.
            val a = abs(sin(seed * 12.9898f) * 43758.547f) % 1f
            val b = abs(sin(seed * 78.233f) * 12543.123f) % 1f
            val shade = if (night) lerp(0.62f, 0.80f, a) else lerp(0.60f, 0.78f, a)
            dot(
                x - k * (3f + 5f * b) * big,
                y - k * (2f + 7f * a) * big,
                lerp(0.7f, 1.9f + 1.6f * b, 1f - (1f - k).pow(2)) * big,
                Color(shade, shade, shade, alpha = 0.80f * (1f - k).pow(1.3f))
            )
        }

        // Ticking over at the kerb.
        val idleEnd = if (away) loadT - driveT!! else loadT
        val every = 0.22f
        var n = max(0, ((loadT - 1.3f - 1.75f) / every).toInt())
        while (true) {
            val born = 1.75f + n * every
            if (born > loadT || born > idleEnd) break
            if (returnT == null || away) puff(n, loadT - born, 1.3f, CAR_X - 0.5f, 27f, 0.75f)
            n++
        }
        // Flooring it.
        if (away) {
            for (i in 0 until 60) {
                val born = 0.05f + i * 0.022f
                val x = CAR_X + driven(born)
                if (x > SCENE_W + 4f) break
                puff(100 + i, driveT!! - born, 1.7f, x, 27.2f, 1.45f)
            }
        }
    }

    // ---- speed lines ----
    if (away && returnT == null && driveT!! in 0.6f..1.7f) {
        for (i in 0..3) {
            px(carX - 12f - i * 3f, 16f + i * 3.1f, 8f + i, 0.5f, Color.White.copy(alpha = 0.6f))
        }
    }

    // ---- Clawd on foot: grab the file, run to the car, jump in ----
    // Bringing a file back is the same thing played backwards, once the car has stopped.
    val homeT = returnT?.let { it - if (away) 1.8f else 0.5f }
    val footT = if (homeT != null && homeT > 0f) max(0f, LOADED_AT - homeT * 0.8f) else loadT
    val sad = returnT != null
    val lift = smooth(ramp(footT, 0.35f, 0.7f))
    val walk = ramp(footT, 0.75f, 1.35f)
    val hop = ramp(footT, 1.35f, 1.75f)
    val seatX = CAR_X + 9f
    val seatY = ROAD_Y - 5f
    val inCar = hop >= 1f

    if (!inCar) {
        // The empty car is in front of him only once he is dropping into the seat.
        val standX = FILE_X + 7f
        val footX = lerp(standX, CAR_X - 9f, walk)
        val x = lerp(footX, seatX, smooth(hop))
        val y = lerp(ROAD_Y, seatY, hop) - 9f * sin(hop * PI.toFloat())
        if (hop < 0.6f) drawCar( carX, 0f, 0f)
        val reach = if (footT < 0.35f) smooth(ramp(footT, 0.1f, 0.35f)) * -2.5f else -2.5f * (1 - lift)
        val step = if (walk > 0f && walk < 1f) footT * 26f else 0f
        clawd(x + reach, y, step, lift, blink = false, sad = sad)
        val fx = lerp(FILE_X, x + 3f, lift)
        val fy = lerp(ROAD_Y - 6.4f, y - 15f, lift)
        file(fx, fy)
        if (hop >= 0.6f) drawCar( carX, 0f, 0f)
    } else if (carX < SCENE_W + 2f) {
        val settle = 1f - ramp(footT, 1.75f, 2.0f)
        val dip = shake + settle * 0.9f
        file(carX + 2.6f, ROAD_Y - 11.4f + dip)
        clawd(
            carX + 9f, seatY + dip, 0f, armsUp = 0f,
            blink = loadT % 2.6f > 2.45f, sad = sad
        )
        val spin = carX * 20f
        // Nose lifts as he floors it.
        val wheelie = if (away && returnT == null) -7f * sin(ramp(driveT!!, 0.25f, 1.0f) * PI.toFloat()) else 0f
        rotate(wheelie, Offset((carX + 5f) * u, top + ROAD_Y * u)) {
            drawCar( carX, dip, spin)
        }
    }
}

private fun car(
    px: (Float, Float, Float, Float, Color, Float) -> Unit,
    dot: (Float, Float, Float, Color) -> Unit,
    x: Float, dip: Float, spin: Float
) {
    val y = ROAD_Y + dip
    // windscreen
    px(x + 19.4f, y - 12f, 0.9f, 4.5f, Color(0xFF9CC7FF), 0f)
    // body
    px(x, y - 8f, CAR_W, 5.6f, CarBlue, 1.2f)
    px(x, y - 4.2f, CAR_W, 1.8f, CarBlueDark, 0.8f)
    px(x + 7.6f, y - 7f, 0.4f, 3.6f, CarBlueDark, 0f)
    px(x + 18.6f, y - 7f, 0.4f, 3.6f, CarBlueDark, 0f)
    px(x + 16f, y - 6.4f, 1.8f, 0.6f, CarBlueDark, 0f)
    // lights and exhaust
    px(x + CAR_W - 1.4f, y - 6.8f, 1.4f, 1.6f, Color(0xFFFFE08A), 0.3f)
    px(x, y - 6.8f, 1f, 1.6f, Color(0xFFFF5D5D), 0.3f)
    px(x - 1.4f, y - 2.8f, 2f, 0.9f, Color(0xFF6B7280), 0.2f)
    // wheels stay on the road while the body shakes
    for (wx in listOf(x + 5.4f, x + 19.6f)) {
        dot(wx, ROAD_Y - 2.4f, 2.7f, Ink)
        dot(wx, ROAD_Y - 2.4f, 1.3f, Color(0xFFD6DAE3))
        val a = spin * PI.toFloat() / 180f
        dot(wx + cos(a) * 0.7f, ROAD_Y - 2.4f + sin(a) * 0.7f, 0.4f, Ink)
    }
}
