# Superficie della release: permessi e host di rete

La build store (AAB `release`) può dichiarare solo i permessi e citare solo gli host
elencati qui. Le due tabelle tra i commenti `allowlist` sono l'allowlist versionata:
le legge `scripts/check-release-surface.sh`, che in CI costruisce l'AAB release e fallisce se:

- il manifest unito dell'AAB contiene un permesso che non è in tabella;
- un file del modulo `base` (dex, risorse, manifest, librerie native, file Java) o
  dei sorgenti `app/src/main` e `core/src/main` contiene un URL con un host che
  non è in tabella;
- compare `lrc.red`, anche senza URL: i testi da Internet sono fuori scope (SPEC v1).

Poi lo stesso script verifica sé stesso: aggiunge un permesso finto e due host finti
(`lrc.red` e `tracker.example.invalid`) a copie dell'AAB e del manifest, e fallisce
se non li respinge.

Per aggiungere un permesso o un host: riga nuova in tabella con la motivazione,
nella stessa PR che lo introduce. Una riga senza motivazione fa fallire il controllo.

## Permessi del manifest unito (release)

<!-- allowlist:permissions -->
| Permesso | Origine | Motivazione |
| --- | --- | --- |
| `android.permission.READ_MEDIA_AUDIO` | app | Leggere la libreria audio locale tramite MediaStore (Android 13 e successivi). |
| `android.permission.READ_EXTERNAL_STORAGE` | app, solo fino ad API 32 | Stesso scopo su Android 8–12, dove `READ_MEDIA_AUDIO` non esiste. |
| `android.permission.FOREGROUND_SERVICE` | app | `PlaybackService` (Media3 `MediaSessionService`) resta in primo piano durante la riproduzione, anche a schermo bloccato. |
| `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` | app | Tipo `mediaPlayback` del servizio, obbligatorio da Android 14; va dichiarato in Play Console. |
| `android.permission.INTERNET` | app | Chiamate a Google Drive (sync delle playlist, backup e ripristino audio), solo dopo che l'utente collega Drive. |
| `android.permission.ACCESS_NETWORK_STATE` | app | Prima del backup audio controlla che ci sia rete e che non sia a consumo, se l'utente non ha permesso i dati mobili. |
| `android.permission.WAKE_LOCK` | libreria `media3-exoplayer` | Lo aggiunge Media3 per tenere attiva la CPU durante la riproduzione. Oggi l'app non chiama `setWakeMode`; resta per non cambiare il player. |
| `io.github.falker47.openmusic.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | libreria `androidx.core` | Permesso di firma della sola app, usato da AndroidX per i receiver registrati a runtime e non esportati. Non dà accesso a dati. |
<!-- /allowlist:permissions -->

## Host di rete

Tipi:

- **contattato**: l'app o una sua libreria apre connessioni verso l'host;
- **link**: URL aperto nel browser esterno su azione dell'utente; l'app non si connette;
- **testo**: URL dentro messaggi d'errore, licenze, namespace XML o costanti delle
  librerie; nessuna connessione.

<!-- allowlist:hosts -->
| Host | Tipo | Dove e perché |
| --- | --- | --- |
| `www.googleapis.com` | contattato | Codice dell'app: Drive REST v3 (`/drive/v3/files`, `/upload/drive/v3/files`, `/drive/v3/about`), solo HTTPS e solo con Drive collegato. Anche nelle costanti degli scope OAuth (`/auth/drive.appdata`, `/auth/drive.file`). |
| `upload.googleapis.com` | contattato | Codice dell'app: `DriveAudioBackupGateway` accetta anche questo host per l'URL della sessione di upload ripristinabile restituito da Drive. Solo HTTPS. |
| `accounts.google.com` | contattato | Libreria Google Play services (`play-services-auth`): endpoint OAuth `/o/oauth2/revoke`, usato per revocare l'accesso quando l'utente scollega Drive. Il codice dell'app non lo chiama direttamente. |
| `falker47.github.io` | link | Homepage e privacy policy del progetto (F2 #9), aperte nel browser esterno. |
| `schemas.android.com` | testo | Namespace XML di Android nel manifest e nelle risorse. |
| `www.w3.org` | testo | Namespace TTML in Media3. |
| `ns.adobe.com` | testo | Namespace XMP letto da Media3 nei metadati. |
| `schemas.microsoft.com` | testo | Identificativo PlayReady in Media3; l'app non usa DRM. |
| `aomedia.org` | testo | Identificativo dei metadati ID3 in Media3. |
| `developer.apple.com` | testo | Identificativo dei metadati ID3 in Media3. |
| `default.url` | testo | Valore segnaposto in Media3. |
| `x` | testo | Valore segnaposto PlayReady in Media3 (`https://x`). |
| `developer.android.com` | testo | Link alla documentazione nei messaggi d'errore di Media3. |
| `github.com` | testo | Link a una issue di `androidx/media` in un messaggio d'errore. |
| `goo.gle` | testo | Link di feedback in un messaggio d'errore di Compose. |
| `g.co` | testo | Link alla documentazione in un messaggio d'errore di Media3. |
| `youtrack.jetbrains.com` | testo | Link a issue Kotlin nei messaggi d'errore della libreria standard. |
| `www.apache.org` | testo | Testo della licenza Apache 2.0 nei file `META-INF` di AndroidX. |
| `android.googlesource.com` | testo | Percorso sorgente dentro la libreria nativa `libandroidx.graphics.path.so`. |
<!-- /allowlist:hosts -->

## Host contattati dal codice dell'app

Solo endpoint Google Drive: `www.googleapis.com` da `DriveAppDataGateway` e
`DriveAudioBackupGateway`, più `upload.googleapis.com` per la sessione di upload del
backup audio. I due gateway rifiutano ogni altro host e ogni URL non HTTPS. L'autorizzazione OAuth passa da Google Play
services (`AuthorizationClient`), fuori dal processo dell'app; la revoca può usare
`accounts.google.com`. Media3 riproduce solo URI locali `content://`. Il manifest vieta
il traffico in chiaro (`android:usesCleartextTraffic="false"`).

Il controllo legge gli URL scritti per intero. Un host scritto senza schema (come
`upload.googleapis.com` nel gateway) o composto a runtime non viene visto: la review
delle PR resta necessaria.
