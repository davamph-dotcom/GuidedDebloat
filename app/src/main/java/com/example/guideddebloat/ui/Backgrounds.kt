package com.example.guideddebloat.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.example.guideddebloat.ui.theme.BackgroundStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Quattro sfondi selezionabili in Aspetto. Tutti disegnati in Compose (Canvas/Box),
 * nessun asset esterno. I colori seguono palette/dynamic color.
 * @param animate false = fotogramma statico (toggle utente o operazione pesante in corso).
 */
@Composable
fun AppBackground(style: BackgroundStyle, dark: Boolean, animate: Boolean) {
    when (style) {
        BackgroundStyle.MINIMALE -> MinimaleBackground(dark)
        BackgroundStyle.CERCHI -> CerchiBackground(dark, animate)
        BackgroundStyle.TECH -> TechBackground(dark, animate)
        BackgroundStyle.PS2NERD -> Ps2NerdBackground(dark, animate)
    }
}

/**
 * Tinte sature per gli sfondi: in tema scuro primary/secondary sono quasi
 * bianchi (testo), quindi si usano i container colorati; in chiaro i container
 * vetro sono bianchi e si usano primary/secondary/tertiary. Un pizzico di
 * azzurro/viola/verde acqua garantisce il carattere tech con ogni palette.
 */
@Composable
private fun backgroundTints(dark: Boolean): List<Color> {
    val cs = MaterialTheme.colorScheme
    val base = if (dark) listOf(cs.primaryContainer, cs.secondaryContainer, cs.tertiaryContainer)
        else listOf(cs.primary, cs.secondary, cs.tertiary)
    val character = listOf(Color(0xFF2E6BFF), Color(0xFF8B5CF6), Color(0xFF00BFA6))
    return base.mapIndexed { i, c -> lerp(c.copy(alpha = 1f), character[i], 0.45f) }
}

@Composable
private fun MinimaleBackground(dark: Boolean) {
    val base = MaterialTheme.colorScheme.background
    val tint = MaterialTheme.colorScheme.primaryContainer
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(
                    if (dark) base else tint.copy(alpha = 0.35f),
                    base,
                    base,
                )
            )
        )
    )
}

@Composable
private fun CerchiBackground(dark: Boolean, animate: Boolean) {
    val tints = backgroundTints(dark)
    // SuiteMotion anti-laggata: stato letto solo in fase di disegno
    // (Canvas), niente recomposition ne' blur ricalcolato a ogni frame.
    val driftState: androidx.compose.runtime.State<Float>
    val drift2State: androidx.compose.runtime.State<Float>
    if (animate) {
        val transition = rememberInfiniteTransition(label = "sfondo")
        driftState = transition.animateFloat(
            0f, 1f, infiniteRepeatable(tween(9000), RepeatMode.Reverse), label = "drift")
        drift2State = transition.animateFloat(
            1f, 0f, infiniteRepeatable(tween(12000), RepeatMode.Reverse), label = "drift2")
    } else {
        driftState = remember { mutableFloatStateOf(0.35f) }
        drift2State = remember { mutableFloatStateOf(0.6f) }
    }
    Canvas(Modifier.fillMaxSize()) {
        val drift = driftState.value
        val drift2 = drift2State.value
        drawRect(
            Brush.linearGradient(
                if (dark) listOf(Color(0xFF0D1526), Color(0xFF221335), Color(0xFF0B2A26))
                else listOf(Color(0xFFDCE9FF), Color(0xFFF3E8FF), Color(0xFFDFF7EE))
            )
        )
        fun glow(cx: Float, cy: Float, r: Float, color: Color, alpha: Float) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(color.copy(alpha = alpha), Color.Transparent),
                    center = Offset(cx, cy), radius = r,
                ),
                radius = r, center = Offset(cx, cy),
            )
        }
        val unit = minOf(size.width, size.height)
        glow(
            size.width * (0.08f + drift * 0.10f),
            size.height * (0.16f + drift2 * 0.12f),
            unit * (0.55f + drift * 0.08f), tints[0], 0.42f,
        )
        glow(
            size.width * (0.96f - drift * 0.10f),
            size.height * (0.42f + drift2 * 0.10f),
            unit * (0.60f + drift2 * 0.08f), tints[1], 0.38f,
        )
        glow(
            size.width * (0.14f + drift2 * 0.10f),
            size.height * (0.94f - drift * 0.10f),
            unit * (0.58f + drift * 0.07f), tints[2], 0.38f,
        )
    }
}

