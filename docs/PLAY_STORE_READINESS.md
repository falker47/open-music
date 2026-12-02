# Open Music — verifiche per la prima pubblicazione Google Play

Stato al 2 dicembre 2026: l'app è sulla traccia di **test interno** di Play
(F1 #8 chiusa); la **produzione non è autorizzata** prima del test chiuso (F14 #21)
e degli scenari qui sotto su dispositivo. La PR #1 è unita su `main` dal 19/11/2026;
il lavoro procede per fette: una issue `fetta` e una Draft PR per ogni fetta.
Questo registro non è una certificazione del comportamento su dispositivo.

## Architettura e qualità

- Kotlin/Compose, Media3 ExoPlayer con sessione nel servizio; player indipendente
  dal ciclo di vita dell'Activity. SQLite/Room non utilizzati.
- Playlist locali atomiche e JSON portabile v1 invariato; matching conservativo
  SHA-256 e cache locale persistente con verifiche della generazione MediaStore.
- Accesso a MediaStore consentito solo dopo permesso; Google Drive
  sincronizzazione playlist manuale e backup audio manuale separato.
- UI scura e accento `#ED8840`; transizioni discrete delle schermate senza
  modifiche al servizio di riproduzione.
- Nessun testo da Internet: l'adapter lrc.red è stato tolto dal codice (F3 #10);
  restano i testi incorporati nei file.

## Build e pacchetti

- Target Android API 36, min API 26, compile API 36.
- La configurazione release usa R8 e resource shrinking. La build `qa`
  rimane firmata stabilmente e non minificata; la variante `qaOptimized`
  usa R8 e **la medesima chiave QA** per il test sul dispositivo.
- `bundleRelease` è firmato solo con la **chiave di upload dedicata**
  (secret `OPEN_MUSIC_UPLOAD_SIGNING`); senza, l'AAB resta non firmato e la CI
  non lo pubblica. Regole, controlli e custodia in [RELEASE_SIGNING.md](RELEASE_SIGNING.md).
  La chiave QA NON diventa automaticamente una chiave di produzione.
- Il workflow PR misura dimensioni di APK debug, APK release, AAB e quota
  compressa DEX/native/risorse; le dimensioni di download per dispositivo
  vanno verificate con bundletool o Play Console, non dedotte dall'AAB.
- Pagine di memoria da 16 KB: il job `play-bundle` controlla a ogni run le `.so`
  arm64-v8a e x86_64 dell'AAB release (segmenti LOAD ELF ≥ 16 KB) e, negli APK
  divisi che bundletool ne genera, l'allineamento zip delle `.so` non compresse
  (`zipalign -c -P 16`); un self-test con campioni non allineati deve fallire
  ([`scripts/check-16kb-alignment.sh`](../scripts/check-16kb-alignment.sh), F10 #17).
  Oggi l'unica libreria nativa è `libandroidx.graphics.path.so` (graphics-path 1.0.1), conforme.

## Test Android reali ancora da eseguire

1. **Riproduzione:** MP3/FLAC, cuffie/Bluetooth, focus audio, Home, blocco
   schermo, notifiche, interruzioni, controllo della coda e seek.
2. **Dati:** 0/1/molte playlist, modifica ed eliminazione, import/export JSON,
   chiusura/riavvio, riconciliazione SHA, file spostati/rinominati o mancanti,
   dati ancora presenti dopo aggiornamento sulla **stessa firma QA**.
3. **Compatibilità:** Android 8–16, gesture e pulsanti Back, tema/insets,
   schermi stretti, font grandi, TalkBack, movimento ridotto e gestione
   dei permessi negati.
4. **Prestazioni:** circa 800 brani, tempi di avvio, scansione e cache
   fredda/calda, memoria, jank, consumo batteria e rete; non inferire
   prestazioni dal semplice successo di Gradle.
5. **R8:** installare la variante `app-qa-optimized.apk`, confrontarla
   alla QA non minificata, ripetere i percorsi player + Google OAuth/Drive,
   verificare l'assenza di classi eliminate necessarie tramite reflection
   o serializzazione. Regole, round-trip del codec e passo manuale in
   [ANDROID_LIBRARY_QA.md](ANDROID_LIBRARY_QA.md#f10-17--build-store-r8-percorso-rapido-e-misure).
6. **Google Drive:** OAuth su dispositivo reale, sincronizzazione offline
   e conflitti, backup audio su rete Wi-Fi e ripristino senza sovrascritture.

## Bloccanti Play Console / prodotto

- Politica privacy: verificare [bozza](../PRIVACY.md) con il comportamento
  definitivo, predisporre URL pubblico stabile **e accesso dall'app**.
- Data Safety coerente con letture audio, archiviazione locale, Android Auto
  Backup, Google Drive facoltativo e dipendenze: bozza in
  [DATA_SAFETY.md](DATA_SAFETY.md), permessi e host motivati e controllati in CI in
  [RELEASE_SURFACE.md](RELEASE_SURFACE.md); da verificare con l'account.
- Dichiarazione `mediaPlayback` foreground service: descrizione, impatto
  interruzione e video dimostrativo richiesto in Play Console.
- Chiave upload/Play App Signing e firma OAuth Android per certificato Play;
  ID package `io.github.falker47.openmusic` e regola del versionCode in
  [RELEASE_SIGNING.md](RELEASE_SIGNING.md); provati su Internal testing il
  02/12/2026 (F1 #8). Resta il client OAuth Android per il certificato di Play App
  Signing (F8).
- Scheda store: testo e screenshot accurati, icona, feature graphic,
  categoria, classificazione contenuti, target audience e dati di contatto.
- Licenze/attribuzioni dipendenze e asset: audit della release ridotta.
- Verificare l'eventuale obbligo di closed testing e accesso produzione
  **sull'account di Open Music**, senza riutilizzare automaticamente
  test effettuati per altre app.
- Non dichiarare completata la verifica R8 o il QA telefono prima di una
  prova effettiva dell'APK ottimizzato.

La distribuzione dei pacchetti via GitHub Releases è **QA sperimentale**,
non equivale a Play Store né autorizza il merge di una PR.
