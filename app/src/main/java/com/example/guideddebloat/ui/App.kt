package com.example.guideddebloat.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.sin
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.guideddebloat.data.*
import com.example.guideddebloat.shizuku.ShizukuManager
import com.example.guideddebloat.shizuku.ShizukuManager.State
import com.example.guideddebloat.AppLog
import com.example.guideddebloat.ui.theme.isDarkTheme
import com.example.guideddebloat.ui.theme.AppPalette
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.example.guideddebloat.vpn.AdBlockVpnService
import com.example.guideddebloat.transfer.LocalTransfer
import com.example.guideddebloat.transfer.MigrationHelper
import com.example.guideddebloat.transfer.MediaLibrary
import com.example.guideddebloat.transfer.MediaKind
import com.example.guideddebloat.transfer.LanDiscovery
import com.example.guideddebloat.transfer.WifiDirect
import com.example.guideddebloat.transfer.LocalHotspot
import com.example.guideddebloat.transfer.WifiBand
import com.example.guideddebloat.transfer.UsbTransfer
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import androidx.activity.result.PickVisualMediaRequest
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.text.DateFormat
import java.util.Date

/**
 * Sezioni v7.9.0 (piano UI suite, una app alla volta, come
 * CasaLibera/SuiteLibera/VoceLibera/VideoLibera/AudioLibera/
 * FotoLibera/KaraokeLibera/TrascriviLibera): menu "Cosa vuoi fare?"
 * in testa con stato sempre visibile e una sezione alla volta.
 * App è la prima schermata (azione principale: debloat guidato
 * Stato/Scansione/Esecuzione/Cronologia, come prima); Pubblicità /
 * Adware promuove in sezione la scansione adware già esistente in
 * Scansione; Utility è la sezione esistente (Condividi app, AdBlock,
 * filtri, strumenti); Trasferisci riunisce Passaggio dati e
 * Trasferimento file/cavo USB, prima schede Dati e File. Aspetto
 * resta sull'ingranaggio flottante. Nessuna funzione rimossa: la
 * vecchia Home era solo navigazione, ora è il menu in testa.
 */
internal enum class GuidedSection(val label: String) {
    APP("App"), PUBBLICITA("Pubblicità / Adware"),
    UTILITY("Utility"), TRASFERISCI("Trasferisci"),
}

/** Sezione principale: prima schermata e destinazione di Indietro. */
internal fun guidedPrimarySection(): GuidedSection = GuidedSection.APP

/** Descrizione breve della sezione aperta, sotto "Cosa vuoi fare?". */
internal fun guidedSectionHint(section: GuidedSection): String =
    when (section) {
        GuidedSection.APP -> "App: debloat guidato senza root, " +
            "Stato, Scansione, Esecuzione e Cronologia con ripristino."
        GuidedSection.PUBBLICITA -> "Pubblicità / Adware: app con " +
            "SDK pubblicitari o accessi rischiosi, motivi e punteggio, " +
            "in ordine di rischio. Niente selezionato in automatico."
        GuidedSection.UTILITY -> "Utility: Condividi GuidedDebloat, " +
            "AdBlock e filtri, servizi pubblicitari e strumenti esterni."
        GuidedSection.TRASFERISCI -> "Trasferisci: passaggio dati " +
            "telefono ↔ telefono, file scelti da te e cavo USB, " +
            "anche verso TV Box senza app."
    }