/** Torre di cristallo: posizione/larghezza/altezza relative, profondità 0..1, tinta. */
private data class Tower(
    val x: Float, val width: Float, val height: Float,
    val depth: Float, val tint: Int, val seed: Float,
)

private val techTowers = listOf(
    Tower(0.04f, 0.11f, 0.36f, 0.45f, 0, 0.0f),
    Tower(0.16f, 0.075f, 0.56f, 0.80f, 1, 1.3f),
    Tower(0.27f, 0.13f, 0.30f, 0.35f, 2, 2.6f),
    Tower(0.40f, 0.085f, 0.68f, 1.00f, 0, 3.9f),
    Tower(0.52f, 0.14f, 0.44f, 0.60f, 1, 5.2f),
    Tower(0.65f, 0.075f, 0.76f, 0.92f, 2, 0.7f),
    Tower(0.76f, 0.12f, 0.34f, 0.42f, 0, 2.0f),
    Tower(0.88f, 0.085f, 0.60f, 0.75f, 1, 3.3f),
    Tower(0.97f, 0.10f, 0.40f, 0.52f, 2, 4.6f),
).sortedBy { it.depth }

/**
 * "Tech geometrico" (v1.1): disegno originale ispirato alle schermate di avvio
 * delle console anni 2000, ma ANIMATO in modo percepibile: la camera orbita
 * piano (parallasse tra piani), le torri di cristallo crescono e respirano in
 * altezza con fasi sfalsate, lampi di luce scorrono sulle facce, i cristalli
 * in cima pulsano, particelle luminose salgono, l'alone centrale respira e la
 * griglia del piano scorre verso chi guarda. Facce con gradienti = volume,
 * non solo wireframe. Ciclo 48s senza salti; aggiornamento a ~30 fps per non
 * rubare CPU alla trascrizione. Nessun asset o marchio di terzi.
 */
