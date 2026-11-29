# Firma release e Play upload (F1, #8)

Come nasce l'AAB che va su Play, con quale identità e firma, e dove stanno i segreti.
In questo file e nel repository ci sono solo dati **pubblici**: nomi, regole, impronte dei certificati.

## Identità delle varianti

| Variante | `applicationId` | Nome nel launcher | Firma | Dove va |
| --- | --- | --- | --- | --- |
| `release` (AAB) | `io.github.falker47.openmusic` | Open Music | chiave di **upload** | Play Console, a mano |
| `qa`, `qaOptimized` (APK) | `io.github.falker47.openmusic.qa` | Open Music QA | chiave **QA** | prerelease GitHub `qa-*` |
| `debug` (APK) | `io.github.falker47.openmusic.debug` | Open Music Debug | debug del runner | solo CI |

Il namespace Kotlin resta `app.openmusic`. Le tre identità si installano una accanto all'altra.
Le QA installate prima con `app.openmusic` non si aggiornano: esporta le playlist JSON v1 e reinstalla.
Il client OAuth Android di `app.openmusic` non vale per `.qa`: per `.qa` ne esiste già uno dedicato (stesso SHA-1 QA); quello del pacchetto Play arriva con F8.

## Versioni

- `versionName`: una sola fonte, `openMusicVersionName` in [`gradle.properties`](../gradle.properties).
- `versionCode` = ora del commit HEAD (committer time, secondi UTC) − `1735689600` (2025-01-01T00:00:00Z).
  Stesso commit, stesso codice; ogni commit successivo ha un codice più alto. Il limite Play (2.100.000.000) arriva nel 2091.
  Play rifiuta un AAB con codice non superiore all'ultimo caricato, quindi un commit "più vecchio" non passa mai.
  Una build release senza git (nessun commit leggibile) si ferma con errore.
- Controlli: `gradle :app:verifyVersionCodeRule` (vettori fissi della regola) e
  [`scripts/check-release-bundle.sh`](../scripts/check-release-bundle.sh), che ricalcola i valori attesi
  senza Gradle e li confronta con il manifest dentro l'AAB.

## Chiave di upload

1. Su Windows, dalla cartella del repository: `powershell -ExecutionPolicy Bypass -File scripts\prepare-upload-signing.ps1`.
   Crea `%USERPROFILE%\.open-music\open-music-upload.p12` (alias `openmusic-upload`, RSA 4096, ~27 anni).
   Se il file esiste già **non lo sostituisce**: chiede la password e lo ricontrolla.
2. Lo script copia negli appunti il contenuto del secret e stampa solo le impronte SHA-1 e SHA-256 (pubbliche).

**Custodia.** La password va nel gestore di password. Il file `.p12` va in due copie offline
(per esempio una chiavetta cifrata e un secondo supporto), mai nel repository, in chat, in una issue o in una cartella sincronizzata in chiaro.
Con Play App Signing la chiave che firma l'app per gli utenti la custodisce Google: se perdi la chiave di upload,
chiedi la reimpostazione in Play Console (Integrità app), ma intanto non puoi caricare aggiornamenti.

## Secret e impronta attesa

- Secret Actions del repository: **`OPEN_MUSIC_UPLOAD_SIGNING`**, JSON `{"keystoreBase64": "...", "password": "..."}`
  (Base64 è una codifica, non una cifratura: il valore va solo nel campo secret di GitHub).
- Impronta attesa: [`.github/signing/upload-certificate.sha256`](../.github/signing/upload-certificate.sha256),
  prima riga non commentata = SHA-256 del certificato di upload. È pubblica e si committa.

## Cosa fa la CI (job `play-bundle`)

| Evento | Secret | Risultato |
| --- | --- | --- |
| `pull_request` | mai letto | auto-test del controllo con chiave usa e getta; nessun AAB firmato pubblicato; avviso "No signed AAB" |
| `push` (`main`, `feat/**`, `fix/**`) o avvio manuale | assente | come sopra, con avviso "secret OPEN_MUSIC_UPLOAD_SIGNING is not configured" |
| `push` o avvio manuale | presente, impronta non committata | il job fallisce e chiede di committare l'impronta |
| `push` o avvio manuale | presente, impronta committata | AAB firmato, verificato e pubblicato nella prerelease `play-<sha12>` con `upload-signing-info.txt` |

Il controllo ([`scripts/verify_release_bundle.py`](../scripts/verify_release_bundle.py)) legge l'AAB costruito con bundletool 1.18.1
(da Google Maven, task `:app:bundletool`) e con `jarsigner`/`keytool`, e rifiuta: package diverso, `versionCode`/`versionName`
diversi dalla regola, app `debuggable`, firma assente o incompleta, più di un firmatario, certificato diverso da quello atteso.
L'auto-test ([`scripts/test-release-bundle-checks.sh`](../scripts/test-release-bundle-checks.sh)) dimostra a ogni run che
l'AAB giusto passa e che firma rimossa, certificato diverso e package diverso vengono rifiutati.

Per un AAB firmato da un branch che non è `main`/`feat/**`/`fix/**`: avvio manuale del workflow
"Android build and core tests" scegliendo il branch.

## Play Console (a mano, nessuna pubblicazione dalla CI)

1. Crea l'app in [Play Console](https://play.google.com/console) con il package `io.github.falker47.openmusic`.
2. Test interno: crea una release, lascia attivo Play App Signing (chiave generata da Google), carica `app-release.aab`
   della prerelease `play-<sha12>` e controlla che `upload-signing-info.txt` riporti lo stesso commit.
3. Aggiungi il tuo account ai tester e installa dal link di partecipazione.
4. Copia qui sotto le impronte del certificato di firma app da Integrità app.

## Impronte dei certificati (pubbliche, servono all'OAuth di F8)

| Certificato | SHA-1 | SHA-256 |
| --- | --- | --- |
| Upload (`openmusic-upload`) | `40:A9:B2:DC:2B:9D:9D:64:77:0F:38:98:6C:AA:AA:38:10:97:AF:2C` | `9B:CD:EC:65:D5:E3:BB:6B:BE:6E:DD:CE:0A:98:1E:2C:E7:1A:75:0E:10:53:8A:A3:14:89:53:A4:92:1F:85:18` |
| Firma app (Play App Signing) | da compilare | da compilare |
