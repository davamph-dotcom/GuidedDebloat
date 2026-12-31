# Changelog

## [7.8.3] - 2026-12-31

- Pannello rapido: pressione lunga sull'ingranaggio flottante apre tema Chiaro/Scuro/Sistema, animazioni on/off con preset Morbido/Fluido/Vivace e i quattro sfondi con anteprima, con effetto immediato restando sulla sezione corrente. Chiusura con tocco fuori, trascino in giù o Indietro; pulsante "Apri Aspetto completo", suggerimento una tantum, tocco singolo invariato verso Aspetto.
- Debloat, scansione pubblicità/adware e trasferimenti invariati. Stessa firma, aggiornamento diretto con dati conservati.

## [7.8.2] - 2026-12-31

- Corretta regressione SuiteMotion all'apertura: la prima schermata restava traslata a destra e tagliata fuori schermo (progresso transizione iniziale 1 invece di 0). Ora nasce assestata; animazioni al cambio sezione invariate.
- Test di regressione aggiunto. Stessa firma, aggiornamento diretto con dati conservati.

## [7.8.1] - 2026-12-31

- Nuova icona launcher della suite (artwork glossy navy approvato: telefono, scudo con spunta e scopa luminosa), integrata come icona adattiva a tutto campo; simbolo interamente visibile con maschere tonda, squircle e quadrata.
- Solo icona: nessuna funzione cambiata (debloat Shizuku/ADB, scansione pubblicità/adware, trasferimenti e TV Box invariati), stessa firma, aggiornamento diretto con dati conservati.

## [7.8.0] - 2026-12-31

- Animazioni interfaccia SuiteMotion (stessa taratura approvata della suite): preset Morbido / Fluido (predefinito) / Vivace e interruttore "Animazioni interfaccia" in Aspetto, scala animazioni di sistema rispettata.
- Barra sezioni con indicatore a pillola che scorre e si assesta a molla, transizioni tra sezioni/sotto-schede Debloat/Aspetto, pressione a molla su pulsanti, chip, icone e ingranaggio Aspetto, card Aspetto a espansione a molla, pre-riscaldamento anti-laggata al primo tocco.
- Sfondo Cerchi ridisegnato in Canvas (niente blur ricalcolato a ogni frame); sfondo e transizioni in pausa durante scansione, debloat e trasferimento. Righe delle liste pacchetti/adware e progresso operazioni volutamente senza animazioni, per non disturbare selezione, fluidità e leggibilità.
- Nessuna funzione cambiata: debloat Shizuku/ADB, scansione pubblicità/adware, trasferimenti e TV Box invariati.

## [7.7.5] - 2026-12-27

- Rilevamento pubblicità/adware su tutte le app installate (sistema e utente, giochi inclusi): nuova categoria "Pubblicità / Adware" con livelli Probabile adware / Contiene pubblicità / Da controllare, punteggio e motivi leggibili per app.
- Analisi locale trasparente: SDK pubblicitari noti (AdMob, Unity Ads, AppLovin, ironSource, Meta Audience Network e altri), overlay, accessibilità, accesso notifiche, amministratore dispositivo, installazione di altre app, origine di installazione, app nascoste. Un SDK pubblicitario da solo non significa malware.
- Mai selezione automatica di app installate dall'utente o probabile adware; azioni per app: impostazioni, disinstalla, overlay/accessibilità/notifiche/admin, selezione manuale per rimozione Shizuku delle preinstallate.

## [7.7.4] - 2026-12-24

- Aggiornamenti OTA: sezione Aggiornamenti in Aspetto, controllo manuale via update.json, download con verifica SHA-256/package/firma e conferma Android (niente installazione silenziosa).


## [7.7.3] - 2026-12-21

- Prima pubblicazione pubblica del codice sorgente su GitHub.
- Repository pubblicato con licenza GPL-3.0.
- Le prossime versioni saranno aggiunte qui a ogni aggiornamento.
