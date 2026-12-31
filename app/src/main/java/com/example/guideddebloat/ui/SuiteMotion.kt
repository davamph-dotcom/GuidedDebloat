package com.example.guideddebloat.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * SuiteMotion: sistema di movimento originale e condiviso della suite.
 * Fisica a molla nostra, tarata in tre preset confrontabili sul telefono.
 * Taratura identica ad AppStyler v1.0.2 (approvata sul vivo) e CasaLibera
 * v2.0.2: stessi valori, nessuna ritaratura per GuidedDebloat.
 * Nessun codice o asset proprietario OEM: solo tempi, molle e overshoot.
 *
 * Uso da App.kt: avvolgere il contenuto in CompositionLocalProvider con
 * [LocalSuiteMotionEnabled] e [LocalSuiteMotionStyle] (valori da
 * [SuiteMotionPrefs]), poi applicare [suiteClickable]/[suitePressScale]
 * a card e pulsanti, [SuiteTabBar] per le sezioni e
 * [SuiteScreenTransition] attorno al contenuto della scheda attiva.
 */
enum class MotionStyle(val label: String, val desc: String) {
    MORBIDO("Morbido", "Discreto e composto"),
    FLUIDO("Fluido", "Predefinito: risposta immediata e rimbalzo controllato"),
    VIVACE("Vivace", "Rimbalzi e allungamenti più marcati");

    companion object {
        /** Preset per installazioni nuove ed esistenti senza scelta salvata. */
        val DEFAULT: MotionStyle = FLUIDO
    }
}

data class MotionTokens(
    val pressInSpring: SpringSpec<Float>,
    val releaseSpring: SpringSpec<Float>,
    val softSpring: SpringSpec<Float>,
    val slideSpring: SpringSpec<IntOffset>,
    val bounceSpring: SpringSpec<Float>,
    val dragSpring: SpringSpec<Float>,
    val expandSpring: SpringSpec<IntSize>,
    val pressScale: Float,
    val pressScaleSmall: Float,
    val tabIconScale: Float,
    val indicatorStretch: Float,
    val slideFraction: Int,
    val enterScale: Float,
    val rubberMaxExtra: Float,
)

object SuiteMotion {
    /**
     * Progresso iniziale transizione schermata: 0 = assestata.
     * Regressione corretta: partire da 1 lasciava la prima schermata
     * traslata a destra/tagliata, perché all'apertura non c'è cambio
     * sezione che faccia partire l'animazione verso 0.
     */
    const val INITIAL_SCREEN_PROGRESS: Float = 0f

    private val tokenCache = mutableMapOf<MotionStyle, MotionTokens>()

    // Synchronized: il warm-up gira su IO mentre la UI può già leggere.
    @Synchronized
    fun tokens(style: MotionStyle): MotionTokens =
        tokenCache.getOrPut(style) { buildTokens(style) }

    /** Pre-costruisce i token di tutti i preset (anti-laggata primo tocco). */
    fun warmUp() {
        MotionStyle.entries.forEach { tokens(it) }
    }

