# Songstash — Spec v1 (Play Store)

**Stato:** APPROVATA da Maurizio il 29/11/2026. Decisioni in [DECISIONS.md](DECISIONS.md).

## Problema
Chi ha una collezione propria di MP3/FLAC non ha un player Android che tratti le playlist come dati portabili. Se sposti o rinomini un file, cambi telefono o cambi cloud, le playlist si rompono, e le alternative spingono verso lo streaming e il tracciamento.

## Utenti
Persone con musica locale propria su Android 8+ (min API 26), che tengono alla privacy e a volte usano due dispositivi. Il primo utente è Maurizio.

## User stories v1
1. Apro l'app, concedo il permesso audio e vedo la mia libreria divisa in **Musica** e **Altri audio**, con classificazione manuale reversibile.
2. Ascolto con coda, seek, shuffle e repeat, anche a schermo bloccato e da notifica, cuffie e Bluetooth.
3. Creo più playlist con ordine e duplicati preservati; dopo un riavvio le ritrovo uguali.
4. Esporto e importo una playlist JSON v1. I brani si ricollegano per SHA-256 anche se sono stati spostati o rinominati; quelli che mancano restano visibili e non vengono mai collegati in modo errato.
5. Collego Google Drive (opt-in) e sincronizzo a mano le playlist, scegliendo io in caso di conflitto (tieni locale / usa remota / duplica).
6. Faccio il backup su Drive di brani scelti o della libreria intera e li ripristino su un secondo telefono con verifica SHA-256, senza sovrascrivere nulla. L'auto-upload è opzionale e funziona solo ad app aperta, solo su Wi-Fi.
7. Vedo i testi già incorporati nei miei file, se ci sono.
8. Uso l'app in italiano o in inglese.

## Fuori scope v1
Upload in background ad app chiusa (WorkManager), streaming da cloud, pCloud, client Windows, Android Auto, testi da Internet (l'adapter lrc.red va escluso dalla build store), pubblicità, analytics, crash reporting di terzi, acquisti. Nessuna modifica al formato JSON v1.

## Stack
Kotlin, Jetpack Compose, Media3 (ExoPlayer + MediaSessionService), modulo `core` in Kotlin/JVM puro, Google Drive REST con `drive.appdata` (playlist) e `drive.file` (audio), Gradle 8.13 / AGP 8.11.1 / JDK 17, target API 36. Build `release` con R8, AAB firmato con una chiave di upload dedicata e Play App Signing. ID pacchetto `io.github.falker47.songstash`. Testi in `strings.xml` (en predefinito, it). Privacy policy e homepage su GitHub Pages (`falker47.github.io/songstash`).

## Criteri di successo
- App in **produzione** sul Play Store con l'account personale, dopo un test chiuso di ≥12 tester per 14 giorni consecutivi.
- Tutti gli scenari di `PLAY_STORE_READINESS.md` (riproduzione, dati, compatibilità, prestazioni su ~800 brani, R8, Drive con due account e due dispositivi) segnati **PASS su dispositivo reale**, non dedotti dalla CI.
- Schermata di consenso OAuth verificata da Google per il client Play, Data Safety e dichiarazione FGS `mediaPlayback` approvate.
- Zero auto-link errati e nessun file utente cancellato o sovrascritto in tutti i test.

## Rischi
- **Verifica OAuth Google:** `drive.file` e `drive.appdata` risultano scope non sensibili nella documentazione Google (29/11/2026), quindi niente revisione degli scope sensibili; resta la verifica del brand (nome, logo, homepage e privacy policy su dominio verificato).
- **Test chiuso:** trovare 12 tester attivi per 14 giorni è un vincolo umano, non tecnico.
- **Debito QA:** molte funzioni sono scritte ma non provate su dispositivo; il cambio di ID pacchetto obbliga a reinstallare le QA attuali.
- **Pagine da 16 KB:** `libandroidx.graphics.path.so` è ancora da verificare per arm64 e x86_64.
- **Nome «Songstash»:** scelto il 15/12/2026 (#30) dopo il controllo su WIPO Global Brand Database, Play Store e App Store; prima del merge della rinomina Maurizio fa la ricerca su TMview (classe 9). Il nome precedente non era utilizzabile (vedi [DECISIONS.md](DECISIONS.md)).
