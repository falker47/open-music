# STATE — Open Music

**Aggiornato:** 29/11/2026 (F1 in corso)

- **Dove siamo:** Fase 5 (loop per fetta). Spec APPROVATA il 29/11/2026; 15 fette create come issue `fetta` (#8–#22) e una decisione (#7); la #2 è chiusa come registro storico.
- **Ultima fetta chiusa:** nessuna nel metodo build. Lavoro precedente: PR #1, #3, #4 e #5 unite su `main` (`255d0ac`); registro QA storico nella issue #2.
- **Fetta in corso:** F1 #8, branch `ccr-7a028273-snksnp`, Draft PR verso `main`. Fatto e verificato in locale: ID `io.github.falker47.openmusic` (`.qa`, `.debug`), regola del `versionCode`, firma con chiave di upload, gate CI sull'AAB con auto-test, script `scripts/prepare-upload-signing.ps1`, guida `docs/RELEASE_SIGNING.md`. Chiave di upload creata, impronta SHA-256 committata e secret `OPEN_MUSIC_UPLOAD_SIGNING` inserito il 29/11 (provato dal run manuale 46256620863: AAB firmato e verificato, prerelease `play-78319a0fd592`). In attesa di Maurizio: app in Play Console, primo AAB su Internal testing, installazione, impronte di app signing.
- **Prossima fetta dopo F1:** senza blocchi, eseguibili in parallelo: D1 #7, F2 #9, F3 #10, F4 #11. Il test chiuso F14 #21 va avviato appena sbloccato (#8, #9, #10, #13): i 14 giorni sono il collo di bottiglia.
- **Scostamenti noti dalla documentazione:** con il nuovo ID le QA `.qa` non possono accedere a Drive finché F8 non registra i nuovi client OAuth Android; le QA installate con `app.openmusic` vanno reinstallate dopo aver esportato le playlist. `AGENTS.md` e `docs/PLAY_STORE_READINESS.md` dicono ancora «PR #1 Draft», ma è unita dal 19/11; la missione Todoist è stata riallineata il 29/11. L'adapter `LrcRedLyricsProvider.kt` è nel codice, ma le lyrics online sono accantonate (decisione del 10/11; esclusione dalla build store in F3 #10).
- **Aperto:** PR #6 (README) in Draft; ultima prerelease QA `qa-7d8768ed5260`, precedente alle correzioni della #5.
- **Segreti:** firma QA nel secret Actions `OPEN_MUSIC_QA_SIGNING`; chiave di upload Play nel secret `OPEN_MUSIC_UPLOAD_SIGNING` (inserito il 29/11; il file `.p12` resta solo da Maurizio, mai nel repository).