    private fun buildTokens(style: MotionStyle): MotionTokens = when (style) {
        // Taratura v1.0.0 di AppStyler, conservata per confronto.
        MotionStyle.MORBIDO -> MotionTokens(
            pressInSpring = spring(dampingRatio = 0.55f, stiffness = 400f),
            releaseSpring = spring(dampingRatio = 0.55f, stiffness = 400f),
            softSpring = spring(dampingRatio = 0.85f, stiffness = 200f),
            slideSpring = spring(dampingRatio = 0.85f, stiffness = 200f),
            bounceSpring = spring(dampingRatio = 0.62f, stiffness = 400f),
            dragSpring = spring(dampingRatio = 0.75f, stiffness = 1500f),
            expandSpring = spring(dampingRatio = 0.85f, stiffness = 200f),
            pressScale = 0.97f,
            pressScaleSmall = 0.94f,
            tabIconScale = 1.04f,
            indicatorStretch = 0.10f,
            slideFraction = 8,
            enterScale = 0.99f,
            rubberMaxExtra = 0.10f,
        )
        // Default v1.0.1: dito seguito subito, rilascio che "respira".
        MotionStyle.FLUIDO -> MotionTokens(
            pressInSpring = spring(dampingRatio = 0.88f, stiffness = 2600f),
            releaseSpring = spring(dampingRatio = 0.44f, stiffness = 620f),
            softSpring = spring(dampingRatio = 0.80f, stiffness = 340f),
            slideSpring = spring(dampingRatio = 0.82f, stiffness = 360f),
            bounceSpring = spring(dampingRatio = 0.58f, stiffness = 520f),
            dragSpring = spring(dampingRatio = 0.82f, stiffness = 900f),
            expandSpring = spring(dampingRatio = 0.80f, stiffness = 320f),
            pressScale = 0.94f,
            pressScaleSmall = 0.90f,
            tabIconScale = 1.10f,
            indicatorStretch = 0.34f,
            slideFraction = 4,
            enterScale = 0.965f,
            rubberMaxExtra = 0.15f,
        )
        MotionStyle.VIVACE -> MotionTokens(
            pressInSpring = spring(dampingRatio = 0.82f, stiffness = 3000f),
            releaseSpring = spring(dampingRatio = 0.32f, stiffness = 760f),
            softSpring = spring(dampingRatio = 0.68f, stiffness = 420f),
            slideSpring = spring(dampingRatio = 0.70f, stiffness = 460f),
            bounceSpring = spring(dampingRatio = 0.46f, stiffness = 680f),
            dragSpring = spring(dampingRatio = 0.72f, stiffness = 1050f),
            expandSpring = spring(dampingRatio = 0.68f, stiffness = 400f),
            pressScale = 0.92f,
            pressScaleSmall = 0.87f,
            tabIconScale = 1.16f,
            indicatorStretch = 0.48f,
            slideFraction = 3,
            enterScale = 0.94f,
            rubberMaxExtra = 0.19f,
        )
    }

    /** Resistenza elastica progressiva oltre il bordo del ritaglio. */
    fun rubberBand(value: Float, bound: Float, maxExtra: Float): Float {
        val a = abs(value)
        if (a <= bound) return value
        val excess = a - bound
        return sign(value) * (bound + maxExtra * (1f - exp(-excess / maxExtra)))
    }

    /** Allungamento indicatore tab in base alla distanza dal bersaglio. */
    fun indicatorStretch(distance: Float, maxStretch: Float): Float =
        1f + minOf(abs(distance) * maxStretch, maxStretch)
}

/**
 * Persistenza SuiteMotion sulle stesse SharedPreferences "cfg" già
 * usate da MainViewModel: solo due chiavi nuove, preferenze esistenti
 * intatte. Default: animazioni ON, preset Fluido.
 * Stesse chiavi di CasaLibera (motion_enabled / motion_style).
 */
object SuiteMotionPrefs {
    const val PREFS_NAME = "cfg"
    const val KEY_ENABLED = "motion_enabled"
    const val KEY_STYLE = "motion_style"

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun style(ctx: Context): MotionStyle = styleFromName(
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_STYLE, MotionStyle.DEFAULT.name)
    )

    fun setStyle(ctx: Context, style: MotionStyle) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_STYLE, style.name).apply()
    }

    /** Parsing tollerante: nome ignoto o assente = Fluido, mai crash. */
    fun styleFromName(name: String?): MotionStyle =
        MotionStyle.entries.firstOrNull { it.name == name } ?: MotionStyle.DEFAULT
}

/** true se le animazioni interfaccia sono attive (preferenza + sistema). */
val LocalSuiteMotionEnabled = compositionLocalOf { true }

/** Preset di taratura scelto in Aspetto. */
val LocalSuiteMotionStyle = compositionLocalOf { MotionStyle.DEFAULT }

@Composable
fun rememberMotionTokens(): MotionTokens {
    val style = LocalSuiteMotionStyle.current
    return remember(style) { SuiteMotion.tokens(style) }
}

/**
 * Rispetta il sistema: se la scala durata animazioni è 0 (animazioni
 * ridotte/disattivate), niente rimbalzi né transizioni.
 */
@Composable
fun rememberSystemAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
            ) > 0f
        }.getOrDefault(true)
    }
}

/**
 * Pre-riscaldamento dopo il primo frame stabile (lezione AppStyler
 * v1.0.2): token motion pronti prima del primo tocco. Da chiamare una
 * volta alla radice dell'app; non disegna nulla.
 */
