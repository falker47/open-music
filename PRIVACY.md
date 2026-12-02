# Open Music · Informativa sulla privacy / Privacy policy

Versione pubblicata / Published version: https://falker47.github.io/open-music/privacy/

[Italiano](#italiano) · [English](#english)

## Italiano

Ultimo aggiornamento: 2 dicembre 2026.

Open Music (`io.github.falker47.openmusic`) è un player musicale per Android, gratuito e
open source con licenza MIT ([codice sorgente](https://github.com/falker47/open-music)).
Questa informativa descrive cosa fa l'app con i tuoi dati. Pubblico l'app come Falker Studio,
sviluppatore indipendente e titolare del trattamento; i contatti sono in fondo alla pagina.

### In breve

- La musica, le playlist e le impostazioni restano sul tuo dispositivo. Open Music non ha un server e io non ricevo nessun tuo dato.
- Per usare l'app non serve un account.
- Google Drive è facoltativo: lo colleghi tu, e solo per le funzioni che scegli.
- Nell'app non ci sono pubblicità, analytics, crash reporting di terzi né altri strumenti di tracciamento.
- L'app non scarica da Internet testi delle canzoni, copertine o altre informazioni sui brani.

### Dati sul dispositivo

Con il permesso di accesso ai file audio, Open Music legge dalla libreria del dispositivo
(MediaStore) titolo, artista, album, durata, nome del file e altri metadati dei brani, oltre
alle copertine e ai testi già incorporati nei file. Legge il contenuto dei file audio per
riprodurli e per calcolarne l'impronta SHA-256, che serve a riconoscere un brano anche dopo
che è stato spostato o rinominato.

Nello spazio privato dell'app restano le playlist, le classificazioni manuali (Musica o
Altri audio), la cache delle impronte e, se usi Google Drive, lo stato della
sincronizzazione. Questi dati escono dal dispositivo solo nei casi descritti più sotto:
Google Drive, backup di Android e file che esporti tu.

Una playlist esportata in JSON contiene il nome della playlist e, per ogni brano, titolo,
artista, album, durata, nome del file e impronta SHA-256, senza percorsi del dispositivo,
indirizzi interni dei file né credenziali. Il file va dove scegli tu.

### Google Drive (facoltativo)

Open Music usa Google Drive solo se lo colleghi tu, e chiede l'accesso solo per la funzione
che stai usando. Le autorizzazioni sono due e distinte.

- **Sincronizzazione delle playlist** (`drive.appdata`). Le revisioni delle playlist, con gli stessi dati dell'esportazione JSON, sono salvate nella cartella dati dell'app sul tuo Google Drive, nascosta e accessibile solo a Open Music. Ogni sincronizzazione la avvii tu.
- **Backup e ripristino dell'audio** (`drive.file`). Open Music carica le copie dei brani che scegli, o dell'intera libreria se lo chiedi, nella cartella «Open Music Audio Backup» del tuo Google Drive, con un elenco che riporta nome, dimensione, tipo e impronta SHA-256 di ogni file. Con questa autorizzazione l'app vede solo i file che ha creato lei. Il caricamento automatico resta spento finché non lo attivi, e funziona solo con l'app aperta e su Wi-Fi o su una rete senza limiti di traffico. Il ripristino salva i file nella cartella che scegli, ne verifica l'impronta e non sovrascrive file esistenti.

L'accesso passa dai servizi Google Play. Il token di accesso resta in memoria solo per
l'operazione in corso e l'app non lo salva né lo esporta. Per riconoscere l'account
collegato l'app conserva, sul dispositivo e nell'elenco del backup, un identificativo opaco
fornito da Drive, non il tuo indirizzo email. I dati viaggiano dal dispositivo a Google in HTTPS, senza passare da altri server.
Per i file salvati su Google Drive vale l'[informativa privacy di Google](https://policies.google.com/privacy).

Puoi scollegare Drive dall'app in qualsiasi momento e revocare l'accesso dalle
[impostazioni del tuo account Google](https://myaccount.google.com/connections).
Scollegare Drive non cancella i file già caricati: restano nel tuo Drive finché non li
elimini tu. La cartella «Open Music Audio Backup» si elimina come qualsiasi cartella di
Drive; i dati nascosti delle playlist si eliminano dalle impostazioni di Google Drive sul
web, in «Gestisci app», con l'opzione per eliminare i dati nascosti di Open Music.

### Backup di Android

Open Music lascia attivo Android Auto Backup. Se sul dispositivo è attivo il backup
nell'account Google, Android può copiare i dati privati dell'app (playlist,
classificazioni, cache delle impronte e stato della sincronizzazione) e ripristinarli
quando reinstalli l'app o cambi telefono. I file audio non fanno parte di questo backup, e
nemmeno il consenso al caricamento automatico, che su un nuovo dispositivo va dato di nuovo.
Il backup è gestito da Android e da Google secondo le impostazioni del dispositivo, dove
puoi anche disattivarlo.

### Permessi

- **File audio** (`READ_MEDIA_AUDIO`, o `READ_EXTERNAL_STORAGE` fino ad Android 12), per leggere la libreria e riprodurla.
- **Internet e stato della rete**, usati solo dalle funzioni Google Drive e per controllare che il caricamento automatico avvenga su Wi-Fi o su una rete senza limiti di traffico.
- **Servizio in primo piano per la riproduzione**, per continuare l'ascolto a schermo spento con i comandi nella notifica.

### Statistiche di Google Play

Se hai scelto di condividere con Google i dati di utilizzo e diagnostica, Google Play può
mostrarmi statistiche aggregate e anonime su arresti anomali e blocchi dell'app (Android
vitals). Le raccoglie Google Play, non Open Music.

### Conservazione e cancellazione

I dati dell'app restano sul dispositivo finché non li cancelli dalle impostazioni di
Android o non disinstalli l'app; le copie nel backup di Android seguono le regole del
backup di Google. Eliminare una playlist non elimina i file audio. I file esportati e
quelli caricati su Google Drive restano dove li hai messi finché non li elimini tu.

### Modifiche

Se cambia il modo in cui l'app tratta i dati, aggiorno questa pagina e la data in alto. Lo
storico delle versioni è nel [repository del progetto](https://github.com/falker47/open-music/commits/main/PRIVACY.md).

### Contatti

Per domande su questa informativa o sui tuoi dati puoi scrivere a [falker.dev@gmail.com](mailto:falker.dev@gmail.com).
Ti chiedo di non pubblicare dati personali o file musicali nelle issue pubbliche di GitHub.

## English

Last updated: December 2, 2026.

Open Music (`io.github.falker47.openmusic`) is a free, open-source music player for
Android, released under the MIT license ([source code](https://github.com/falker47/open-music)).
This policy describes what the app does with your data. I publish the app as Falker Studio, an
independent developer and the data controller; contact details are at the end of the page.

### Summary

- Your music, playlists and settings stay on your device. Open Music has no server and I receive none of your data.
- You don't need an account to use the app.
- Google Drive is optional: you connect it yourself, and only for the features you choose.
- The app has no ads, no analytics, no third-party crash reporting and no other tracking tools.
- The app doesn't download lyrics, cover art or any other track information from the Internet.

### Data on your device

With the audio files permission, Open Music reads title, artist, album, duration, file name
and other track metadata from the device library (MediaStore), along with cover art and
lyrics already embedded in the files. It reads the content of the audio files to play them
and to compute their SHA-256 fingerprint, which lets it recognize a track even after it has
been moved or renamed.

The app's private storage holds your playlists, manual classifications (Music or Other
audio), the fingerprint cache and, if you use Google Drive, the sync state. This data
leaves the device only in the cases described below: Google Drive, Android backup and files
you export.

A playlist exported as JSON contains the playlist name and, for each track, title, artist,
album, duration, file name and SHA-256 fingerprint, without device paths, internal file
addresses or credentials. The file goes wherever you choose.

### Google Drive (optional)

Open Music uses Google Drive only if you connect it, and asks for access only for the
feature you are using. There are two separate permissions.

- **Playlist sync** (`drive.appdata`). Playlist revisions, with the same data as a JSON export, are stored in the app data folder of your Google Drive, which is hidden and accessible only to Open Music. You start each sync yourself.
- **Audio backup and restore** (`drive.file`). Open Music uploads copies of the tracks you choose, or of your whole library if you ask, to the "Open Music Audio Backup" folder in your Google Drive, with a list of each file's name, size, type and SHA-256 fingerprint. With this permission the app sees only the files it created. Automatic upload stays off until you turn it on, and it runs only while the app is open and on Wi-Fi or an unmetered network. Restore saves files to the folder you choose, checks their fingerprint and never overwrites existing files.

Access goes through Google Play services. The access token stays in memory only for the
current operation, and the app neither stores nor exports it. To recognize the connected
account the app keeps an opaque identifier provided by Drive, on the device and in the
backup list, not your email address.
Data travels from your device to Google over HTTPS, without going through any other server.
Files stored in Google Drive are covered by [Google's privacy policy](https://policies.google.com/privacy).

You can disconnect Drive from the app at any time and revoke access from your
[Google Account settings](https://myaccount.google.com/connections). Disconnecting Drive
doesn't delete files already uploaded: they stay in your Drive until you delete them. You
can delete the "Open Music Audio Backup" folder like any Drive folder; the hidden playlist
data is deleted from Google Drive settings on the web, under "Manage apps", with the option
to delete Open Music's hidden app data.

### Android backup

Open Music keeps Android Auto Backup enabled. If backup to your Google Account is on for
your device, Android may copy the app's private data (playlists, classifications,
fingerprint cache and sync state) and restore it when you reinstall the app or change
phone. Audio files are not part of this backup, and neither is your consent to automatic
upload, which you need to give again on a new device. The backup is managed by Android and
Google according to your device settings, where you can also turn it off.

### Permissions

- **Audio files** (`READ_MEDIA_AUDIO`, or `READ_EXTERNAL_STORAGE` up to Android 12), to read and play your library.
- **Internet and network state**, used only by the Google Drive features and to check that automatic upload runs on Wi-Fi or an unmetered network.
- **Foreground service for playback**, to keep playing with the screen off, with controls in the notification.

### Google Play statistics

If you chose to share usage and diagnostics data with Google, Google Play may show me
aggregated, anonymous statistics about app crashes and freezes (Android vitals). Google
Play collects them, not Open Music.

### Retention and deletion

App data stays on your device until you clear it in Android settings or uninstall the app;
copies in the Android backup follow Google's backup rules. Deleting a playlist doesn't
delete any audio file. Exported files and files uploaded to Google Drive stay where you put
them until you delete them.

### Changes

If the way the app handles data changes, I will update this page and the date at the top.
The version history is in the [project repository](https://github.com/falker47/open-music/commits/main/PRIVACY.md).

### Contact

For questions about this policy or your data you can write to [falker.dev@gmail.com](mailto:falker.dev@gmail.com).
Please don't post personal data or music files in public GitHub issues.