@Composable
private fun TechBackground(dark: Boolean, animate: Boolean) {
    val tints = backgroundTints(dark)
    var phase by remember { mutableFloatStateOf(0.18f) }
    LaunchedEffect(animate) {
        if (!animate) {
            phase = 0.18f
            return@LaunchedEffect
        }
        var startMs = -1L
        var lastMs = 0L
        while (true) {
            withFrameMillis { frameMs ->
                if (startMs < 0L) startMs = frameMs
                if (frameMs - lastMs >= 33L) {
                    lastMs = frameMs
                    phase = ((frameMs - startMs) % 48_000L) / 48_000f
                }
            }
        }
    }

    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val angle = phase * 2f * PI.toFloat()
        // Camera che orbita: spostamento orizzontale e orizzonte che respira.
        val camX = sin(angle) * w * 0.035f
        val horizon = h * (0.79f + sin(angle * 2f) * 0.008f)

        // Cielo profondo / perla
        drawRect(
            Brush.verticalGradient(
                if (dark) listOf(Color(0xFF01020A), Color(0xFF061233), Color(0xFF0B2266), Color(0xFF03061C))
                else listOf(Color(0xFFF7FAFF), Color(0xFFDDEBFF), Color(0xFFC4D9F8), Color(0xFFF2F7FF))
            )
        )
        // Alone centrale pulsante
        val haloPulse = 0.5f + 0.5f * sin(angle * 3f)
        val haloCenter = Offset(w * 0.5f + camX * 0.4f, h * 0.40f)
        val haloRadius = w * (0.62f + haloPulse * 0.16f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    tints[0].copy(alpha = (if (dark) 0.34f else 0.22f) + haloPulse * 0.12f),
                    tints[1].copy(alpha = if (dark) 0.14f else 0.08f),
                    Color.Transparent,
                ),
                center = haloCenter, radius = haloRadius,
            ),
            radius = haloRadius, center = haloCenter,
        )
        // Fasci di luce diagonali che ruotano lentissimi dal centro
        for (i in 0 until 3) {
            val beamAngle = angle * 0.5f + i * (2f * PI.toFloat() / 3f)
            val bx = haloCenter.x + cos(beamAngle) * w * 0.85f
            val by = haloCenter.y + sin(beamAngle) * h * 0.55f
            val spread = w * 0.10f
            path.reset()
            path.moveTo(haloCenter.x, haloCenter.y)
            path.lineTo(bx - spread, by)
            path.lineTo(bx + spread, by)
            path.close()
            drawPath(path, tints[i % 3].copy(alpha = if (dark) 0.05f else 0.04f))
        }
        // Nebbia di profondità: bande ellittiche che derivano
        for (i in 0 until 3) {
            val fogY = h * (0.30f + i * 0.18f) + sin(angle * 2f + i * 2.1f) * h * 0.012f
            val fogX = w * (0.5f + sin(angle + i * 2.4f) * 0.22f)
            drawOval(
                brush = Brush.radialGradient(
                    listOf(tints[i % 3].copy(alpha = if (dark) 0.13f else 0.10f), Color.Transparent),
                    center = Offset(fogX, fogY), radius = w * 0.55f,
                ),
                topLeft = Offset(fogX - w * 0.55f, fogY - h * 0.07f),
                size = Size(w * 1.1f, h * 0.14f),
            )
        }

        // Torri, dalle più lontane alle più vicine
        for (t in techTowers) {
            val color = tints[t.tint]
            // Respiro in altezza, fase sfalsata per torre: crescita percepibile
            val breathe = 0.86f + 0.14f * sin(angle * 2f + t.seed * 2f)
            val tw = w * t.width * (0.62f + t.depth * 0.55f)
            val th = h * t.height * (0.66f + t.depth * 0.50f) * breathe
            // Parallasse: le torri vicine si muovono più delle lontane
            val x0 = w * t.x - tw / 2f + camX * (0.25f + t.depth * 1.15f)
            val yTop = horizon - th
            val dx = tw * (0.34f + 0.10f * sin(angle + t.seed)) // orbita: la faccia laterale si apre/chiude
            val dy = -tw * 0.30f
            val depthAlpha = 0.45f + t.depth * 0.60f
            val frontTop = if (dark) 0.52f else 0.46f
            val frontBottom = if (dark) 0.10f else 0.14f

            // Riflesso sul piano
            path.reset()
            path.moveTo(x0, horizon)
            path.lineTo(x0 + tw, horizon)
            path.lineTo(x0 + tw * 0.92f, horizon + th * 0.30f)
            path.lineTo(x0 + tw * 0.08f, horizon + th * 0.30f)
            path.close()
            drawPath(
                path,
                Brush.verticalGradient(
                    listOf(color.copy(alpha = 0.20f * depthAlpha), Color.Transparent),
                    startY = horizon, endY = horizon + th * 0.30f,
                ),
            )

            // Faccia frontale con volume (gradiente verticale)
            path.reset()
            path.moveTo(x0, horizon); path.lineTo(x0, yTop)
            path.lineTo(x0 + tw, yTop); path.lineTo(x0 + tw, horizon); path.close()
            drawPath(
                path,
                Brush.verticalGradient(
                    listOf(
                        lerp(color, Color.White, if (dark) 0.28f else 0.18f)
                            .copy(alpha = frontTop * depthAlpha),
                        color.copy(alpha = frontBottom * depthAlpha),
                    ),
                    startY = yTop, endY = horizon,
                ),
            )
            // Faccia laterale in ombra
            path.reset()
            path.moveTo(x0 + tw, yTop); path.lineTo(x0 + tw + dx, yTop + dy)
            path.lineTo(x0 + tw + dx, horizon + dy); path.lineTo(x0 + tw, horizon); path.close()
            drawPath(path, color.copy(alpha = (if (dark) 0.20f else 0.26f) * depthAlpha))
            val sideWire = lerp(color, Color.White, 0.35f)
                .copy(alpha = (if (dark) 0.55f else 0.45f) * depthAlpha)
            drawPath(path, sideWire, style = Stroke(width = 1.3f))
            // Faccia superiore chiara (luce dall'alto)
            path.reset()
            path.moveTo(x0, yTop); path.lineTo(x0 + dx, yTop + dy)
            path.lineTo(x0 + tw + dx, yTop + dy); path.lineTo(x0 + tw, yTop); path.close()
            drawPath(
                path,
                lerp(color, Color.White, if (dark) 0.55f else 0.35f)
                    .copy(alpha = (if (dark) 0.42f else 0.50f) * depthAlpha),
            )
            val wire = lerp(color, Color.White, if (dark) 0.55f else 0.15f)
                .copy(alpha = (if (dark) 0.85f else 0.65f) * depthAlpha)
            drawPath(path, wire, style = Stroke(width = 1.5f))
            // Contorno frontale
            path.reset()
            path.moveTo(x0, horizon); path.lineTo(x0, yTop)
            path.lineTo(x0 + tw, yTop); path.lineTo(x0 + tw, horizon); path.close()
            drawPath(path, wire, style = Stroke(width = 1.6f))
            // Strisce verticali interne: struttura del cristallo
            for (s in 1..2) {
                val sx = x0 + tw * s / 3f
                drawLine(
                    color.copy(alpha = 0.28f * depthAlpha),
                    Offset(sx, yTop + th * 0.04f), Offset(sx, horizon),
                    strokeWidth = 1f,
                )
            }
            // Lampo di luce che scorre sulla faccia frontale
            val sweep = (phase * 3f + t.seed * 0.37f) % 1f
            val sweepX = x0 + tw * sweep
            val sweepAlpha = sin(sweep * PI.toFloat()).coerceIn(0f, 1f)
            drawLine(
                Color.White.copy(alpha = (if (dark) 0.50f else 0.45f) * sweepAlpha * depthAlpha),
                Offset(sweepX, yTop + th * 0.02f), Offset(sweepX - tw * 0.12f, horizon),
                strokeWidth = tw * 0.10f,
            )

            // Cristallo in cima: galleggia e pulsa con alone
            val cx = x0 + tw / 2f + dx / 2f
            val cy = yTop + dy - th * 0.055f + sin(angle * 3f + t.seed * 3f) * h * 0.008f
            val pulse = 0.85f + 0.30f * (0.5f + 0.5f * sin(angle * 4f + t.seed * 4f))
            val r = tw * 0.17f * pulse
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(color.copy(alpha = 0.55f * depthAlpha), Color.Transparent),
                    center = Offset(cx, cy), radius = r * 3.2f,
                ),
                radius = r * 3.2f, center = Offset(cx, cy),
            )
            path.reset()
            path.moveTo(cx, cy - r); path.lineTo(cx + r * 0.68f, cy)
            path.lineTo(cx, cy + r); path.lineTo(cx - r * 0.68f, cy); path.close()
            drawPath(
                path,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.95f), color.copy(alpha = 0.75f)),
                    startY = cy - r, endY = cy + r,
                ),
            )
            drawPath(path, wire, style = Stroke(width = 1.2f))
        }

        // Piano: griglia prospettica che scorre verso chi guarda
        val gridColor = tints[0].copy(alpha = if (dark) 0.30f else 0.24f)
        for (i in 0..8) {
            val f = ((i + phase * 2f) % 9f) / 9f
            val y = horizon + (h - horizon) * f * f
            drawLine(
                gridColor.copy(alpha = gridColor.alpha * (0.25f + f)),
                Offset(0f, y), Offset(w, y), strokeWidth = 1.1f,
            )
        }
        for (i in -6..6) {
            drawLine(
                gridColor,
                Offset(w * 0.5f + camX * 0.5f + i * w * 0.045f, horizon),
                Offset(w * 0.5f + camX + i * w * 0.23f, h),
                strokeWidth = 1f,
            )
        }

        // Particelle luminose che salgono e scintillano
        for (i in 0 until 80) {
            val seedX = ((i * 137) % 100) / 100f
            val seedY = ((i * 89) % 100) / 100f
            val rise = (seedY + phase * (0.55f + (i % 5) * 0.14f)) % 1f
            val px = w * seedX + sin(angle * 2f + i * 1.3f) * w * 0.012f + camX * ((i % 4) * 0.3f)
            val py = h * (1f - rise)
            val twinkle = 0.30f + 0.70f * abs(sin(angle * 4f + i * 1.7f))
            val radius = 1.1f + (i % 4) * 0.85f
            if (i % 9 == 0) {
                // Qualche particella grande con alone
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(tints[i % 3].copy(alpha = 0.55f * twinkle), Color.Transparent),
                        center = Offset(px, py), radius = radius * 5f,
                    ),
                    radius = radius * 5f, center = Offset(px, py),
                )
            }
            drawCircle(
                color = (if (dark) Color.White else tints[i % 3])
                    .copy(alpha = (if (dark) 0.80f else 0.55f) * twinkle),
                radius = radius,
                center = Offset(px, py),
            )
        }

        // Vignettatura per leggibilità ai bordi
        drawRect(
            Brush.verticalGradient(
                listOf(
                    Color.Black.copy(alpha = if (dark) 0.22f else 0f),
                    Color.Transparent,
                    Color.Black.copy(alpha = if (dark) 0.32f else 0.05f),
                )
            )
        )
    }
}