@Composable
fun SuiteMotionWarmUp() {
    LaunchedEffect(Unit) {
        delay(450)
        withContext(Dispatchers.IO) { SuiteMotion.warmUp() }
    }
}

/**
 * Pressione immediata e profonda, rilascio con overshoot controllato.
 * Solo graphicsLayer: niente relayout, nessuna latenza sull'azione.
 * [small] per elementi piccoli (icone, tab, chip): scala più marcata.
 */
@Composable
fun Modifier.suitePressScale(
    interactionSource: MutableInteractionSource,
    small: Boolean = false,
): Modifier {
    val enabled = LocalSuiteMotionEnabled.current
    val tokens = rememberMotionTokens()
    val pressed by interactionSource.collectIsPressedAsState()
    val target = if (enabled && pressed) {
        if (small) tokens.pressScaleSmall else tokens.pressScale
    } else 1f
    // Stato letto solo in fase di disegno: niente recomposition per frame.
    val scaleState = animateFloatAsState(
        targetValue = target,
        // Giù rapido e senza rimbalzo, su con molla elastica.
        animationSpec = if (pressed) tokens.pressInSpring else tokens.releaseSpring,
        label = "suitePress",
    )
    return this.graphicsLayer {
        val scale = scaleState.value
        scaleX = scale
        // Leggera compressione verticale in più: effetto "respiro".
        scaleY = scale - (1f - scale) * 0.30f
    }
}

/** Clickable con ripple Material + pressione a molla; target invariato. */
@Composable
fun Modifier.suiteClickable(
    enabled: Boolean = true,
    small: Boolean = false,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return this
        .suitePressScale(interactionSource, small)
        .clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            enabled = enabled,
            onClick = onClick,
        )
}

/**
 * Espansione a molla del contenuto (card che si aprono/chiudono):
 * con animazioni spente il cambio è immediato (snap).
 */
@Composable
fun Modifier.suiteExpand(): Modifier {
    val spec = if (LocalSuiteMotionEnabled.current) {
        rememberMotionTokens().expandSpring
    } else snap()
    return this.animateContentSize(animationSpec = spec)
}

/**
 * Transizione schermata SuiteMotion senza doppia composizione: la nuova
 * schermata entra con slide+fade+leggera scala a molla, stato letto solo
 * in fase di disegno. [screenKey] cambia a ogni cambio sezione (es.
 * tab.ordinal, o un valore dedicato per Aspetto). Rispetta
 * [LocalSuiteMotionEnabled]/[LocalSuiteMotionStyle]: con animazioni
 * spente il cambio è immediato. Back e contenuti invariati.
 */
@Composable
fun SuiteScreenTransition(
    screenKey: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val motionEnabled = LocalSuiteMotionEnabled.current
    val tokens = rememberMotionTokens()
    var previousKey by remember { mutableStateOf(screenKey) }
    val progress = remember { Animatable(SuiteMotion.INITIAL_SCREEN_PROGRESS) }
    LaunchedEffect(screenKey) {
        if (screenKey != previousKey) {
            val dir = if (screenKey > previousKey) 1f else -1f
            previousKey = screenKey
            if (motionEnabled) {
                progress.snapTo(dir)
                progress.animateTo(0f, tokens.softSpring)
            } else {
                progress.snapTo(0f)
            }
        }
    }
    Box(
        modifier.fillMaxSize().graphicsLayer {
            val p = progress.value
            translationX = p * size.width / tokens.slideFraction
            alpha = 1f - abs(p) * 0.55f
            val scale = 1f - abs(p) * (1f - tokens.enterScale)
            scaleX = scale
            scaleY = scale
        }
    ) {
        key(screenKey) { content() }
    }
}

/**
 * Barra sezioni suite: indicatore a pillola che scorre, si allunga nella
 * direzione del movimento e si assesta a molla; icona selezionata con
 * rimbalzo; pressione a molla e aptica leggera al cambio. Stato animato
 * letto solo in fase layout/disegno (offset/graphicsLayer), niente
 * recomposition per frame. Con animazioni spente: salto immediato.
 *
 * Generica sulle schede: in GuidedDebloat items = indici delle cinque
 * sezioni (Home/Debloat/File/Dati/Utility).
 */