/** Attività corrente per la riga di stato in testa (pura, testata). */
internal fun guidedActivityLabel(
    shizukuLabel: String,
    scanning: Boolean, scanPercent: Int,
    running: Boolean, transferRunning: Boolean,
    adBlockRunning: Boolean,
): String = when {
    running -> "● Debloat in corso"
    scanning -> "Scansione app in corso… $scanPercent%"
    transferRunning -> "● Trasferimento in corso"
    adBlockRunning -> "Shizuku: $shizukuLabel · AdBlock attivo"
    else -> "Shizuku: $shizukuLabel"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun App(vm: MainViewModel) {
    val shizuku by ShizukuManager.state.collectAsState()
    var sectionName by rememberSaveable(key = "guided_section_v79") {
        mutableStateOf(GuidedSection.APP.name) }
    val section = GuidedSection.entries
        .firstOrNull { it.name == sectionName } ?: GuidedSection.APP
    fun goSection(target: GuidedSection) {
        if (section != target) {
            AppLog.info("Nav", "${section.label} -> ${target.label}")
            sectionName = target.name
        }
    }
    var debloatStep by rememberSaveable { mutableIntStateOf(0) }
    // Trasferisci: 0 = Passaggio dati, 1 = File e cavo USB.
    var transferStep by rememberSaveable { mutableIntStateOf(0) }
    // Stato in memoria cambiando sezione (v7.9.0): scroll di ogni
    // sezione e campi in digitazione vivono nella radice, mai
    // azzerati dal cambio sezione. Ricerca, filtri, selezione e
    // URL database stanno già nel ViewModel.
    val statusScroll = rememberScrollState()
    val scanListState = rememberLazyListState()
    val adwareListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val utilityScroll = rememberScrollState()
    val datiScroll = rememberScrollState()
    val fileScroll = rememberScrollState()
    val appearanceScroll = rememberScrollState()
    val transferModeState = rememberSaveable(key = "dati_mode") {
        mutableStateOf("ricevi") }
    val wifiBandState = rememberSaveable(key = "dati_wifi_band") {
        mutableStateOf(WifiBand.AUTO.name) }
    val customDomainState = rememberSaveable(key = "utility_custom_domain") {
        mutableStateOf("") }
    val fileRoleState = rememberSaveable(key = "file_role") {
        mutableStateOf("invia") }
    var confirm by remember { mutableStateOf(false) }
    // Suite v7.1: Aspetto fuori dalla navigazione, ingranaggio flottante
    // in basso a destra (come TrascriviLibera). Ricorda la scheda di partenza.
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showQuickPanel by remember { mutableStateOf(false) }
    var appearanceFromName by rememberSaveable(key = "appearance_from_v79") {
        mutableStateOf(GuidedSection.APP.name) }
    val appearanceFrom = GuidedSection.entries
        .firstOrNull { it.name == appearanceFromName } ?: GuidedSection.APP
    var showExit by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val ctx = LocalContext.current
    val hintPrefs = remember { ctx.getSharedPreferences("cfg", 0) }
    var quickHintSeen by remember {
        mutableStateOf(hintPrefs.getBoolean(QuickPanelLogic.HINT_KEY, false)) }
    fun dismissQuickHint() {
        quickHintSeen = true
        hintPrefs.edit().putBoolean(QuickPanelLogic.HINT_KEY, true).apply()
    }
    val dark = isDarkTheme(vm.themeMode)
    val transferRunning by LocalTransfer.running.collectAsState()
    val adBlockRunning by AdBlockVpnService.running.collectAsState()
    val fileOpenRequests by FileTransferInbox.openRequests.collectAsState()
    LaunchedEffect(fileOpenRequests) {
        if (fileOpenRequests > 0) {
            showAppearance = false
            transferStep = 1
            sectionName = GuidedSection.TRASFERISCI.name
        }
    }
    val critical = vm.running || transferRunning || vm.downloadingShizuku

    LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it); vm.message = null } }

    // Icone barra di stato/navigazione sempre a contrasto col tema scelto.
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    // Gesture/tasto Indietro coerente con la suite: Aspetto torna alla
    // sezione di partenza; sezione non principale torna ad App; in
    // App da una sotto-scheda torna a Stato; da App/Stato chiede
    // conferma uscita (con avviso se un'operazione critica è in
    // corso). Dialog e dettaglio pacchetto si chiudono da soli prima.
    BackHandler {
        when {
            showQuickPanel -> {
                AppLog.info("Back", "Chiudo pannello rapido, sezione intatta")
                showQuickPanel = false
            }
            showExit -> {
                AppLog.info("Back", "Chiudo conferma uscita")
                showExit = false
            }
            confirm -> {
                AppLog.info("Back", "Chiudo conferma debloat")
                confirm = false
            }
            showAppearance -> {
                AppLog.info("Back", "Aspetto -> ${appearanceFrom.label}")
                showAppearance = false
                sectionName = appearanceFrom.name
            }
            section != guidedPrimarySection() -> {
                AppLog.info("Back", "${section.label} -> App")
                sectionName = guidedPrimarySection().name
            }
            debloatStep != 0 -> {
                AppLog.info("Back", "App sotto-scheda $debloatStep -> Stato")
                debloatStep = 0
            }
            else -> {
                AppLog.info("Back", "Da App: chiedo conferma uscita " +
                    "(debloat=${vm.running}, trasferimento=$transferRunning, download=${vm.downloadingShizuku})")
                showExit = true
            }
        }
    }

    if (showExit) {
        AlertDialog(
            onDismissRequest = { showExit = false },
            title = { Text("Uscire da Guided Debloat?") },
            text = {
                Text(
                    when {
                        vm.running -> "Debloat in corso: uscire lo interrompe. " +
                            "I pacchetti già trattati restano in Cronologia e sono ripristinabili."
                        transferRunning -> "Trasferimento in corso: uscire lo interrompe. " +
                            "I file già ricevuti restano sul telefono."
                        vm.downloadingShizuku -> "Download di Shizuku in corso: uscire lo interrompe."
                        else -> "Vuoi chiudere l'app?"
                    }
                )
            },
            confirmButton = {
                SuiteTextButton(onClick = {
                    AppLog.info("Back", "Uscita confermata (critico=$critical)")
                    showExit = false
                    if (transferRunning) LocalTransfer.cancelDownload()
                    (ctx as? Activity)?.finish()
                }) { Text("Esci") }
            },
            dismissButton = {
                SuiteTextButton(onClick = {
                    AppLog.info("Back", "Uscita annullata")
                    showExit = false
                }) { Text("Annulla") }
            },
        )
    }

    // SuiteMotion: preset/toggle da Aspetto, scala animazioni di sistema
    // rispettata, token pre-riscaldati dopo il primo frame stabile.
    val systemAnimations = rememberSystemAnimationsEnabled()
    val motionOn = vm.motionEnabled && systemAnimations
    // Colore di contenuto esplicito: senza, il testo fuori dalle card
    // sparisce sugli sfondi scuri.
    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        LocalSuiteMotionEnabled provides motionOn,
        LocalSuiteMotionStyle provides vm.motionStyle,
    ) {
    SuiteMotionWarmUp()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 480.dp || maxWidth < 340.dp
        // Sfondo suite sempre dietro, mai intercetta i tocchi. Animazione
        // in pausa in finestra piccola, con animazioni interfaccia spente
        // e durante scansione/debloat/trasferimento: mai competere con
        // operazioni e progresso.
        AppBackground(
            vm.background, dark,
            animate = vm.animatedBackground && motionOn && !vm.running &&
                !vm.scanning && !transferRunning && !compact,
        )
        val gearVisible = !compact && !showAppearance
        Scaffold(
            containerColor = Color.Transparent,
            // Intestazione v7.9.0 (piano UI suite): titolo, stato
            // sempre visibile e menu "Cosa vuoi fare?" con una
            // sezione alla volta. Niente barra inferiore: il
            // contenuto scorre fino alla navbar di sistema, con
            // ingranaggio sollevato sopra gli insets. In Aspetto
            // restano titolo e Indietro, come prima.
            topBar = {
                Column(
                    Modifier.fillMaxWidth()
                        .background(
                            if (vm.glassMode)
                                (if (dark) Color.Black else Color.White)
                                    .copy(alpha = 0.42f)
                            else MaterialTheme.colorScheme.primaryContainer
                        )
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showAppearance) {
                            SuiteIconButton(onClick = {
                                AppLog.info("Back", "Aspetto chiuso con Indietro -> ${appearanceFrom.label}")
                                showAppearance = false
                                sectionName = appearanceFrom.name
                            }) {
                                Icon(
                                    Icons.Filled.ArrowBack, contentDescription = "Indietro",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (showAppearance) "Aspetto" else "Guided Debloat",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1, softWrap = false,
                            )
                            // Stato sempre visibile in testa: attività,
                            // Shizuku, app mostrate/selezionate, adware
                            // e AdBlock, qualunque sezione sia aperta.
                            Text(
                                if (showAppearance)
                                    "Sfondo, tema, colori e le tue app"
                                else guidedActivityLabel(
                                    shizukuLabel = when (shizuku) {
                                        State.READY -> "collegato"
                                        State.NO_PERMISSION -> "permesso mancante"
                                        State.NOT_RUNNING -> "non in esecuzione"
                                        State.NOT_INSTALLED -> "non installato"
                                    },
                                    scanning = vm.scanning,
                                    scanPercent = (vm.scanProgress * 100).toInt(),
                                    running = vm.running,
                                    transferRunning = transferRunning,
                                    adBlockRunning = adBlockRunning,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1, softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!showAppearance) Text(
                                "${vm.device.model} · ${vm.packages.size} app mostrate · " +
                                    "${vm.selected.size} selezionate · " +
                                    "probabile adware ${vm.scanStats.adwareProbable} · " +
                                    "pubblicità ${vm.scanStats.adwareAds} · " +
                                    "AdBlock " + if (adBlockRunning) "attivo" else "spento",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!showAppearance) {
                        Text(
                            "Cosa vuoi fare?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1, softWrap = false,
                        )
                        // Chip interi in FlowRow: a carattere grande
                        // vanno a capo interi, etichette mai spezzate
                        // a metà parola.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GuidedSection.entries.forEach { sec ->
                                SuiteFilterChip(
                                    selected = section == sec,
                                    onClick = { goSection(sec) },
                                    leadingIcon = {
                                        Icon(
                                            when (sec) {
                                                GuidedSection.APP ->
                                                    Icons.Filled.Apps
                                                GuidedSection.PUBBLICITA ->
                                                    Icons.Filled.Campaign
                                                GuidedSection.UTILITY ->
                                                    Icons.Filled.Build
                                                GuidedSection.TRASFERISCI ->
                                                    Icons.Filled.Upload
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    label = {
                                        Text(sec.label, maxLines = 1,
                                            softWrap = false)
                                    },
                                )
                            }
                        }
                        if (!compact) Text(
                            guidedSectionHint(section),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snack) },
        ) { pad ->
            // Nessuna zona riservata in basso (v7.2, feedback Davide):
            // il contenuto scorre per tutta l'altezza fino alla navbar
            // di sistema, visibile dietro/intorno all'ingranaggio
            // overlay; solo padding trasparente di fine scroll nelle
            // liste (108dp).
            Box(Modifier.padding(pad).fillMaxSize()) {
              // Transizione SuiteMotion tra sezioni, sotto-schede Debloat
              // e Aspetto; ferma durante scansione/debloat/trasferimento,
              // dove progresso e liste devono restare fermi e chiari.
              CompositionLocalProvider(
                LocalSuiteMotionEnabled provides
                    (motionOn && !vm.running && !vm.scanning && !transferRunning),
              ) {
                SuiteScreenTransition(
                    screenKey = when {
                        showAppearance -> 99
                        section == GuidedSection.APP -> 10 + debloatStep
                        section == GuidedSection.PUBBLICITA -> 20
                        section == GuidedSection.UTILITY -> 30
                        else -> 40 + transferStep
                    },
                ) {
                when {
                    showAppearance -> AppearanceStep(vm, appearanceScroll)
                    section == GuidedSection.APP -> Column(Modifier.fillMaxSize()) {
                        // Sotto-schede esistenti del debloat, una alla
                        // volta; etichette intere, a capo intere a
                        // carattere grande.
                        FlowRow(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("Stato", "Scansione", "Esecuzione", "Cronologia")
                                .forEachIndexed { i, label ->
                                    if (debloatStep == i) {
                                        SuiteButton(onClick = { debloatStep = i }) {
                                            Text(label, maxLines = 1, softWrap = false)
                                        }
                                    } else {
                                        SuiteOutlinedButton(onClick = { debloatStep = i }) {
                                            Text(label, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                        }
                        Box(Modifier.weight(1f)) {
                            when (debloatStep) {
                                0 -> StatusStep(vm, shizuku, statusScroll)
                                1 -> ScanStep(
                                    vm, listState = scanListState,
                                    onShowAdware = {
                                        goSection(GuidedSection.PUBBLICITA)
                                    },
                                ) { debloatStep = 2 }
                                2 -> RunStep(vm, shizuku) { confirm = true }
                                else -> HistoryStep(vm, shizuku, historyListState)
                            }
                        }
                    }
                    // Pubblicità / Adware: stessa scansione e stessa
                    // lista di App > Scansione, filtrata sui segnali
                    // adware e in ordine di rischio; selezione ed
                    // Esecuzione condivise, nessuna copia dei dati.
                    section == GuidedSection.PUBBLICITA -> ScanStep(
                        vm, listState = adwareListState, adwareOnly = true,
                    ) {
                        sectionName = GuidedSection.APP.name
                        debloatStep = 2
                    }
                    section == GuidedSection.UTILITY -> key("utility") {
                        UtilityStep(
                            vm, section = "utility",
                            goFile = {
                                transferStep = 1
                                goSection(GuidedSection.TRASFERISCI)
                            },
                            scrollState = utilityScroll,
                            transferModeState = transferModeState,
                            wifiBandState = wifiBandState,
                            customDomainState = customDomainState,
                        ) {
                            sectionName = GuidedSection.APP.name
                            debloatStep = 1
                        }
                    }
                    // Trasferisci: Passaggio dati e File/cavo USB,
                    // prima schede Dati e File, una alla volta.
                    else -> Column(Modifier.fillMaxSize()) {
                        FlowRow(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("Passaggio dati", "File e cavo USB")
                                .forEachIndexed { i, label ->
                                    if (transferStep == i) {
                                        SuiteButton(onClick = { transferStep = i }) {
                                            Text(label, maxLines = 1, softWrap = false)
                                        }
                                    } else {
                                        SuiteOutlinedButton(onClick = { transferStep = i }) {
                                            Text(label, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                        }
                        Box(Modifier.weight(1f)) {
                            if (transferStep == 0) key("dati") {
                                UtilityStep(
                                    vm, section = "dati",
                                    goFile = { transferStep = 1 },
                                    scrollState = datiScroll,
                                    transferModeState = transferModeState,
                                    wifiBandState = wifiBandState,
                                    customDomainState = customDomainState,
                                ) {
                                    sectionName = GuidedSection.APP.name
                                    debloatStep = 1
                                }
                            }
                            else Column(
                                Modifier.fillMaxSize().verticalScroll(fileScroll)
                                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                FileTransferSection(onMessage = { vm.message = it }, roleState = fileRoleState) {
                                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                                        Column(Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            val usbStatus by UsbTransfer.status.collectAsState()
                                            val usbProgress by UsbTransfer.progress.collectAsState()
                                            val usbProgressLabel by UsbTransfer.progressLabel.collectAsState()
                                            val usbLog by UsbTransfer.log.collectAsState()
                                            val usbRunning by UsbTransfer.running.collectAsState()
                                            val cableDevices by UsbTransfer.cableDevices.collectAsState()
                                            val wifiProgress by LocalTransfer.progress.collectAsState()
                                            val wifiProgressLabel by LocalTransfer.progressLabel.collectAsState()
                                            val wifiLinkStatus by LocalTransfer.linkStatus.collectAsState()
                                            val wifiBusy = transferRunning || LocalTransfer.sessionOpen
                                            LaunchedEffect(Unit) { UsbTransfer.refreshDevices(ctx) }
                                            Text("Cavo USB", fontWeight = FontWeight.Bold)
                                            Text("Sezione autonoma: importa da sola dal telefono collegato, " +
                                                "oppure aggiungi il cavo a un trasferimento Wi-Fi già collegato " +
                                                "per lavorare in turbo senza interromperlo. Collega i telefoni " +
                                                "con cavo USB/OTG e sull'altro scegli «Trasferimento file» (MTP); " +
                                                "i file arrivano in Download/GuidedDebloat/USB.",
                                                style = MaterialTheme.typography.bodySmall)
                                            if (wifiBusy) {
                                                Text("✔ Collegato tramite Wi-Fi: la sessione resta attiva " +
                                                    "mentre usi il cavo.", fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.bodySmall)
                                                wifiLinkStatus?.let {
                                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                                }
                                                if (transferRunning || wifiProgress > 0f) {
                                                    Text("Canale Wi-Fi", fontWeight = FontWeight.Bold)
                                                    ExpressiveProgress(wifiProgress, wifiProgressLabel)
                                                }
                                            } else {
                                                Text("Nessun trasferimento Wi-Fi attivo: il cavo funziona " +
                                                    "comunque da solo. Per il turbo collega prima i telefoni " +
                                                    "da Trasferisci > Passaggio dati, poi torna qui.",
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                            if (cableDevices.isEmpty()) {
                                                Text("Cavo USB: nessun dispositivo rilevato. Collega il cavo OTG " +
                                                    "e scegli «Trasferimento file» sull'altro telefono.",
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                            cableDevices.forEach { info ->
                                                Text("Dispositivo collegato: ${info.name}" +
                                                    (info.manufacturer?.let { " · $it" } ?: ""),
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.bodySmall)
                                                Text("MTP: ${if (info.mtp) "sì" else "no"} · " +
                                                    "Debug USB: ${if (info.adb) "sì" else "no"} · " +
                                                    "Interfacce ${info.interfacesLabel}",
                                                    style = MaterialTheme.typography.bodySmall)
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                SuiteOutlinedButton(onClick = { UsbTransfer.refreshDevices(ctx) },
                                                    Modifier.weight(1f)) {
                                                    Text("Cerca USB", maxLines = 1, softWrap = false)
                                                }
                                                SuiteButton(onClick = { UsbTransfer.importFromFirstDevice(ctx) },
                                                    Modifier.weight(1f), enabled = !usbRunning) {
                                                    Text(if (usbRunning) "Importazione…" else "Importa via cavo",
                                                        maxLines = 1, softWrap = false)
                                                }
                                            }
                                            if (wifiBusy && (usbRunning || usbProgress > 0f)) {
                                                Text("Progresso combinato Wi-Fi + USB", fontWeight = FontWeight.Bold)
                                                ExpressiveProgress(
                                                    ((wifiProgress + usbProgress) / 2f).coerceIn(0f, 1f),
                                                    "Wi-Fi ${(wifiProgress * 100).toInt()}% · " +
                                                        "USB ${(usbProgress * 100).toInt()}%")
                                            }
                                            usbStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                            if (usbProgress > 0f) {
                                                LinearProgressIndicator(
                                                    progress = { usbProgress.coerceIn(0f, 1f) },
                                                    Modifier.fillMaxWidth().height(10.dp))
                                                usbProgressLabel?.let {
                                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                            usbLog.takeLast(4).forEach {
                                                Text(it, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
              }
            }
        }
        // Ingranaggio flottante Aspetto (specifica definitiva suite,
        // TrascriviLibera v1.5 / All the Way Transfer v1.8): overlay sopra
        // il contenuto, QUADRATO 64dp angoli 22dp, ombra evidente 14dp,
        // margini 18dp destra / 24dp sotto + insets di sistema,
        // sollevato sopra la navbar (niente barra inferiore). Frosted tinta accento Monet (seme palette, o
        // primary dynamic Material You con Sistema) mescolato 22% con la
        // superficie, opacita 90%, bordo 1dp accento 55%, icona 30dp,
        // contrasto icona per luminanza. Nascosto in Aspetto/compatta.
        if (gearVisible) {
            val scheme = MaterialTheme.colorScheme
            val accent = if (vm.palette == AppPalette.DYNAMIC) scheme.primary else vm.palette.seed
            val gearSurface = lerp(accent, scheme.surfaceContainerHighest, 0.22f)
                .copy(alpha = 0.90f)
            val gearInteraction = remember {
                androidx.compose.foundation.interaction.MutableInteractionSource()
            }
            Surface(
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(WindowInsets.systemBars.asPaddingValues())
                    .padding(end = 18.dp, bottom = 24.dp)
                    .size(64.dp)
                    // SuiteMotion: pressione a molla, posizione invariata.
                    // Tocco singolo: Aspetto. Pressione lunga: pannello
                    // rapido sopra la sezione corrente.
                    .suitePressScale(gearInteraction, small = true)
                    .combinedClickable(
                        interactionSource = gearInteraction,
                        indication = null,
                        onClick = {
                            appearanceFromName = section.name
                            showAppearance = true
                            AppLog.info("Aspetto", "Aperto da ingranaggio (da ${section.label})")
                        },
                        onLongClick = {
                            dismissQuickHint()
                            showQuickPanel = true
                            AppLog.info("Aspetto", "Pannello rapido da pressione lunga (da ${section.label})")
                        },
                        onLongClickLabel = "Apri pannello rapido",
                    ),
                shape = RoundedCornerShape(22.dp),
                color = gearSurface,
                contentColor = if (gearSurface.luminance() > 0.45f)
                    Color(0xFF10131D) else Color.White,
                shadowElevation = 14.dp,
                tonalElevation = 6.dp,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Settings,
                        contentDescription = "Impostazioni aspetto",
                        modifier = Modifier.size(30.dp))
                }
            }
            if (!showQuickPanel &&
                QuickPanelLogic.shouldShowHint(quickHintSeen)) {
                Row(
                    Modifier.align(Alignment.BottomEnd)
                        .padding(WindowInsets.systemBars.asPaddingValues())
                        .padding(end = 18.dp, bottom = 96.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme
                            .surfaceContainerHigh.copy(alpha = 0.95f))
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Tieni premuto: pannello rapido",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, softWrap = false)
                    SuiteIconButton(onClick = { dismissQuickHint() }) {
                        Icon(Icons.Filled.Close,
                            contentDescription = "Chiudi suggerimento",
                            modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        // Pannello rapido sopra la sezione corrente: cambi immediati,
        // scansione/debloat/trasferimento e sezione intatti.
        QuickPanelSheet(
            visible = showQuickPanel && !showAppearance,
            themeMode = vm.themeMode,
            onThemeMode = { vm.updateThemeMode(it) },
            motionEnabled = vm.motionEnabled,
            onMotionEnabled = { vm.updateMotionEnabled(it) },
            motionStyle = vm.motionStyle,
            onMotionStyle = { vm.updateMotionStyle(it) },
            background = vm.background,
            onBackground = { vm.updateBackground(it) },
            onOpenAppearance = {
                showQuickPanel = false
                appearanceFromName = section.name
                showAppearance = true
            },
            onDismiss = { showQuickPanel = false },
        )
    }
    }

    vm.crashLog?.let { log ->
        AlertDialog(
            onDismissRequest = { vm.dismissCrashLog() },
            title = { Text("⚠ Arresto anomalo rilevato") },
            text = {
                Column(Modifier.height(380.dp).verticalScroll(rememberScrollState())) {
                    Text("L'app si è chiusa in modo anomalo nella sessione precedente. Ecco il registro tecnico:")
                    Spacer(Modifier.height(10.dp))
                    Text(log, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            },
            confirmButton = {
                SuiteTextButton(onClick = {
                    val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("GuidedDebloat crash log", log))
                    vm.message = "Registro copiato: incollalo in chat per farlo analizzare"
                    vm.dismissCrashLog()
                }) { Text("Copia registro") }
            },
            dismissButton = { SuiteTextButton(onClick = { vm.dismissCrashLog() }) { Text("Chiudi") } },
        )
    }

    if (confirm) {
        val cautions = vm.packages.count { it.entry.id in vm.selected && it.entry.safety == Safety.CAUTION }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Confermi?") },
            text = {
                Text("${if (vm.disableOnly) "Disabiliterai" else "Rimuoverai (utente 0)"} ${vm.selected.size} pacchetti." +
                    if (cautions > 0) "\n\n⚠ $cautions di livello CAUTION: possono causare malfunzionamenti o bootloop." else "")
            },
            confirmButton = { SuiteTextButton(onClick = { confirm = false; vm.runBatch() }) { Text("Procedi") } },
            dismissButton = { SuiteTextButton(onClick = { confirm = false }) { Text("Annulla") } },
        )
    }
}

// ---------------- Step 1 ----------------
@Composable
fun StatusStep(vm: MainViewModel, s: State, scrollState: androidx.compose.foundation.ScrollState) {
    val ctx = LocalContext.current
    val (color, text) = when (s) {
        State.READY -> Color(0xFF2E7D32) to "Collegato"
        State.NO_PERMISSION -> Color(0xFFF9A825) to "Shizuku attivo, permesso mancante"
        State.NOT_RUNNING -> Color(0xFFC62828) to "Scollegato: Shizuku non in esecuzione"
        State.NOT_INSTALLED -> Color(0xFFC62828) to "Shizuku non installato"
    }
    Column(Modifier.fillMaxSize().verticalScroll(scrollState)
        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Step 1 · Controllo stato", style = MaterialTheme.typography.headlineMedium)
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(32.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(vm.device.model, style = MaterialTheme.typography.headlineMedium)
                Text("${vm.device.manufacturer} · ${vm.device.brand}", style = MaterialTheme.typography.titleMedium)
                Text("Database: ${vm.dbSize} voci · ${vm.packages.size} mostrate · " +
                    "${vm.scanStats.games} giochi (${vm.scanStats.preinstalledGames} preinstallati, " +
                    "${vm.scanStats.userGames} installati da te)",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Settings, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Aspetto e suite", style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
                    Text("Sfondo, tema, colori, Le tue app, info e log: tocca l'ingranaggio in basso a destra.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(16.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp)); Text(text, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteButton(onClick = { ShizukuManager.refresh() }) { Text("Verifica") }
            if (s == State.NO_PERMISSION)
                SuiteButton(onClick = {
                    if (!ShizukuManager.requestPermission())
                        vm.message = "Permesso non richiedibile: abilitalo dall'app Shizuku"
                }) { Text("Richiedi permesso") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SuiteOutlinedButton(onClick = {
                ctx.packageManager.getLaunchIntentForPackage(ShizukuManager.SHIZUKU_PKG)
                    ?.let { ctx.startActivity(it) } ?: run { vm.message = "Shizuku non installato" }
            }) { Text("Apri Shizuku") }
            SuiteOutlinedButton(onClick = {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("Opzioni sviluppatore") }
        }
        if (s == State.NOT_INSTALLED) {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Shizuku non è installato", style = MaterialTheme.typography.titleLarge)
                    Text("È necessario per il debloat senza root. Scaricalo e installalo, poi torna qui: ti guido io nei passaggi successivi.")
                    SuiteButton(onClick = { vm.downloadShizukuFromGitHub() }, enabled = !vm.downloadingShizuku,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (vm.downloadingShizuku) "Download in corso…" else "Scarica Shizuku da GitHub (APK)")
                    }
                    SuiteOutlinedButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://github.com/RikkaApps/Shizuku/releases/latest")))
                        }.onFailure { vm.message = "Impossibile aprire GitHub" }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Apri release GitHub") }
                    SuiteOutlinedButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse("market://details?id=moe.shizuku.privileged.api")))
                        }.onFailure {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api"))) }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Installa da Play Store") }
                    Text("Dopo il download tocca la notifica o il file Shizuku.apk in Download e autorizza l'installazione.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Come attivare (senza root, senza PC)", fontWeight = FontWeight.Bold)
                Text("1. Installa Shizuku (Play Store o GitHub).")
                Text("2. Impostazioni → Info telefono → tocca 7 volte \"Numero build\" " +
                    "(Xiaomi/Poco: versione MIUI/HyperOS; Oppo/Realme/Vivo: Versione/Numero build).")
                Text("3. Opzioni sviluppatore → attiva \"Debug wireless\" (serve il Wi-Fi).")
                Text("4. In Shizuku scegli \"Avvio tramite debug wireless\", tocca \"Abbina\", " +
                    "inserisci il codice di associazione dalla notifica (schermo diviso/finestra mobile), poi \"Avvia\".")
                Text("5. Torna qui e tocca \"Richiedi permesso\".")
            }
        }
    }
}

// ---------------- Step 2 ----------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanStep(
    vm: MainViewModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    adwareOnly: Boolean = false,
    onShowAdware: () -> Unit = {},
    goRun: () -> Unit,
) {
    val list = if (adwareOnly) vm.visibleAdware() else vm.visible()
    var inspected by remember { mutableStateOf<InstalledPkg?>(null) }
    LazyColumn(Modifier.fillMaxSize(), state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (adwareOnly) "Pubblicità / Adware"
                    else "Step 2 · Scansione e filtri",
                    style = MaterialTheme.typography.headlineMedium)
                if (!adwareOnly) OutlinedTextField(vm.dbUrl, { vm.dbUrl = it }, Modifier.fillMaxWidth(),
                    label = { Text("URL database JSON (schema UAD-NG)") }, singleLine = true)
                if (!adwareOnly) Card(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Descrizioni in italiano", style = MaterialTheme.typography.titleMedium)
                                Text("Traduttore interno EN → IT, con cache sul dispositivo", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(vm.translateDescriptions, { vm.updateTranslateDescriptions(it) })
                        }
                        if (vm.translating) {
                            LinearProgressIndicator(progress = { vm.translationProgress }, modifier = Modifier.fillMaxWidth())
                            Text("Traduzione in corso… ${(vm.translationProgress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!adwareOnly)
                        SuiteButton(onClick = { vm.updateDb() }) { Text("Aggiorna DB", maxLines = 1, softWrap = false) }
                    if (vm.scanning) {
                        SuiteOutlinedButton(onClick = { vm.cancelScan() }) { Text("Annulla scansione", maxLines = 1, softWrap = false) }
                    } else {
                        SuiteOutlinedButton(onClick = { vm.scan() }) { Text("Riscansiona", maxLines = 1, softWrap = false) }
                    }
                }
                if (vm.scanning) {
                    LinearProgressIndicator(progress = { vm.scanProgress }, modifier = Modifier.fillMaxWidth())
                    Text("Analizzo tutte le app installate (database, giochi, pubblicità/adware)… ${(vm.scanProgress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    vm.searchQuery, { vm.searchQuery = it }, Modifier.fillMaxWidth(),
                    label = { Text("Cerca nome, pacchetto o descrizione") },
                    singleLine = true,
                    trailingIcon = {
                        if (vm.searchQuery.isNotBlank())
                            SuiteIconButton(onClick = { vm.searchQuery = "" }) {
                                Icon(Icons.Filled.Close, "Cancella ricerca")
                            }
                    },
                )
                if (!adwareOnly) Card(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Giochi trovati sul telefono: ${vm.scanStats.games}",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "${vm.scanStats.preinstalledGames} preinstallati · ${vm.scanStats.userGames} installati da te · " +
                                "${vm.scanStats.gamesOutsideDatabase} assenti dal database ma rilevati sul telefono" +
                                if (vm.scanStats.disabledGames > 0)
                                    " · ${vm.scanStats.disabledGames} già disattivati (non mostrati)" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "I giochi preinstallati possono entrare nella selezione intelligente; " +
                                "quelli installati da te non vengono mai selezionati automaticamente.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Card(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Pubblicità / Adware", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Probabile adware: ${vm.scanStats.adwareProbable} · " +
                                "Contiene pubblicità: ${vm.scanStats.adwareAds} · " +
                                "Da controllare: ${vm.scanStats.adwareCheck} · " +
                                "giochi con segnali: ${vm.scanStats.adwareGames}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Analisi locale su tutte le app: SDK pubblicitari noti, overlay, accessibilità, " +
                                "notifiche, amministratore dispositivo, installazione di altre app, origine " +
                                "di installazione e app nascoste. Un SDK pubblicitario da solo non significa " +
                                "malware: molti giochi legittimi hanno pubblicità. " +
                                if (adwareOnly)
                                    "Qui sotto i motivi app per app, in ordine di rischio. "
                                else
                                    "Apri la sezione Pubblicità / Adware per vedere i motivi app per app, in ordine di rischio. " +
                                "Niente viene selezionato automaticamente: app installate da te e probabile " +
                                "adware si scelgono una per una. La suite di Davide è esclusa.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!adwareOnly)
                            SuiteOutlinedButton(onClick = onShowAdware) {
                                Text("Mostra Pubblicità / Adware", maxLines = 1, softWrap = false)
                            }
                    }
                }
                if (!adwareOnly) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        SuiteFilterChip(vm.catFilter == null, { vm.catFilter = null },
                            { Text("Tutte (${vm.packages.size})") })
                    }
                    items(Category.entries) { c ->
                        SuiteFilterChip(vm.catFilter == c, { vm.catFilter = if (vm.catFilter == c) null else c },
                            { Text("${c.label} (${vm.countFor(c)})") })
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Safety.entries) { s ->
                        SuiteFilterChip(vm.safetyFilter == s, { vm.safetyFilter = if (vm.safetyFilter == s) null else s },
                            { Text("${s.label} (${vm.countFor(s)})") })
                    }
                }
                if (!adwareOnly) {
                    SuiteButton(onClick = { vm.smartSelect() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.AutoAwesome, null); Spacer(Modifier.width(8.dp))
                        Text("Selezione intelligente prudente")
                    }
                    Text(
                        "Incrocia UAD-NG con segnali di rischio in nome, descrizione, categoria e brand. " +
                            "Seleziona solo i pacchetti consigliati ed esclude componenti delicati o incerti.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuiteOutlinedButton(onClick = { vm.selectVisible(adwareOnly) }) { Text("Seleziona visibili") }
                    SuiteOutlinedButton(onClick = { vm.clearSelection() }) { Text("Nessuno") }
                }
                SuiteButton(onClick = goRun, enabled = vm.selected.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                    Text("Continua (${vm.selected.size} selezionati)")
                }
                Text("${list.size} pacchetti mostrati", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (list.isEmpty()) item {
            Card(
                Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Nessun pacchetto con questi filtri", fontWeight = FontWeight.Bold)
                    Text(
                        if (adwareOnly)
                            "Nessuna app con segnali pubblicità/adware con questi filtri: " +
                                "prova a cancellare la ricerca o tocca Riscansiona."
                        else if (vm.catFilter == Category.GAMES)
                            "Nessun gioco attivo rilevato: controlla la ricerca, tocca Riscansiona " +
                                "e verifica nel log i conteggi di scansione."
                        else "Prova a cancellare la ricerca o a scegliere un'altra categoria.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        items(list, key = { it.entry.id }) { p ->
            val e = p.entry
            val selected = e.id in vm.selected
            Card(
                Modifier.fillMaxWidth().clickable { vm.toggle(e.id) },
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                ),
                border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                    Checkbox(e.id in vm.selected, { vm.toggle(e.id) })
                    Column(Modifier.weight(1f)) {
                        Text(p.label, fontWeight = FontWeight.Bold)
                        Text(e.id, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Text(vm.descriptionFor(e).ifBlank { "Nessuna descrizione." }, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${e.brand} · ${e.category.label} · " +
                                if (e.inDatabase) "UAD: ${e.safety.label}" else "fuori database",
                            fontSize = 11.sp,
                        )
                        Text(
                            (if (p.isPreinstalled) "Preinstallata" else "Installata da te") +
                                if (p.gameSignals.isNotEmpty())
                                    " · gioco: ${p.gameSignals.joinToString()}" else "",
                            fontSize = 11.sp,
                        )
                        if (p.adware.hasSignal) {
                            Text(
                                "${p.adware.level.label} · punteggio ${p.adware.score}" +
                                    if (p.adware.sdkNames.isNotEmpty()) " · ${p.adware.sdkNames.joinToString()}" else "",
                                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                color = when (p.adware.level) {
                                    AdwareLevel.PROBABLE -> Color(0xFFC62828)
                                    AdwareLevel.ADS -> Color(0xFFF9A825)
                                    else -> Color(0xFF6A1B9A)
                                },
                            )
                            Text(p.adware.reasons.take(3).joinToString(" · "), fontSize = 11.sp)
                        }
                        if (!p.enabled) Text("App attualmente disattivata", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        val advice = vm.adviceFor(p)
                        Text(
                            "Analisi: ${advice.verdict.label} · fiducia ${advice.confidence}%",
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            color = when (advice.verdict) {
                                AdviceVerdict.RECOMMENDED -> Color(0xFF2E7D32)
                                AdviceVerdict.EVALUATE -> Color(0xFFF9A825)
                                AdviceVerdict.AVOID -> Color(0xFFC62828)
                            },
                        )
                    }
                    SuiteIconButton(onClick = { inspected = p }) { Icon(Icons.Filled.Info, "Analisi pacchetto") }
                }
            }
        }
    }
    inspected?.let { pkg ->
        val advice = vm.adviceFor(pkg)
        val ctx = LocalContext.current
        fun open(intent: Intent) { runCatching { ctx.startActivity(intent) }
            .onFailure { vm.message = "Impostazioni non disponibili su questo telefono" } }
        AlertDialog(
            onDismissRequest = { inspected = null },
            title = { Text(pkg.label) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(pkg.entry.id, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Text(
                        (if (pkg.isPreinstalled) "Preinstallata" else "Installata da te") +
                            if (pkg.isGame) " · gioco" else "",
                        fontWeight = FontWeight.Bold,
                    )
                    if (pkg.adware.hasSignal || pkg.adware.suiteWhitelisted) {
                        Text("Pubblicità / Adware: ${pkg.adware.level.label} · punteggio ${pkg.adware.score}",
                            fontWeight = FontWeight.Bold)
                        pkg.adware.reasons.forEach { Text("• $it") }
                        Text("Un SDK pubblicitario da solo non significa malware/adware.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Verdetto rimozione: ${advice.verdict.label} · fiducia ${advice.confidence}%", fontWeight = FontWeight.Bold)
                    advice.reasons.forEach { Text("• $it") }
                    Text(vm.descriptionFor(pkg.entry).ifBlank { "Nessuna descrizione." })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SuiteOutlinedButton(onClick = {
                            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${pkg.entry.id}")))
                        }) { Text("Impostazioni app", maxLines = 1, softWrap = false) }
                        if (!pkg.isPreinstalled) {
                            SuiteOutlinedButton(onClick = {
                                open(Intent(Intent.ACTION_DELETE, Uri.parse("package:${pkg.entry.id}")))
                            }) { Text("Disinstalla", maxLines = 1, softWrap = false) }
                        } else {
                            SuiteOutlinedButton(onClick = {
                                if (pkg.entry.id !in vm.selected) vm.toggle(pkg.entry.id)
                                vm.message = "Selezionata manualmente: rimozione/disattivazione via Shizuku da Esecuzione"
                                inspected = null
                            }) { Text("Seleziona per Shizuku", maxLines = 1, softWrap = false) }
                        }
                        if (pkg.adware.overlay) {
                            SuiteOutlinedButton(onClick = {
                                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${pkg.entry.id}")))
                            }) { Text("Overlay", maxLines = 1, softWrap = false) }
                        }
                        if (pkg.adware.accessibility) {
                            SuiteOutlinedButton(onClick = { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                                Text("Accessibilità", maxLines = 1, softWrap = false)
                            }
                        }
                        if (pkg.adware.notificationListener) {
                            SuiteOutlinedButton(onClick = { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                                Text("Notifiche", maxLines = 1, softWrap = false)
                            }
                        }
                        if (pkg.adware.deviceAdmin) {
                            SuiteOutlinedButton(onClick = { open(Intent(Settings.ACTION_SECURITY_SETTINGS)) }) {
                                Text("Admin dispositivo", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            },
            confirmButton = { SuiteTextButton(onClick = { inspected = null }) { Text("Chiudi") } },
        )
    }
}

// ---------------- Step 3 ----------------
@Composable
fun RunStep(vm: MainViewModel, s: State, onStart: () -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(vm.logs.size) { if (vm.logs.isNotEmpty()) listState.animateScrollToItem(vm.logs.lastIndex) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Step 3 · Esecuzione batch", style = MaterialTheme.typography.headlineMedium)
        Text("${vm.selected.size} pacchetti selezionati")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(vm.disableOnly, { vm.disableOnly = it }, enabled = !vm.running)
            Spacer(Modifier.width(8.dp)); Text("Solo disabilita (invece di rimuovere)")
        }
        ExpressiveProgress(vm.progress, if (vm.running) "Esecuzione in corso…" else null)
        SuiteButton(onClick = onStart, enabled = s == State.READY && vm.selected.isNotEmpty() && !vm.running,
            modifier = Modifier.fillMaxWidth()) {
            Text(if (s == State.READY) "Avvia" else "Shizuku non pronto (vedi Step 1)")
        }
        Card(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            LazyColumn(Modifier.padding(8.dp), state = listState,
                    contentPadding = PaddingValues(bottom = 108.dp)) {
                items(vm.logs.size) { Text(vm.logs[it], fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
        }
    }
}

// ---------------- Step 4 ----------------
@Composable
fun HistoryStep(vm: MainViewModel, s: State, listState: androidx.compose.foundation.lazy.LazyListState) {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    LazyColumn(Modifier.fillMaxSize(), state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Step 4 · Cronologia e ripristino", style = MaterialTheme.typography.headlineMedium) }
        if (vm.history.isEmpty()) item { Text("Nessun pacchetto rimosso finora.") }
        items(vm.history.sortedByDescending { it.ts }, key = { it.id }) { h ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.label.ifBlank { h.id }, fontWeight = FontWeight.Bold)
                        Text(h.id, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Text("${if (h.mode == "disable") "Disabilitato" else "Rimosso"} · ${fmt.format(Date(h.ts))}" +
                            if (h.restored) " · ripristinato" else "", fontSize = 12.sp)
                    }
                    if (!h.restored)
                        SuiteButton(onClick = { vm.restore(h) }, enabled = s == State.READY) { Text("Ripristina") }
                }
            }
        }
    }
}


/** Indicatore di avanzamento ondulato in stile Material 3 Expressive (Pixel). */
@Composable
fun ExpressiveProgress(progress: Float, label: String?) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(0f, (2 * Math.PI).toFloat(),
        infiniteRepeatable(tween(1400), RepeatMode.Restart), label = "phase")
    val bounce by transition.animateFloat(0f, 1f,
        infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "bounce")
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(12.dp))
            // Tre puntini saltellanti Expressive
            Canvas(Modifier.size(width = 64.dp, height = 24.dp)) {
                for (i in 0..2) {
                    val y = size.height / 2 - sin(bounce * Math.PI + i * 0.9).toFloat() * 7f
                    drawCircle(primary, radius = 7f, center = Offset(12f + i * 22f, y))
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val midY = size.height / 2
            drawLine(track, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 10f, cap = StrokeCap.Round)
            val activeWidth = size.width * progress.coerceIn(0f, 1f)
            if (activeWidth > 4f) {
                val path = Path()
                var x = 0f
                while (x <= activeWidth) {
                    val y = midY + sin(x / 28f + phase) * 7f
                    if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                    x += 6f
                }
                drawPath(path, primary, style = Stroke(width = 10f, cap = StrokeCap.Round))
                drawCircle(primary, radius = 11f,
                    center = Offset(activeWidth, midY + sin(activeWidth / 28f + phase) * 7f))
            }
        }
        label?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

// ---------------- Utility ----------------
@Composable
fun UtilityStep(
    vm: MainViewModel, section: String = "utility",
    goFile: () -> Unit = {},
    scrollState: androidx.compose.foundation.ScrollState,
    transferModeState: androidx.compose.runtime.MutableState<String>,
    wifiBandState: androidx.compose.runtime.MutableState<String>,
    customDomainState: androidx.compose.runtime.MutableState<String>,
    goScan: () -> Unit,
) {
    val ctx = LocalContext.current
    // Nessuna chiusura al cambio di schermata interna: il trasferimento continua in
    // background tramite TransferService finché l'utente non preme "Interrompi" nell'app
    // o "Ferma" nella notifica, o finché il trasferimento non termina.
    val vpnRunning by AdBlockVpnService.running.collectAsState()
    val blocked by AdBlockVpnService.blockedCount.collectAsState()
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ctx.startService(Intent(ctx, AdBlockVpnService::class.java))
        } else vm.message = "Permesso VPN non concesso"
    }
    fun openUrl(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { vm.message = "Impossibile aprire il collegamento" }
    }
    Column(Modifier.fillMaxSize().verticalScroll(scrollState)
        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (section == "dati") "Passaggio dati" else "Utility",
            style = MaterialTheme.typography.headlineMedium)
        if (section == "utility") ShareAppCard(vm)
        val transferRunning by LocalTransfer.running.collectAsState()
        val transferUrl by LocalTransfer.url.collectAsState()
        val transferLog by LocalTransfer.log.collectAsState()
        val linkStatus by LocalTransfer.linkStatus.collectAsState()
        val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                val files = uris.map { LocalTransfer.describe(ctx, it) }
                if (LocalTransfer.startSend(ctx, files) == null) vm.message = "Nessuna rete Wi-Fi rilevata"
            }
        }
        val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                runCatching { android.provider.MediaStore.getPickImagesMaxLimit() }
                    .getOrDefault(100).coerceIn(1, 200)
            } else 200)) { uris ->
            if (uris.isNotEmpty()) {
                val files = uris.map { LocalTransfer.describe(ctx, it) }
                if (LocalTransfer.startSend(ctx, files) == null) vm.message = "Nessuna rete Wi-Fi rilevata"
            }
        }
        val contactsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                val vcf = runCatching { MigrationHelper.exportContactsVcf(ctx) }.getOrNull()
                if (vcf == null) vm.message = "Nessun contatto trovato"
                else if (LocalTransfer.startSend(ctx, listOf(vcf)) == null) vm.message = "Nessuna rete Wi-Fi rilevata"
            } else vm.message = "Permesso contatti negato"
        }
        var showApps by remember { mutableStateOf(false) }
        var showMedia by remember { mutableStateOf(false) }
        val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.values.any { it }) showMedia = true else vm.message = "Permesso foto/video negato"
        }
        if (section == "dati" && (transferRunning || LocalTransfer.sessionOpen)) {
            val usbRunning by UsbTransfer.running.collectAsState()
            val usbProgress by UsbTransfer.progress.collectAsState()
            val cableDevices by UsbTransfer.cableDevices.collectAsState()
            val wifiProgress by LocalTransfer.progress.collectAsState()
            val wifiProgressLabel by LocalTransfer.progressLabel.collectAsState()
            LaunchedEffect(Unit) { UsbTransfer.refreshDevices(ctx) }
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("✔ Collegato tramite Wi-Fi", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    Text(linkStatus ?: "Sessione Wi-Fi / Wi-Fi Direct / hotspot attiva: " +
                        "puoi aggiungere il cavo senza interrompere il trasferimento.",
                        style = MaterialTheme.typography.bodySmall)
                    if (transferRunning || wifiProgress > 0f) {
                        ExpressiveProgress(wifiProgress, wifiProgressLabel)
                    }
                    if (usbRunning || usbProgress > 0f) {
                        Text("Progresso combinato Wi-Fi + USB", fontWeight = FontWeight.Bold)
                        ExpressiveProgress(((wifiProgress + usbProgress) / 2f).coerceIn(0f, 1f),
                            "Wi-Fi ${(wifiProgress * 100).toInt()}% · USB ${(usbProgress * 100).toInt()}%")
                    } else {
                        val info = cableDevices.firstOrNull()
                        Text(if (info == null)
                            "Cavo USB: nessun dispositivo rilevato finora. Collega i telefoni " +
                                "con cavo OTG e scegli «Trasferimento file» sull'altro telefono."
                            else "Cavo USB rilevato: ${info.name} · MTP ${if (info.mtp) "sì" else "no"} · " +
                                "Debug USB ${if (info.adb) "sì" else "no"}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    SuiteButton(onClick = {
                        goFile()
                        UsbTransfer.refreshDevices(ctx)
                        if (!usbRunning) UsbTransfer.importFromFirstDevice(ctx)
                    }, Modifier.fillMaxWidth(), enabled = !usbRunning) {
                        Text(if (usbRunning) "Turbo Wi-Fi + USB in corso…"
                            else "Velocizza con cavo USB", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        if (section == "dati") {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Trasferimento locale telefono ↔ telefono", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Stessa rete Wi-Fi di casa, negozio o hotspot. Con GuidedDebloat su entrambi i telefoni tutto avviene dentro l'app, senza browser: " +
                        "niente pubblicità, niente cloud. Il browser resta solo come alternativa.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                var transferMode by transferModeState
                var scannedUrl by remember { mutableStateOf<String?>(null) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Card(modifier = Modifier.weight(1f), shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor =
                            if (transferMode == "invia") MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant),
                        onClick = {
                            transferMode = "invia"
                            val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
                                android.Manifest.permission.NEARBY_WIFI_DEVICES else android.Manifest.permission.ACCESS_FINE_LOCATION
                            if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, permission) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                LocalHotspot.start(ctx)
                            } else {
                                vm.message = "Per l'hotspot temporaneo serve il permesso dispositivi Wi-Fi vicini: tocca Crea hotspot temporaneo qui sotto e concedilo"
                            }
                        }) {
                        Column(Modifier.padding(18.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("⬆", style = MaterialTheme.typography.headlineMedium)
                            Text("Invia", style = MaterialTheme.typography.titleLarge)
                            Text("Mostra QR e scegli i dati", style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    Card(modifier = Modifier.weight(1f), shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor =
                            if (transferMode == "ricevi") MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant),
                        onClick = { transferMode = "ricevi" }) {
                        Column(Modifier.padding(18.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("⬇", style = MaterialTheme.typography.headlineMedium)
                            Text("Ricevi", style = MaterialTheme.typography.titleLarge)
                            Text("Inquadra QR e scarica", style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
                LaunchedEffect(scannedUrl) {
                    val url = scannedUrl ?: return@LaunchedEffect
                    scannedUrl = null
                    if (url.startsWith("WIFI:")) {
                        fun unesc(v: String) = v.replace("\\;", ";").replace("\\,", ",").replace("\\:", ":").replace("\\\\", "\\")
                        val ssid = Regex("S:((?:\\\\.|[^;])+)").find(url)?.groupValues?.get(1)?.let { unesc(it) }
                        val pass = Regex("P:((?:\\\\.|[^;])+)").find(url)?.groupValues?.get(1)?.let { unesc(it) }
                        if (ssid != null && pass != null) {
                            vm.message = "QR hotspot letto: collegamento automatico a $ssid…"
                            val sec = Regex("T:([^;]*)").find(url)?.groupValues?.get(1) ?: "WPA"
                            LocalTransfer.joinHotspot(ctx, ssid, pass, sec)
                        } else vm.message = "QR hotspot non valido"
                        return@LaunchedEffect
                    }
                    val hasHotspot = url.contains("ssid=") && url.contains("pass=")
                    vm.message = if (hasHotspot) "QR letto: collegamento automatico all'hotspot temporaneo…"
                        else "QR letto: collegamento automatico sulla rete locale…"
                    LocalTransfer.downloadInApp(ctx, url, useWifiDirect = hasHotspot)
                }
                val foundPhones by LanDiscovery.found.collectAsState()
                val lanSearching by LanDiscovery.searching.collectAsState()
                val suppressedPhones by LanDiscovery.suppressed.collectAsState()
                var lanSearchRequested by remember { mutableStateOf(false) }
                var showNoPhoneDialog by remember { mutableStateOf(false) }
                // Occupato anche in attesa QR 2 / connessione stabilita: niente popup
                // e niente nuova discovery mentre una sessione è aperta.
                val transferBusy = transferRunning || LocalTransfer.sessionOpen
                LaunchedEffect(transferMode) {
                    if (transferMode == "ricevi" && !transferBusy) {
                        lanSearchRequested = LanDiscovery.listen(reason = "ingresso in Ricevi")
                    }
                }
                LaunchedEffect(transferBusy) {
                    if (transferBusy) {
                        showNoPhoneDialog = false
                        LanDiscovery.stopListen("trasferimento attivo o sessione collegata")
                    }
                }
                LaunchedEffect(lanSearching) {
                    if (lanSearchRequested && !lanSearching) {
                        lanSearchRequested = false
                        if (foundPhones.isEmpty() && transferMode == "ricevi" && !transferBusy) {
                            showNoPhoneDialog = true
                        }
                    }
                }
                val wifiPeers by WifiDirect.peers.collectAsState()
                val wifiStatus by WifiDirect.status.collectAsState()
                val wifiGroup by WifiDirect.groupInfo.collectAsState()
                val nearbyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
                val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                LaunchedEffect(Unit) {
                    if (android.os.Build.VERSION.SDK_INT >= 33 &&
                        androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                if (transferMode == "ricevi") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuiteButton(onClick = {
                        val options = GmsBarcodeScannerOptions.Builder()
                            .setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
                        GmsBarcodeScanning.getClient(ctx, options).startScan()
                            .addOnSuccessListener { barcode ->
                                val value = barcode.rawValue.orEmpty()
                                if (value.startsWith("http") || value.startsWith("WIFI:")) scannedUrl = value
                                else vm.message = "QR letto: $value"
                            }
                            .addOnFailureListener { vm.message = "Scansione QR fallita: ${it.message}" }
                    }, Modifier.weight(1f)) { Text("Inquadra QR") }
                    SuiteOutlinedButton(onClick = {
                        LanDiscovery.clearSuppression("ricerca manuale")
                        lanSearchRequested = LanDiscovery.listen(reason = "ricerca manuale")
                    }, Modifier.weight(1f), enabled = !lanSearching && !transferBusy) {
                        Text(if (lanSearching) "Ricerca in corso…" else "Cerca telefoni")
                    }
                }
                if (lanSearching) {
                    Text("Ricerca di un telefono con GuidedDebloat sulla stessa rete Wi-Fi…",
                        style = MaterialTheme.typography.bodySmall)
                }
                foundPhones.forEach { phone ->
                    SuiteOutlinedButton(onClick = {
                        LanDiscovery.markConnected(phone)
                        LocalTransfer.downloadInApp(ctx, phone.url)
                    }, Modifier.fillMaxWidth(), enabled = !transferBusy) {
                        Text("📱 ${phone.name} · scarica nell'app")
                    }
                }
                }
                // Popup: telefono con l'app rilevato sulla stessa rete.
                val detectedPhone = foundPhones.firstOrNull { phone ->
                    phone.url != transferUrl &&
                        phone.identityKeys.none { it in suppressedPhones }
                }
                if (detectedPhone != null && transferMode == "ricevi" && !transferBusy) {
                    AlertDialog(
                        onDismissRequest = { LanDiscovery.dismiss(detectedPhone) },
                        title = { Text("Telefono rilevato sulla stessa rete") },
                        text = {
                            Text("È stato rilevato ${detectedPhone.name} con GuidedDebloat " +
                                "sulla stessa rete Wi-Fi locale. Vuoi collegarti e avviare il trasferimento?")
                        },
                        confirmButton = {
                            SuiteButton(onClick = {
                                LanDiscovery.markConnected(detectedPhone)
                                vm.message = "Collegamento a ${detectedPhone.name} sulla stessa rete…"
                                LocalTransfer.downloadInApp(ctx, detectedPhone.url, useWifiDirect = false)
                            }) { Text("Collegati") }
                        },
                        dismissButton = {
                            SuiteTextButton(onClick = { LanDiscovery.dismiss(detectedPhone) }) {
                                Text("Non ora")
                            }
                        },
                    )
                }
                // Nessun telefono sulla stessa rete: alternative Wi-Fi Direct / hotspot.
                if (showNoPhoneDialog && transferMode == "ricevi" && !transferBusy) {
                    AlertDialog(
                        onDismissRequest = { showNoPhoneDialog = false },
                        title = { Text("Nessun telefono trovato sulla stessa rete") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Non è stato rilevato un telefono con GuidedDebloat " +
                                    "sulla stessa rete Wi-Fi locale. Puoi usare una di queste alternative:")
                                SuiteOutlinedButton(onClick = {
                                    showNoPhoneDialog = false
                                    val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
                                        android.Manifest.permission.NEARBY_WIFI_DEVICES
                                    else android.Manifest.permission.ACCESS_FINE_LOCATION
                                    if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, permission) !=
                                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                        nearbyPermission.launch(arrayOf(permission))
                                        vm.message = "Concedi il permesso dispositivi Wi-Fi vicini, poi tocca Cerca telefoni vicini"
                                    } else {
                                        WifiDirect.init(ctx); WifiDirect.discover()
                                        vm.message = "Ricerca Wi-Fi Direct avviata: sull'altro telefono tocca Crea gruppo (mittente)"
                                    }
                                }, Modifier.fillMaxWidth()) { Text("Usa Wi-Fi Direct") }
                                SuiteOutlinedButton(onClick = {
                                    showNoPhoneDialog = false
                                    vm.message = "Hotspot temporaneo: sull'altro telefono tocca Invia, " +
                                        "poi qui inquadra prima il QR 1 hotspot e poi il QR 2 trasferimento"
                                }, Modifier.fillMaxWidth()) { Text("Usa hotspot temporaneo") }
                                SuiteOutlinedButton(onClick = {
                                    showNoPhoneDialog = false
                                    LanDiscovery.clearSuppression("ricerca manuale da popup")
                                    lanSearchRequested = LanDiscovery.listen(reason = "ricerca manuale da popup")
                                }, Modifier.fillMaxWidth()) { Text("Cerca ancora sulla stessa rete") }
                            }
                        },
                        confirmButton = {
                            SuiteTextButton(onClick = { showNoPhoneDialog = false }) { Text("Chiudi") }
                        },
                    )
                }
                if (transferMode == "invia" && transferUrl != null) {
                    val qrBitmap = remember(transferUrl) {
                        runCatching {
                            val matrix = QRCodeWriter().encode(transferUrl, BarcodeFormat.QR_CODE, 640, 640)
                            Bitmap.createBitmap(640, 640, Bitmap.Config.RGB_565).apply {
                                for (x in 0 until 640) for (y in 0 until 640)
                                    setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                            }
                        }.getOrNull()
                    }
                    var bubbleShown by remember(transferUrl) { mutableStateOf(false) }
                    LaunchedEffect(transferUrl) { bubbleShown = true }
                    val bubbleScale by androidx.compose.animation.core.animateFloatAsState(
                        if (bubbleShown) 1f else 0.6f,
                        androidx.compose.animation.core.spring(
                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessLow),
                        label = "qrEntrance")
                    Card(Modifier.fillMaxWidth().scale(bubbleScale), shape = RoundedCornerShape(36.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.padding(20.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            val hotspotSsid = LocalHotspot.ssid; val hotspotPass = LocalHotspot.passphrase
                            val wifiQrBitmap = remember(hotspotSsid, hotspotPass) {
                                if (hotspotSsid == null || hotspotPass == null) null else runCatching {
                                    fun esc(v: String) = v.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:")
                                    val qrType = when (LocalHotspot.security) { "wpa3" -> "SAE"; "open" -> "nopass"; else -> "WPA" }
                                    val payload = "WIFI:T:$qrType;S:${esc(hotspotSsid)};P:${esc(hotspotPass)};;"
                                    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 640, 640)
                                    Bitmap.createBitmap(640, 640, Bitmap.Config.RGB_565).apply {
                                        for (x in 0 until 640) for (y in 0 until 640)
                                            setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                                    }
                                }.getOrNull()
                            }
                            Text("1 · Collega all'hotspot", style = MaterialTheme.typography.titleLarge)
                            Text("Sul ricevente: Ricevi → Inquadra QR su questo codice: si collega all'hotspot temporaneo da dentro l'app (conferma la finestra di sistema se compare).",
                                style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            wifiQrBitmap?.let { Image(it.asImageBitmap(), "QR hotspot", Modifier.size(240.dp)) }
                                ?: Text("Hotspot non ancora pronto…", style = MaterialTheme.typography.bodySmall)
                            Text("2 · Avvia il trasferimento", style = MaterialTheme.typography.titleLarge)
                            Text(if (transferUrl?.contains("ssid=") == true)
                                "QR sempre visibile: il ricevente si collega all'hotspot temporaneo e scarica automaticamente."
                                else "QR sempre visibile sulla rete locale. Se l'hotspot si attiva, il QR si aggiorna da solo.",
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            qrBitmap?.let { Image(it.asImageBitmap(), "QR trasferimento", Modifier.size(240.dp)) }
                        }
                    }
                }
                val commonProgress by LocalTransfer.progress.collectAsState()
                val commonProgressLabel by LocalTransfer.progressLabel.collectAsState()
                if (transferRunning || commonProgressLabel != null) {
                    Text(if (transferMode == "invia") "Avanzamento invio" else "Avanzamento ricezione",
                        fontWeight = FontWeight.Bold)
                    ExpressiveProgress(commonProgress, commonProgressLabel)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteOutlinedButton(onClick = { LocalTransfer.cancelDownload() }, Modifier.weight(1f)) {
                            Text("✖ Interrompi")
                        }
                        SuiteButton(onClick = { LocalTransfer.restartDownload(ctx) }, Modifier.weight(1f)) {
                            Text("↻ Riavvia connessione")
                        }
                    }
                    if (commonProgressLabel?.startsWith("✖") == true) {
                        SuiteTextButton(onClick = { com.example.guideddebloat.transfer.WifiJoiner.openWifiPanel(ctx) }) {
                            Text("Apri impostazioni Wi-Fi (collegamento manuale)")
                        }
                    }
                }
                var wifiBandName by wifiBandState
                val wifiBand = WifiBand.entries
                    .firstOrNull { it.name == wifiBandName } ?: WifiBand.AUTO
                Text("1 · Collega i telefoni (hotspot temporaneo)", fontWeight = FontWeight.Bold)
                val hotspotStatus by LocalHotspot.status.collectAsState()
                Text(hotspotStatus ?: "Hotspot temporaneo: non ancora creato. Tocca Invia per crearlo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (hotspotStatus?.contains("attivo") == true)
                        MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WifiBand.entries.forEach { band ->
                        SuiteFilterChip(selected = wifiBand == band, onClick = { wifiBandName = band.name },
                            label = { Text(band.label) })
                    }
                }
                Text("Automatica lascia scegliere ad Android la banda migliore; 5 GHz è più veloce a breve distanza, 2,4 GHz più stabile e compatibile.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuiteOutlinedButton(onClick = {
                        val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
                            android.Manifest.permission.NEARBY_WIFI_DEVICES else android.Manifest.permission.ACCESS_FINE_LOCATION
                        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, permission) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            nearbyPermission.launch(arrayOf(permission))
                            vm.message = "Concedi il permesso dispositivi Wi-Fi vicini, poi tocca di nuovo Crea gruppo"
                        } else { LocalHotspot.start(ctx) }
                    }, Modifier.weight(1f)) { Text("Crea hotspot temporaneo") }
                    SuiteOutlinedButton(onClick = {
                        val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
                            android.Manifest.permission.NEARBY_WIFI_DEVICES else android.Manifest.permission.ACCESS_FINE_LOCATION
                        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, permission) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            nearbyPermission.launch(arrayOf(permission))
                            vm.message = "Concedi il permesso dispositivi Wi-Fi vicini, poi tocca di nuovo Cerca"
                        } else { WifiDirect.init(ctx); WifiDirect.discover() }
                    }, Modifier.weight(1f)) { Text("Cerca telefoni vicini") }
                }
                SuiteOutlinedButton(onClick = {
                    val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
                        android.Manifest.permission.NEARBY_WIFI_DEVICES else android.Manifest.permission.ACCESS_FINE_LOCATION
                    if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, permission) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        nearbyPermission.launch(arrayOf(permission))
                        vm.message = "Concedi il permesso dispositivi Wi-Fi vicini, poi tocca di nuovo Crea gruppo (mittente)"
                    } else { WifiDirect.init(ctx); WifiDirect.createGroup(wifiBand) }
                }, Modifier.fillMaxWidth()) { Text("Crea gruppo (mittente)") }
                wifiStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                wifiGroup?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                linkStatus?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                SuiteOutlinedButton(onClick = {
                    LocalTransfer.cancelDownload(true); WifiDirect.disconnect(); WifiDirect.unregister(ctx); LocalHotspot.stop()
                    com.example.guideddebloat.transfer.WifiJoiner.release()
                    vm.message = "Connessione Wi-Fi chiusa"
                }, Modifier.fillMaxWidth()) { Text("Chiudi connessione Wi-Fi Direct / hotspot") }
                wifiPeers.forEach { peer ->
                    SuiteOutlinedButton(onClick = { WifiDirect.connect(peer, wifiBand) }, Modifier.fillMaxWidth()) {
                        Text("Collega a ${peer.deviceName}")
                    }
                }
                if (transferMode == "invia") {
                    Text("2 · Scegli cosa inviare (mostra QR)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteButton(onClick = {
                            if (android.os.Build.VERSION.SDK_INT >= 33) mediaPermission.launch(arrayOf(
                                android.Manifest.permission.READ_MEDIA_IMAGES,
                                android.Manifest.permission.READ_MEDIA_VIDEO))
                            else mediaPermission.launch(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE))
                        }, Modifier.weight(1f)) { Text("Foto e video") }
                        SuiteButton(onClick = { contactsPermission.launch(android.Manifest.permission.READ_CONTACTS) },
                            Modifier.weight(1f)) { Text("Contatti") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteButton(onClick = { showApps = true }, Modifier.weight(1f)) { Text("Applicazioni") }
                        SuiteOutlinedButton(onClick = {
                            runCatching { filePicker.launch(arrayOf("*/*")) }
                                .onFailure { vm.message = "Impossibile aprire il selettore documenti: ${it.message}" }
                        }, Modifier.weight(1f)) { Text("Documenti") }
                    }
                    Text(
                        "Contatti esportati in .vcf importabile sul nuovo telefono. App trasferite come APK: " +
                            "i dati interni delle app non sono accessibili senza root; le app con split APK vengono elencate con nome pacchetto e collegamento Play Store.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                val usbStatus by UsbTransfer.status.collectAsState()
                val usbLog by UsbTransfer.log.collectAsState()
                Text("Cavo USB", fontWeight = FontWeight.Bold)
                Text("Sezione autonoma in Trasferisci > File e cavo USB: importa da sola via cavo, oppure aggiungi il cavo a questa sessione Wi-Fi per il turbo senza interromperla. Sull'altro telefono scegli «Trasferimento file» (MTP).",
                    style = MaterialTheme.typography.bodySmall)
                SuiteOutlinedButton(onClick = { UsbTransfer.importFromFirstDevice(ctx) }, Modifier.fillMaxWidth()) {
                    Text("Importa via cavo USB (MTP)")
                }
                Text("Turbo Wi-Fi + USB", fontWeight = FontWeight.Bold)
                Text(
                    if (transferBusy) "Il Wi-Fi è già collegato: aggiungendo il cavo, i due canali lavorano in parallelo e si dividono i file senza duplicati."
                    else "Quando il Wi-Fi sarà collegato comparirà il pulsante «Velocizza con cavo USB». Nel frattempo il cavo funziona anche da solo da Trasferisci > File e cavo USB.",
                    style = MaterialTheme.typography.bodySmall,
                )
                SuiteButton(onClick = { UsbTransfer.importFromFirstDevice(ctx) }, Modifier.fillMaxWidth()) {
                    Text("Velocizza con cavo USB", maxLines = 1, softWrap = false)
                }
                usbStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val usbProgress by UsbTransfer.progress.collectAsState()
                val usbProgressLabel by UsbTransfer.progressLabel.collectAsState()
                if (usbProgressLabel != null) ExpressiveProgress(usbProgress, usbProgressLabel)
                usbLog.takeLast(3).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                var autoInstall by remember { mutableStateOf(LocalTransfer.autoInstallEnabled(ctx)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Installa automaticamente le app ricevute", fontWeight = FontWeight.Bold)
                        Text("Con Shizuku attivo, gli APK ricevuti (anche dentro uno ZIP) vengono installati subito, senza tocchi aggiuntivi.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(autoInstall, { autoInstall = it; LocalTransfer.setAutoInstallEnabled(ctx, it) })
                }
                val installChecks by LocalTransfer.installChecks.collectAsState()
                val installDialogVisible by LocalTransfer.installDialogVisible.collectAsState()
                if (installChecks.isNotEmpty()) {
                    val doneCount = installChecks.count {
                        it.status == LocalTransfer.InstallStatus.DONE
                    }
                    SuiteOutlinedButton(onClick = { LocalTransfer.showInstallDialog() },
                        Modifier.fillMaxWidth()) {
                        Text("Checklist installazioni: $doneCount/${installChecks.size} installate")
                    }
                }
                if (installDialogVisible && installChecks.isNotEmpty()) {
                    AlertDialog(
                        onDismissRequest = { LocalTransfer.dismissInstallDialog() },
                        title = { Text("Installazione applicazioni ricevute") },
                        text = {
                            Column(
                                Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                installChecks.forEach { check ->
                                    val icon = when (check.status) {
                                        LocalTransfer.InstallStatus.WAITING -> "⏳"
                                        LocalTransfer.InstallStatus.INSTALLING -> "🔄"
                                        LocalTransfer.InstallStatus.DONE -> "✔"
                                        LocalTransfer.InstallStatus.FAILED -> "✖"
                                        LocalTransfer.InstallStatus.SKIPPED -> "—"
                                    }
                                    Column {
                                        Text("$icon ${check.name}", fontWeight = FontWeight.Bold)
                                        Text(check.detail, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Text("Le app non installate restano in Download/GuidedDebloat " +
                                    "e possono essere installate a mano.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        confirmButton = {
                            SuiteButton(onClick = { LocalTransfer.dismissInstallDialog() }) {
                                Text("Chiudi")
                            }
                        },
                    )
                }
                transferLog.takeLast(4).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("I file ricevuti vengono salvati in Download/GuidedDebloat. Il collegamento contiene un token temporaneo.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (showMedia) {
            val summary = remember { runCatching { MediaLibrary.scan(ctx) }.getOrNull() }
            AlertDialog(
                onDismissRequest = { showMedia = false },
                title = { Text("Libreria multimediale") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (summary == null) Text("Impossibile leggere la libreria multimediale.")
                        else {
                            Text("📷 Foto: ${summary.photos.size} · ${LocalTransfer.formatSize(summary.photoBytes)}")
                            Text("🎬 Video: ${summary.videos.size} · ${LocalTransfer.formatSize(summary.videoBytes)}")
                            Text("Totale: ${summary.photos.size + summary.videos.size} elementi · ${LocalTransfer.formatSize(summary.photoBytes + summary.videoBytes)}",
                                fontWeight = FontWeight.Bold)
                            Text("Nessun limite di 200 elementi: viene trasferita l'intera categoria scelta.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SuiteButton(onClick = {
                            showMedia = false
                            val files = summary?.photos.orEmpty()
                            if (files.isEmpty()) vm.message = "Nessuna foto trovata"
                            else if (LocalTransfer.startSend(ctx, files) == null) vm.message = "Nessuna rete Wi-Fi rilevata"
                        }, Modifier.fillMaxWidth()) { Text("Invia tutte le foto") }
                        SuiteButton(onClick = {
                            showMedia = false
                            val files = summary?.videos.orEmpty()
                            if (files.isEmpty()) vm.message = "Nessun video trovato"
                            else if (LocalTransfer.startSend(ctx, files) == null) vm.message = "Nessuna rete Wi-Fi rilevata"
                        }, Modifier.fillMaxWidth()) { Text("Invia tutti i video") }
                        SuiteButton(onClick = {
                            showMedia = false
                            val files = summary?.let { it.photos + it.videos }.orEmpty()
                            if (files.isEmpty()) vm.message = "Nessun elemento trovato"
                            else if (LocalTransfer.startSend(ctx, files) == null) vm.message = "Nessuna rete Wi-Fi rilevata"
                        }, Modifier.fillMaxWidth()) { Text("Invia foto + video") }
                    }
                },
                dismissButton = { SuiteTextButton(onClick = { showMedia = false }) { Text("Annulla") } },
            )
        }
        if (showApps) {
            val apps = remember { runCatching { MigrationHelper.userApps(ctx) }.getOrDefault(emptyList()) }
            var chosen by remember { mutableStateOf(setOf<String>()) }
            AlertDialog(
                onDismissRequest = { showApps = false },
                title = { Text("Applicazioni da trasferire (${chosen.size})") },
                text = {
                    LazyColumn(Modifier.height(420.dp)) {
                        items(apps, key = { it.packageName }) { app ->
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    chosen = if (app.packageName in chosen) chosen - app.packageName else chosen + app.packageName
                                }.padding(vertical = 4.dp)) {
                                Checkbox(app.packageName in chosen, {
                                    chosen = if (app.packageName in chosen) chosen - app.packageName else chosen + app.packageName
                                })
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, fontWeight = FontWeight.Bold)
                                    Text("${app.packageName} · ${LocalTransfer.formatSize(app.size)}", fontSize = 11.sp)
                                    if (app.splitApk) Text("Split APK: base + tutti gli split, installazione in un'unica sessione",
                                        fontSize = 11.sp, color = Color(0xFFF9A825), fontWeight = FontWeight.Bold)
                                }
                                if (app.splitApk) SuiteIconButton(onClick = {
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,
                                        android.net.Uri.parse("https://play.google.com/store/apps/details?id=${app.packageName}"))) }
                                }) { Icon(Icons.Filled.ShoppingCart, "Apri nel Play Store") }
                            }
                        }
                    }
                },
                confirmButton = {
                    SuiteTextButton(onClick = {
                        val selected = apps.filter { it.packageName in chosen }
                        showApps = false
                        if (selected.isEmpty()) vm.message = "Nessuna app selezionata"
                        else if (LocalTransfer.startSend(ctx, MigrationHelper.appFiles(ctx, selected)) == null)
                            vm.message = "Nessuna rete Wi-Fi rilevata"
                    }) { Text("Invia selezionate") }
                },
                dismissButton = { SuiteTextButton(onClick = { showApps = false }) { Text("Annulla") } },
            )
        }
        }
        if (section == "utility") {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("AdBlock integrato (VPN locale)", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Blocca domini pubblicitari e di tracking a livello DNS, senza root e senza installare AdAway. " +
                        "È una VPN locale sul telefono: il traffico non passa da un nostro server. " +
                        "Nota: Android consente una sola VPN attiva alla volta.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (vpnRunning) "● Attivo · $blocked richieste bloccate in questa sessione"
                    else "○ Non attivo",
                    fontWeight = FontWeight.Bold,
                )
                SuiteButton(
                    onClick = {
                        if (vpnRunning) {
                            ctx.startService(Intent(ctx, AdBlockVpnService::class.java)
                                .setAction(AdBlockVpnService.ACTION_STOP))
                        } else {
                            val prepare = VpnService.prepare(ctx)
                            if (prepare != null) vpnLauncher.launch(prepare)
                            else ctx.startService(Intent(ctx, AdBlockVpnService::class.java))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (vpnRunning) "Disattiva AdBlock" else "Attiva AdBlock") }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Filtri AdBlock consigliati", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Consenti annunci shopping Google", fontWeight = FontWeight.Bold)
                        Text("Lascia aprire i link sponsorizzati con prezzi e offerte: googleadservices.com e www.googleadservices.com.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(vm.allowShoppingAds, { vm.updateAllowShoppingAds(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Blocca DoubleClick", fontWeight = FontWeight.Bold)
                        Text("Blocca ad.doubleclick.net e la rete pubblicitaria DoubleClick. Se un link shopping non si apre, prova a disattivarlo.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(vm.blockDoubleClick, { vm.updateBlockDoubleClick(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Blocca tracking e analytics", fontWeight = FontWeight.Bold)
                        Text("Filtro generale per domini pubblicitari, telemetria e tracciamento noti.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(vm.blockTracking, { vm.updateBlockTracking(it) })
                }
                var customDomain by customDomainState
                OutlinedTextField(customDomain, { customDomain = it }, Modifier.fillMaxWidth(),
                    label = { Text("Dominio personalizzato, es. ads.example.com") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuiteButton(onClick = { vm.addCustomBlockedDomain(customDomain); customDomain = "" }, Modifier.weight(1f)) { Text("Blocca dominio") }
                    SuiteOutlinedButton(onClick = { vm.addCustomAllowedDomain(customDomain); customDomain = "" }, Modifier.weight(1f)) { Text("Consenti dominio") }
                }
                if (vm.customBlockedDomains.isNotEmpty()) {
                    Text("Domini bloccati da te", fontWeight = FontWeight.Bold)
                    vm.customBlockedDomains.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d, Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                            SuiteIconButton(onClick = { vm.removeCustomBlockedDomain(d) }) { Icon(Icons.Filled.Delete, "Rimuovi filtro") }
                        }
                    }
                }
                if (vm.customAllowedDomains.isNotEmpty()) {
                    Text("Domini consentiti da te", fontWeight = FontWeight.Bold)
                    vm.customAllowedDomains.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d, Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                            SuiteIconButton(onClick = { vm.removeCustomAllowedDomain(d) }) { Icon(Icons.Filled.Delete, "Rimuovi eccezione") }
                        }
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Servizi pubblicitari nel sistema", style = MaterialTheme.typography.titleMedium)
                Text("Apri la scansione filtrata su telemetria/pubblicità e usa la selezione intelligente prudente.")
                SuiteButton(onClick = { vm.catFilter = Category.TELEMETRY; goScan() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cerca servizi pubblicitari da rimuovere")
                }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val errorLog by com.example.guideddebloat.AppLog.entries.collectAsState()
            if (errorLog.isNotEmpty()) {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("⚠ Registro errori", style = MaterialTheme.typography.titleMedium)
                        errorLog.takeLast(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SuiteButton(onClick = {
                                val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("GuidedDebloat errori",
                                    com.example.guideddebloat.AppLog.text()))
                                vm.message = "Registro errori copiato: incollalo in chat"
                            }, Modifier.weight(1f)) { Text("Copia registro") }
                            SuiteOutlinedButton(onClick = { com.example.guideddebloat.AppLog.clear() },
                                Modifier.weight(1f)) { Text("Cancella") }
                        }
                    }
                }
            }
            Text("Strumenti esterni", style = MaterialTheme.typography.titleMedium)
                SuiteOutlinedButton(onClick = { openUrl("https://github.com/AdAway/AdAway/releases") }, Modifier.fillMaxWidth()) {
                    Text("Scarica AdAway (GitHub ufficiale)")
                }
                SuiteOutlinedButton(onClick = { openUrl("https://f-droid.org/packages/org.adaway/") }, Modifier.fillMaxWidth()) {
                    Text("AdAway su F-Droid")
                }
                SuiteOutlinedButton(onClick = { openUrl("https://adguard-dns.io/it/public-dns.html") }, Modifier.fillMaxWidth()) {
                    Text("AdGuard DNS pubblico")
                }
                SuiteOutlinedButton(onClick = { openUrl("https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation") }, Modifier.fillMaxWidth()) {
                    Text("Database UAD-NG su GitHub")
                }
                Text(
                    "Per il DNS privato di sistema: Impostazioni → Rete e Internet → DNS privato → " +
                        "dns.adguard-dns.com (alternativa senza VPN).",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        }

    }
}
