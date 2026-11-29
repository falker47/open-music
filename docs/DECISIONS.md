# Decisioni — Open Music

Una riga per decisione: data · decisione · perché · alternative scartate.

| Data | Decisione | Perché | Alternative scartate |
| --- | --- | --- | --- |
| 2026-11-28 | Il traguardo della v1 è la pubblicazione sul Google Play Store. | Scelta di prodotto di Maurizio: la v1 deve essere un'app pubblica, non solo un player personale. | Player personale senza store; multi-device automatico come traguardo; client multipiattaforma (Windows/pCloud). |
| 2026-11-29 | La v1 store include tutte le funzioni Google Drive: sync manuale delle playlist (`drive.appdata`) e backup/ripristino audio (`drive.file`, libreria intera e auto-upload opzionale). | Scelta di prodotto di Maurizio: massimo valore per chi cambia dispositivo. Conseguenze accettate: verifica OAuth del progetto Google Cloud, Data Safety con trasferimento dati, QA con due account e due dispositivi. | V1 solo locale con Drive in v1.1; solo sync delle playlist senza backup audio. |
| 2026-11-29 | Nella v1 l'auto-upload audio resta solo ad app aperta (avvio o rescan, solo Wi-Fi/unmetered); niente WorkManager né servizio dataSync. | Meno architettura e meno dichiarazioni Play; il lavoro in background si può aggiungere dopo senza rompere il formato o i dati. | Upload in background con WorkManager; togliere l'auto-upload. |
| 2026-11-29 | Pubblicazione con l'account Play Console personale di Maurizio, creato dopo il 13/11/2023: prima della produzione serve un test chiuso con ≥12 tester per 14 giorni consecutivi (requisito da riverificare in Console). | Account già esistente; il test chiuso diventa una fetta HITL obbligatoria e allunga i tempi di almeno due settimane. | Account organizzazione (richiede D-U-N-S); nuovo account. |
| 2026-11-29 | ID pacchetto per lo store: `io.github.falker47.openmusic` (il namespace Kotlin `app.openmusic` può restare). | Identità posseduta davvero (GitHub), coerente con privacy policy su falker47.github.io per la verifica OAuth; irreversibile dopo la prima pubblicazione. Costo accettato: nuovi client OAuth Android e reinstallazione una tantum delle QA. | Tenere `app.openmusic` (richiama il dominio di terzi openmusic.app); dominio proprio a pagamento. |