@Composable
fun <T> SuiteTabBar(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motionEnabled = LocalSuiteMotionEnabled.current
    val tokens = rememberMotionTokens()
    val haptics = LocalHapticFeedback.current
    val selectedIndex = items.indexOf(selected).coerceAtLeast(0)
    val indicatorPosState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (motionEnabled) tokens.bounceSpring else snap(),
        label = "tabIndicator",
    )
    var direction by remember { mutableFloatStateOf(1f) }
    var previousIndex by remember { mutableStateOf(selectedIndex) }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex != previousIndex) {
            direction = if (selectedIndex > previousIndex) 1f else -1f
        }
        previousIndex = selectedIndex
    }
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.94f),
        shadowElevation = 6.dp,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val density = LocalDensity.current
            val itemWidthPx = with(density) { (maxWidth / items.size).toPx() }
            Box(
                Modifier
                    .offset {
                        IntOffset((indicatorPosState.value * itemWidthPx).toInt(), 0)
                    }
                    .width(maxWidth / items.size).height(62.dp)
                    .graphicsLayer {
                        val distance = selectedIndex - indicatorPosState.value
                        val stretch = if (motionEnabled)
                            SuiteMotion.indicatorStretch(distance, tokens.indicatorStretch)
                        else 1f
                        scaleX = stretch
                        scaleY = 1f - (stretch - 1f) * 0.22f
                        transformOrigin = TransformOrigin(
                            pivotFractionX = if (direction > 0f) 0f else 1f,
                            pivotFractionY = 0.5f,
                        )
                    }
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            )
            Row(Modifier.fillMaxWidth()) {
                items.forEach { item ->
                    val isSelected = item == selected
                    val iconScaleState = animateFloatAsState(
                        targetValue = if (motionEnabled && isSelected)
                            tokens.tabIconScale else 1f,
                        animationSpec = tokens.bounceSpring,
                        label = "tabIcon",
                    )
                    Column(
                        Modifier.weight(1f).height(62.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .suiteClickable(small = true) {
                                if (!isSelected) {
                                    if (motionEnabled) {
                                        haptics.performHapticFeedback(
                                            HapticFeedbackType.TextHandleMove
                                        )
                                    }
                                    onSelect(item)
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            icon(item), contentDescription = label(item),
                            modifier = Modifier.graphicsLayer {
                                scaleX = iconScaleState.value
                                scaleY = iconScaleState.value
                            },
                            tint = if (isSelected)
                                MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            // Etichette intere: a capo solo sullo spazio,
                            // mai a metà parola.
                            label(item), maxLines = 2, softWrap = true,
                            fontSize = 11.sp, lineHeight = 12.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = if (isSelected)
                                MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** IconButton suite: pressione a molla piccola, azione invariata. */
@Composable
fun SuiteIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        modifier = modifier.suitePressScale(interactionSource, small = true),
        enabled = enabled,
        interactionSource = interactionSource,
        content = content,
    )
}

/** FilterChip suite: pressione a molla piccola, selezione invariata. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuiteFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier.suitePressScale(interactionSource, small = true),
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        interactionSource = interactionSource,
    )
}

/**
 * Pulsanti suite: stessa API essenziale dei Material3 usati in
 * GuidedDebloat (onClick/modifier/enabled/content), con pressione a
 * molla SuiteMotion. Azione, colori e dimensioni invariati; solo
 * graphicsLayer, nessuna latenza sull'azione. Le righe delle liste
 * lunghe (pacchetti/adware) restano volutamente senza scala, per non
 * disturbare selezione e fluidità dello scroll.
 */
@Composable
fun SuiteButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape =
        androidx.compose.material3.ButtonDefaults.shape,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.material3.ButtonDefaults.ContentPadding,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.suitePressScale(interactionSource),
        enabled = enabled,
        shape = shape,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
fun SuiteOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape =
        androidx.compose.material3.ButtonDefaults.shape,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.material3.ButtonDefaults.ContentPadding,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        modifier = modifier.suitePressScale(interactionSource),
        enabled = enabled,
        shape = shape,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}

@Composable
fun SuiteTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape =
        androidx.compose.material3.ButtonDefaults.shape,
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.material3.ButtonDefaults.TextButtonContentPadding,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    androidx.compose.material3.TextButton(
        onClick = onClick,
        modifier = modifier.suitePressScale(interactionSource, small = true),
        enabled = enabled,
        shape = shape,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = content,
    )
}