/** Torre concentrica: anello, posizione angolare, altezza relativa, tinta, seme. */
private data class RingTower(
    val ring: Int, val angle: Float, val height: Float, val tint: Int, val seed: Float,
)

// Geometria precalcolata: 5 anelli concentrici, torri più alte verso il centro
// (come la schermata principale della console che Davide vuole evocare).
private val ps2Rings: List<Pair<Float, Int>> = listOf(
    // raggio relativo (frazione di min(w,h)) -> numero di torri
    0.10f to 6,
    0.19f to 10,
    0.29f to 14,
    0.40f to 18,
    0.52f to 22,
)
private val ps2Towers: List<RingTower> = ps2Rings.flatMapIndexed { ring, (_, count) ->
    (0 until count).map { i ->
        RingTower(
            ring = ring,
            angle = (i.toFloat() / count) * 2f * PI.toFloat() + ring * 0.37f,
            // Centrali più alte, esterne più basse, variazione per torre.
            height = (1.05f - ring * 0.17f) * (0.78f + ((i * 37 + ring * 13) % 10) / 10f * 0.45f),
            tint = (i + ring) % 3,
            seed = i * 1.31f + ring * 2.17f,
        )
    }
}

/**
 * "Stile PS2 nerd" (v1.3, chiesto da Davide): composizione CONCENTRICA come la
 * schermata principale della console — torri/prismi di cristallo traslucidi
 * disposti in anelli attorno a un centro luminoso, visti in prospettiva
 * obliqua (ellissi), camera che ruota lentamente attorno al centro, torri
 * centrali più alte che crescono/respirano, alone centrale, anelli luminosi
 * sul piano, particelle e nebbia blu profonda. Disegno originale in Canvas,
 * nessun asset o logo di terzi. Ciclo 60s, ~30 fps, geometria precalcolata.
 */
