# Changelog

## [7.9.0] - 2027-01-02

- Interfaccia "Cosa vuoi fare?" (piano UI suite, una app alla volta): menu in testa con stato sempre visibile (attività, Shizuku, app mostrate/selezionate, probabile adware/pubblicità, AdBlock) e una sezione alla volta: App, Pubblicità / Adware, Utility, Trasferisci. Prima schermata App (debloat guidato Stato/Scansione/Esecuzione/Cronologia); niente barra inferiore, contenuto fino alla navbar di sistema e ingranaggio Aspetto sollevato sopra gli insets.
- Pubblicità / Adware diventa sezione dedicata: stessa scansione, stessa lista e stessa selezione di App > Scansione, filtrata sui segnali adware e in ordine di rischio, senza toccare il filtro categoria di App. Trasferisci riunisce Passaggio dati e File e cavo USB (prima schede Dati e File). La vecchia Home era solo navigazione: ora è il menu in testa.
- Stato in memoria cambiando sezione: scroll di ogni sezione, ricerca/filtri/selezione, modo Invia/Ricevi, banda Wi-Fi, dominio personalizzato e ruolo Trasferimento file non si azzerano. Etichette intere (chip a capo interi a carattere grande), Indietro coerente: Aspetto torna alla sezione di partenza, sezione non principale torna ad App, sotto-scheda App torna a Stato.
- Nessuna funzione rimossa: debloat Shizuku/ADB, scansione pubblicità/adware, AdBlock e filtri, Condividi app, passaggio dati, trasferimento file, cavo USB e TV Box invariati. Stessa firma, aggiornamento diretto con dati conservati.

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
