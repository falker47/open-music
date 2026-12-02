# STATE — Open Music

**Aggiornato:** 01/12/2026

- **Dove siamo:** Fase 5 (loop per fetta). Spec APPROVATA il 29/11/2026; 15 fette create come issue `fetta` (#8–#22) e una decisione (#7); la #2 è chiusa come registro storico.
- **Ultima fetta chiusa:** nessuna nel metodo build. Decisione D1 #7 chiusa il 01/12/2026: il nome resta «Open Music» (vedi `docs/DECISIONS.md`). Lavoro precedente: PR #1, #3, #4 e #5 unite su `main` (`255d0ac`); registro QA storico nella issue #2.
- **Prossima fetta:** F1 #8 (scheletro store, HITL). Senza blocchi, eseguibili in parallelo: F2 #9, F3 #10, F4 #11. Il test chiuso F14 #21 va avviato appena sbloccato (#8, #9, #10, #13): i 14 giorni sono il collo di bottiglia.
- **Scostamenti noti dalla documentazione:** `AGENTS.md` e `docs/PLAY_STORE_READINESS.md` dicono ancora «PR #1 Draft», ma è unita dal 19/11; la missione Todoist è stata riallineata il 29/11. L'adapter `LrcRedLyricsProvider.kt` è nel codice, ma le lyrics online sono accantonate (decisione del 10/11; esclusione dalla build store in F3 #10).
- **Aperto:** PR #6 (README) in Draft; ultima prerelease QA `qa-7d8768ed5260`, precedente alle correzioni della #5.
- **Segreti:** firma QA nel secret Actions `OPEN_MUSIC_QA_SIGNING`; chiave di upload Play ancora da creare (mai nel repository).