@Composable
private fun Ps2NerdBackground(dark: Boolean, animate: Boolean) {
    val tints = backgroundTints(dark)
    var phase by remember { mutableFloatStateOf(0.12f) }
    LaunchedEffect(animate) {
        if (!animate) {
            phase = 0.12f
            return@LaunchedEffect
        }
        var startMs = -1L
        var lastMs = 0L
        while (true) {
            withFrameMillis { frameMs ->
                if (startMs < 0L) startMs = frameMs
                if (frameMs - lastMs >= 33L) {
                    lastMs = frameMs
                    phase = ((frameMs - startMs) % 60_000L) / 60_000f
                }
            }
        }
    }

    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val angle = phase * 2f * PI.toFloat()
        // Centro della composizione concentrica, leggermente sopra metà schermo.
        val cx = w * 0.5f
        val cy = h * 0.47f
        val unit = minOf(w, h)
        val ellipseSquash = 0.42f // prospettiva obliqua: cerchi -> ellissi

        // Fondo blu profondo / perla
        drawRect(
            Brush.radialGradient(
                if (dark) listOf(Color(0xFF0A1E5E), Color(0xFF050F38), Color(0xFF01020A))
                else listOf(Color(0xFFFFFFFF), Color(0xFFDCEBFF), Color(0xFFB9D2F5)),
                center = Offset(cx, cy), radius = unit * 0.95f,
            )
        )
        // Alone centrale pulsante (il cuore luminoso della composizione)
        val haloPulse = 0.5f + 0.5f * sin(angle * 3f)
        val haloRadius = unit * (0.34f + haloPulse * 0.07f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color.White.copy(alpha = (if (dark) 0.55f else 0.65f) + haloPulse * 0.20f),
                    tints[0].copy(alpha = if (dark) 0.42f else 0.30f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy), radius = haloRadius,
            ),
            radius = haloRadius, center = Offset(cx, cy),
        )
        // Fasci radiali lentissimi dal centro
        for (i in 0 until 6) {
            val beamAngle = angle * 0.6f + i * (PI.toFloat() / 3f)
            val bx = cx + cos(beamAngle) * unit * 0.85f
            val by = cy + sin(beamAngle) * unit * 0.85f * ellipseSquash
            val spread = unit * 0.045f
            path.reset()
            path.moveTo(cx, cy)
            path.lineTo(bx - spread, by)
            path.lineTo(bx + spread, by)
            path.close()
            drawPath(path, tints[i % 3].copy(alpha = if (dark) 0.055f else 0.045f))
        }
        // Anelli concentrici luminosi sul piano (ellissi in prospettiva)
        for ((ring, pair) in ps2Rings.withIndex()) {
            val r = unit * pair.first * 1.55f
            val ringPulse = 0.65f + 0.35f * sin(angle * 2f - ring * 0.9f)
            drawOval(
                color = lerp(tints[ring % 3], Color.White, if (dark) 0.45f else 0.10f)
                    .copy(alpha = (if (dark) 0.50f else 0.38f) * ringPulse),
                topLeft = Offset(cx - r, cy - r * ellipseSquash),
                size = Size(r * 2f, r * 2f * ellipseSquash),
                style = Stroke(width = 1.6f),
            )
            // Anello secondario tenue appena fuori
            val r2 = r * 1.07f
            drawOval(
                color = tints[ring % 3].copy(alpha = if (dark) 0.18f else 0.14f),
                topLeft = Offset(cx - r2, cy - r2 * ellipseSquash),
                size = Size(r2 * 2f, r2 * 2f * ellipseSquash),
                style = Stroke(width = 1f),
            )
        }

        // Torri in due passaggi: prima quelle dietro il centro (sin<0), poi
        // quelle davanti, così la rotazione ha profondità senza ordinare.
        for (pass in 0..1) {
            for (t in ps2Towers) {
                val a = t.angle + angle // rotazione lenta attorno al centro
                val depthSin = sin(a)
                if ((pass == 0) != (depthSin < 0f)) continue
                val ringRadius = unit * ps2Rings[t.ring].first * 1.55f
                val baseX = cx + cos(a) * ringRadius
                val baseY = cy + depthSin * ringRadius * ellipseSquash
                val depth = 0.5f + depthSin * 0.5f // 0 dietro, 1 davanti
                val color = tints[t.tint]
                val breathe = 0.88f + 0.12f * sin(angle * 2f + t.seed * 2f)
                val tw = unit * (0.045f - t.ring * 0.004f) * (0.72f + depth * 0.55f)
                val th = unit * 0.30f * t.height * (0.70f + depth * 0.50f) * breathe
                val x0 = baseX - tw / 2f
                val yTop = baseY - th
                // Faccia laterale orientata verso l'esterno dell'anello
                val dx = tw * 0.38f * cos(a)
                val dy = -tw * 0.30f
                val alphaScale = 0.45f + depth * 0.60f

                // Riflesso ellittico alla base
                drawOval(
                    brush = Brush.radialGradient(
                        listOf(color.copy(alpha = 0.30f * alphaScale), Color.Transparent),
                        center = Offset(baseX, baseY), radius = tw * 1.5f,
                    ),
                    topLeft = Offset(baseX - tw * 1.5f, baseY - tw * 0.45f),
                    size = Size(tw * 3f, tw * 0.9f),
                )
                // Faccia frontale con volume
                path.reset()
                path.moveTo(x0, baseY); path.lineTo(x0, yTop)
                path.lineTo(x0 + tw, yTop); path.lineTo(x0 + tw, baseY); path.close()
                drawPath(
                    path,
                    Brush.verticalGradient(
                        listOf(
                            lerp(color, Color.White, if (dark) 0.35f else 0.20f)
                                .copy(alpha = (if (dark) 0.58f else 0.50f) * alphaScale),
                            color.copy(alpha = (if (dark) 0.12f else 0.16f) * alphaScale),
                        ),
                        startY = yTop, endY = baseY,
                    ),
                )
                // Faccia laterale in ombra
                path.reset()
                path.moveTo(x0 + tw, yTop); path.lineTo(x0 + tw + dx, yTop + dy)
                path.lineTo(x0 + tw + dx, baseY + dy); path.lineTo(x0 + tw, baseY); path.close()
                drawPath(path, color.copy(alpha = (if (dark) 0.22f else 0.28f) * alphaScale))
                // Faccia superiore chiara
                path.reset()
                path.moveTo(x0, yTop); path.lineTo(x0 + dx, yTop + dy)
                path.lineTo(x0 + tw + dx, yTop + dy); path.lineTo(x0 + tw, yTop); path.close()
                drawPath(
                    path,
                    lerp(color, Color.White, if (dark) 0.60f else 0.40f)
                        .copy(alpha = (if (dark) 0.48f else 0.55f) * alphaScale),
                )
                val wire = lerp(color, Color.White, if (dark) 0.60f else 0.15f)
                    .copy(alpha = (if (dark) 0.88f else 0.68f) * alphaScale)
                drawPath(path, wire, style = Stroke(width = 1.4f))
                // Contorno frontale
                path.reset()
                path.moveTo(x0, baseY); path.lineTo(x0, yTop)
                path.lineTo(x0 + tw, yTop); path.lineTo(x0 + tw, baseY); path.close()
                drawPath(path, wire, style = Stroke(width = 1.5f))
                // Lampo che scorre sulla faccia
                val sweep = (phase * 4f + t.seed * 0.29f) % 1f
                val sweepAlpha = sin(sweep * PI.toFloat()).coerceIn(0f, 1f)
                drawLine(
                    Color.White.copy(alpha = 0.45f * sweepAlpha * alphaScale),
                    Offset(x0 + tw * sweep, yTop + th * 0.03f),
                    Offset(x0 + tw * sweep - tw * 0.10f, baseY),
                    strokeWidth = tw * 0.10f,
                )
                // Cristallo pulsante sulla cima (solo anelli interni e qualche torre)
                if (t.ring <= 2 || (t.seed.toInt() % 3 == 0)) {
                    val ccx = baseX + dx / 2f
                    val ccy = yTop + dy - th * 0.06f +
                        sin(angle * 3f + t.seed * 3f) * unit * 0.006f
                    val pulse = 0.85f + 0.30f * (0.5f + 0.5f * sin(angle * 4f + t.seed * 4f))
                    val r = tw * 0.20f * pulse
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(color.copy(alpha = 0.55f * alphaScale), Color.Transparent),
                            center = Offset(ccx, ccy), radius = r * 3.2f,
                        ),
                        radius = r * 3.2f, center = Offset(ccx, ccy),
                    )
                    path.reset()
                    path.moveTo(ccx, ccy - r); path.lineTo(ccx + r * 0.68f, ccy)
                    path.lineTo(ccx, ccy + r); path.lineTo(ccx - r * 0.68f, ccy); path.close()
                    drawPath(
                        path,
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.95f), color.copy(alpha = 0.75f)),
                            startY = ccy - r, endY = ccy + r,
                        ),
                    )
                }
            }
        }

        // Cristallo centrale: il più alto e luminoso, sopra l'alone
        run {
            val breathe = 0.92f + 0.08f * sin(angle * 2f)
            val tw = unit * 0.055f
            val th = unit * 0.42f * breathe
            val x0 = cx - tw / 2f
            val yTop = cy - th
            val dx = tw * 0.40f * sin(angle)
            val dy = -tw * 0.32f
            val color = tints[0]
            path.reset()
            path.moveTo(x0, cy); path.lineTo(x0, yTop)
            path.lineTo(x0 + tw, yTop); path.lineTo(x0 + tw, cy); path.close()
            drawPath(
                path,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (dark) 0.80f else 0.85f),
                        color.copy(alpha = if (dark) 0.25f else 0.35f),
                    ),
                    startY = yTop, endY = cy,
                ),
            )
            drawPath(
                path,
                Color.White.copy(alpha = if (dark) 0.95f else 0.80f),
                style = Stroke(width = 1.8f),
            )
            path.reset()
            path.moveTo(x0, yTop); path.lineTo(x0 + dx, yTop + dy)
            path.lineTo(x0 + tw + dx, yTop + dy); path.lineTo(x0 + tw, yTop); path.close()
            drawPath(path, Color.White.copy(alpha = if (dark) 0.65f else 0.75f))
            // Gemma centrale pulsante
            val gy = yTop + dy - unit * 0.035f + sin(angle * 3f) * unit * 0.008f
            val gr = unit * 0.022f * (0.9f + 0.2f * haloPulse)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.85f), Color.Transparent),
                    center = Offset(cx + dx / 2f, gy), radius = gr * 4f,
                ),
                radius = gr * 4f, center = Offset(cx + dx / 2f, gy),
            )
            path.reset()
            path.moveTo(cx + dx / 2f, gy - gr); path.lineTo(cx + dx / 2f + gr * 0.7f, gy)
            path.lineTo(cx + dx / 2f, gy + gr); path.lineTo(cx + dx / 2f - gr * 0.7f, gy); path.close()
            drawPath(path, Color.White)
        }

        // Nebbia blu a bande che deriva
        for (i in 0 until 3) {
            val fogY = h * (0.34f + i * 0.20f) + sin(angle * 2f + i * 2.1f) * h * 0.012f
            val fogX = w * (0.5f + sin(angle + i * 2.4f) * 0.20f)
            drawOval(
                brush = Brush.radialGradient(
                    listOf(tints[i % 3].copy(alpha = if (dark) 0.12f else 0.10f), Color.Transparent),
                    center = Offset(fogX, fogY), radius = w * 0.55f,
                ),
                topLeft = Offset(fogX - w * 0.55f, fogY - h * 0.07f),
                size = Size(w * 1.1f, h * 0.14f),
            )
        }
        // Particelle che salgono e scintillano
        for (i in 0 until 70) {
            val seedX = ((i * 137) % 100) / 100f
            val seedY = ((i * 89) % 100) / 100f
            val rise = (seedY + phase * (0.50f + (i % 5) * 0.13f)) % 1f
            val px = w * seedX + sin(angle * 2f + i * 1.3f) * w * 0.010f
            val py = h * (1f - rise)
            val twinkle = 0.30f + 0.70f * abs(sin(angle * 4f + i * 1.7f))
            drawCircle(
                color = (if (dark) Color.White else tints[i % 3])
                    .copy(alpha = (if (dark) 0.80f else 0.55f) * twinkle),
                radius = 1.1f + (i % 4) * 0.8f,
                center = Offset(px, py),
            )
        }
        // Vignettatura per leggibilità
        drawRect(
            Brush.verticalGradient(
                listOf(
                    Color.Black.copy(alpha = if (dark) 0.20f else 0f),
                    Color.Transparent,
                    Color.Black.copy(alpha = if (dark) 0.34f else 0.05f),
                )
            )
        )
    }
}
