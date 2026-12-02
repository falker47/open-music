# Data Safety — bozza delle risposte per Play Console

**Stato:** bozza del 02/12/2026 (F3 #10), non ancora inviata in Play Console.
Si basa sul codice di `main` dopo F3 e su [RELEASE_SURFACE.md](RELEASE_SURFACE.md).
Confrontata il 02/12/2026 con `PRIVACY.md` (F2 #9): le due dicono le stesse cose; se ne cambia una, ricontrollare l'altra.

## Fatti dal codice

- Nessun server dello sviluppatore. Nessun SDK di analytics, pubblicità o crash
  reporting; la diagnostica arriva solo da Android vitals di Play Console.
- Il codice dell'app contatta solo Google Drive (`www.googleapis.com` e, per la
  sessione di upload del backup, `upload.googleapis.com`), solo dopo che l'utente
  collega Drive. Tutte le connessioni sono HTTPS e il manifest
  vieta il traffico in chiaro (`android:usesCleartextTraffic="false"`).
- L'autorizzazione passa da Google Play services (`AuthorizationClient`) con gli scope
  `drive.appdata` e `drive.file`. L'app non chiede email né profilo: riconosce l'account
  con il `permissionId` opaco di Drive.
- Libreria, tag, copertine, testi incorporati e impronte SHA-256 si leggono e calcolano
  sul dispositivo e restano lì. Non ci sono testi scaricati da Internet.
- Solo su azione dell'utente, l'app scrive nel **Drive dell'utente**:
  - le playlist JSON v1 (nome della playlist; per ogni brano titolo, artista, album,
    durata, SHA-256 e nome del file come suggerimento) con le revisioni, nella cartella
    nascosta `appDataFolder`;
  - le copie dei file audio scelti, o della libreria intera, nella cartella visibile
    «Open Music Audio Backup», con un manifest (nome del file, SHA-256, dimensione,
    tipo MIME, `permissionId`). L'auto-upload è facoltativo e gira solo ad app aperta,
    su Wi-Fi.
- Il backup di sistema Android è attivo (`android:allowBackup="true"`).

## Risposte proposte

| Domanda di Play Console | Risposta | Perché |
| --- | --- | --- |
| L'app raccoglie o condivide dati utente dei tipi richiesti? | Sì | Il trasferimento facoltativo su Drive va dichiarato (decisione del 29/11/2026 in [DECISIONS.md](DECISIONS.md)). |
| Tutti i dati raccolti sono crittografati in transito? | Sì | Solo HTTPS verso Google Drive; i gateway rifiutano URL non HTTPS e il manifest vieta il traffico in chiaro. |
| Gli utenti possono chiedere la cancellazione dei dati? | Sì | Lo sviluppatore non conserva nulla. L'utente cancella da Drive la cartella «Open Music Audio Backup» e, da Impostazioni di Drive › Gestisci app, i dati nascosti di Open Music. «Scollega» nell'app revoca l'accesso ma non cancella i file su Drive: la privacy policy deve dirlo. |
| L'app permette di creare un account? | No | Non esiste un account Open Music; Google serve solo ad autorizzare Drive. Quindi non serve l'URL di cancellazione dell'account. |

### Tipi di dati

| Categoria Play | Tipo | Raccolto | Condiviso | Obbligatorio o facoltativo | Finalità | Solo effimero |
| --- | --- | --- | --- | --- | --- | --- |
| File audio | File musicali | Sì | No | Facoltativo | Funzionalità dell'app (backup e ripristino) | No |
| File e documenti | File e documenti | Sì | No | Facoltativo | Funzionalità dell'app (manifest del backup: nomi e impronte dei file) | No |
| Attività nell'app | Altri contenuti generati dagli utenti | Sì | No | Facoltativo | Funzionalità dell'app (sincronizzazione delle playlist) | No |

**Condiviso = No:** il trasferimento verso Google Drive parte da un'azione dell'utente,
va nel suo account e l'utente se lo aspetta (eccezione «azione avviata dall'utente»
della guida Play).

**Facoltativo:** l'app funziona senza collegare Drive.

## Non dichiarato, e perché

- **Lettura locale** di file audio, tag, testi incorporati e calcolo SHA-256: i dati
  restano sul dispositivo, e la guida Play esclude i dati trattati solo in locale.
- **Analytics, pubblicità, crash reporting, posizione, contatti, identificativi
  pubblicitari:** assenti dal codice e dalle dipendenze della release.
- **Token OAuth:** li gestisce Google Play services e restano in memoria; non finiscono
  nelle playlist esportate.

## Punti da ricontrollare prima dell'invio

1. **Privacy policy:** confrontata il 02/12/2026 con `PRIVACY.md` (F2 #9). Dati su Drive,
   cancellazione, «Scollega» che non cancella i file, backup Android, identificativo opaco
   al posto dell'email e nessun testo da Internet coincidono.
2. **`permissionId` nel manifest del backup:** è un ID di Drive che torna solo nel Drive
   dello stesso utente. Da decidere se dichiararlo anche come «Informazioni personali ›
   ID utente» (facoltativo, funzionalità). Nel dubbio, dichiararlo è la scelta prudente.
3. **Backup di sistema Android (`allowBackup`):** la guida Play non ne parla. Lo esegue
   Android, non il codice dell'app; da decidere se escludere i dati privati con
   `dataExtractionRules`. F3 non cambia questo comportamento.
4. **Esenzione «upload sul proprio cloud»:** la FAQ Play esenta l'upload diretto sul
   cloud dell'utente solo se l'app non accede ai dati. Open Music legge l'audio e lo
   carica con il proprio codice, quindi la bozza dichiara la raccolta.
5. **Google Play services (`play-services-auth`):** non esiste una pagina Google di
   dichiarazione dati per questa libreria. Ricontrollare nel Play SDK Index prima
   dell'invio.
6. Verificare i nomi esatti delle categorie nell'interfaccia italiana di Play Console.

Fonti: [Play Console, sezione Data Safety](https://support.google.com/googleplay/android-developer/answer/10787469),
[Android, dichiarare l'uso dei dati](https://developer.android.com/privacy-and-security/declare-data-use)
(lette il 02/12/2026).
