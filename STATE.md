# STATE — Open Music

**Aggiornato:** 02/12/2026 (F1, F2 e F3 chiuse; F4 #11 in review, PR #25)

- **Dove siamo:** Fase 5 (loop per fetta). Spec APPROVATA il 29/11/2026; 15 fette create come issue `fetta` (#8–#22) e una decisione (#7); la #2 è chiusa come registro storico.
- **Fette chiuse:**
  - F1 #8, PR #23 unita il 02/12/2026 (`6d8e8ba`): ID `io.github.falker47.openmusic` (`.qa`, `.debug`), regola del `versionCode`, AAB firmato con la chiave di upload e verificato in CI, Play App Signing; l'app «Open Music» (account Falker Studio) è sulla traccia di test interno per l'elenco «Open Music interni» e Maurizio l'ha installata dal Play Store il 02/12. Impronte e regole in `docs/RELEASE_SIGNING.md`.
  - F2 #9, PR #26 unita il 02/12/2026 (`b426276`): `PRIVACY.md` in italiano e inglese (titolare Falker Studio, contatto `falker.dev@gmail.com`, scelti da Maurizio); sito pubblico su `https://falker47.github.io/open-music/` dal branch `gh-pages`; voce «Informazioni / Privacy» con la versione dell'app; URL inserito in Play Console (Contenuti dell'app → Norme sulla privacy). Dopo ogni modifica a `PRIVACY.md`: `scripts/site.py build`, commit, poi `scripts/site.py publish`.
  - F3 #10, PR #24: testi online tolti dal codice (restano quelli incorporati nei file); permessi e host della release motivati in `docs/RELEASE_SURFACE.md` e controllati in CI da `scripts/check-release-surface.sh`; bozza `docs/DATA_SAFETY.md`, confrontata il 02/12 con la nuova `PRIVACY.md` (coerenti); `AGENTS.md` e `docs/PLAY_STORE_READINESS.md` aggiornati.
  - Decisione D1 #7 chiusa il 01/12/2026: il nome resta «Open Music». Lavoro precedente: PR #1, #3, #4 e #5 unite su `main`; registro QA storico nella issue #2.
- **Fetta in corso:** F4 #11 (i18n 1), branch `claude/f4-i18n`, PR #25 pronta per la review, da unire solo con l'ok di Maurizio.
- **Prossime fette:** il test chiuso F14 #21 va avviato appena sbloccato: #8, #9 e #10 sono chiuse, manca F6 #13. I 14 giorni sono il collo di bottiglia. La Data Safety in Play Console non è ancora compilata: la bozza è in `docs/DATA_SAFETY.md` (invio con F13 #20).
- **Scostamenti noti dalla documentazione:** il client OAuth Android per `io.github.falker47.openmusic.qa` (stesso SHA-1 QA) è già registrato da Maurizio (confermato il 29/11); manca solo quello del pacchetto Play, con lo SHA-1 di Play App Signing (F8); le QA installate con `app.openmusic` vanno reinstallate dopo aver esportato le playlist. La missione Todoist è stata riallineata il 29/11.
- **Aperto:** PR #6 (README) in Draft; ultima prerelease QA `qa-7d8768ed5260`, precedente alle correzioni della #5.
- **Segreti:** firma QA nel secret Actions `OPEN_MUSIC_QA_SIGNING`; chiave di upload Play nel secret `OPEN_MUSIC_UPLOAD_SIGNING` (inserito il 29/11; il file `.p12` resta solo da Maurizio, mai nel repository).
