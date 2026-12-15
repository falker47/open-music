# Firma release e Play upload (F1, #8)

Come nasce l'AAB che va su Play, con quale identità e firma, e dove stanno i segreti.
In questo file e nel repository ci sono solo dati **pubblici**: nomi, regole, impronte dei certificati.

## Identità delle varianti

| Variante | `applicationId` | Nome nel launcher | Firma | Dove va |
| --- | --- | --- | --- | --- |
| `release` (AAB) | `io.github.falker47.songstash` | Songstash | chiave di **upload** | Play Console, a mano |
| `qa`, `qaOptimized` (APK) | `io.github.falker47.songstash.qa` | Songstash QA | chiave **QA** | prerelease GitHub `qa-*` |
| `debug` (APK) | `io.github.falker47.songstash.debug` | Songstash Debug | debug del runner | solo CI |

Namespace Kotlin e package sono `app.songstash`. Le tre identità si installano una accanto all'altra.
Le installazioni con un ID precedente alla rinomina (#30) non si aggiornano: esporta le playlist JSON v1 e reinstalla.
Ogni client OAuth Android vale per un solo ID e un solo SHA-1: dopo la rinomina servono client nuovi per `.qa` (SHA-1 QA)
e per il pacchetto Play (SHA-1 di Play App Signing della nuova app).

## Nomi storici della firma

La rinomina in Songstash (#30) **non tocca** i nomi legati a chiavi e secret già esistenti, perché cambiarli vorrebbe dire
rifare secret e keystore:

- secret Actions `OPEN_MUSIC_UPLOAD_SIGNING` e `OPEN_MUSIC_QA_SIGNING`, e le variabili `OPEN_MUSIC_*` che la CI e
  [`app/build.gradle.kts`](../app/build.gradle.kts) ne ricavano;
- alias `openmusic-upload` e `openmusic-qa`;
- keystore locali in `%USERPROFILE%\.open-music\` (gli script `prepare-*-signing.ps1` li cercano lì);
- impronte in [`.github/signing/`](../.github/signing/).

La chiave di upload resta la stessa anche per la nuova app Play.

## Versioni

- `versionName`: una sola fonte, `songstashVersionName` in [`gradle.properties`](../gradle.properties).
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

1. Crea l'app in [Play Console](https://play.google.com/console) con il package `io.github.falker47.songstash`.
2. Test interno: crea una release, lascia attivo Play App Signing (chiave generata da Google), carica `app-release.aab`
   della prerelease `play-<sha12>` e controlla che `upload-signing-info.txt` riporti lo stesso commit.
3. Aggiungi il tuo account ai tester e installa dal link di partecipazione.
4. Copia qui sotto le impronte del certificato di firma app da Integrità app.

## Impronte dei certificati (pubbliche, servono all'OAuth di F8)

| Certificato | SHA-1 | SHA-256 |
| --- | --- | --- |
| Upload (`openmusic-upload`) | `40:A9:B2:DC:2B:9D:9D:64:77:0F:38:98:6C:AA:AA:38:10:97:AF:2C` | `9B:CD:EC:65:D5:E3:BB:6B:BE:6E:DD:CE:0A:98:1E:2C:E7:1A:75:0E:10:53:8A:A3:14:89:53:A4:92:1F:85:18` |
| Firma app, chiave in uso: classica | `7C:C0:B8:7E:93:E3:05:C1:37:8C:25:85:7E:D5:14:FF:2E:92:59:DD` | `97:47:24:15:B5:69:4A:27:90:83:50:65:9B:45:D8:36:71:4E:B8:90:54:1C:DF:71:03:B8:B9:D3:76:72:84:86` |
| Firma app, chiave in uso: post-quantistica (beta) | `41:CD:84:D7:9C:05:5F:51:94:F1:FC:8E:D8:62:48:8B:D8:EA:F7:39` | `44:73:DE:EF:08:9E:B6:1C:30:02:D2:30:3C:17:40:70:C1:A3:50:56:15:0F:B6:7A:BC:E8:92:18:F3:9F:13:B9` |
| Firma app, chiave precedente (primo uso 02/12/2026 09:12) | `DC:37:FE:14:43:22:6C:49:77:9F:86:46:57:6C:00:5B:2F:DB:DA:43` | `2B:A1:81:7E:D0:6F:A7:58:A8:89:74:3F:7A:A5:88:7B:7F:D3:15:F7:3F:AD:F0:1E:03:C7:8F:82:18:8C:2E:E6` |

Le righe «Firma app» valgono per l'app Play creata prima della rinomina (#30): la nuova app Songstash avrà una sua chiave
di firma app, con impronte da copiare qui (§ Play Console, passo 4). Quella di upload non cambia.
Fonte: Play Console → app precedente → Integrità dell'app → Firma dell'app, letta il 02/12/2026 dopo la prima release
di test interno (`versionCode` 60510810, commit `8c791d6`). Play ha creato l'app con Play App Signing e chiave generata da Google:
la chiave «in uso» è predisposta per la crittografia post-quantistica e ha due certificati; la pagina elenca anche una
chiave «precedente», che è l'unica nello snippet Digital Asset Links proposto da Play.
**Per F8:** prima di registrare il client OAuth Android, verifica quale SHA-1 vede Android sull'app installata dal Play Store
(`apksigner verify --print-certs` sull'APK estratto dal telefono con `adb`); se resta il dubbio, registra un client per ciascuno SHA-1 di firma app.
