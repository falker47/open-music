# Songstash development notes

Product focus: privacy-respecting local-first player. Portable playlist v1 is a stable interoperability contract with the original Python POC. Keep core independent of Android SDK and cloud vendor APIs.

Security and behavior invariants:
- Do not export or log absolute paths, Android content URIs, provider OAuth tokens or audio bytes in portable playlists.
- Exact SHA-256 matches are safe; never automatically link a different SHA-256 based on metadata.
- Preserve missing playlist entries, order and duplicates.
- Do not scan remote mounts or upload audio without an explicit user request.
- Keep changes on feature branches until CI is verified and never modify the unrelated our-soundtrack repository.
- Some identifiers predate the Songstash rename (#30) and stay for compatibility: never rename them (list in `docs/DECISIONS.md`, 2026-12-15).

CI uses Gradle 8.13, JDK 17, Android API 36 and runs:
~~~sh
gradle :app:verifyVersionCodeRule :core:test :app:testDebugUnitTest :app:assembleDebug --no-daemon --stacktrace
~~~
plus the release checks in `.github/workflows/android.yml`. Each new check lives in a script under `scripts/`, called by one workflow step.

Songstash is a **public, MIT-licensed open-source project** by explicit owner decision. The v1 goal is the Google Play release in `docs/SPEC.md` (approved 2026-11-29); decisions are in `docs/DECISIONS.md`, the current state in `STATE.md`.

Workflow: one GitHub issue labelled `fetta` per slice, one branch and one Draft PR per slice towards `main` that closes its issue. Merge only with the owner's explicit approval, after CI is green on the exact head. PR #1 (the first MVP) was merged on 2026-11-19; F1 #8 (store identity and upload signing) is closed and the app is on Play Internal testing.

Signing and distribution: the Play AAB is signed only with the dedicated upload key (secret `OPEN_MUSIC_UPLOAD_SIGNING`, rules in `docs/RELEASE_SIGNING.md`); the `qa` variant uses the persistent QA-only key (secret `OPEN_MUSIC_QA_SIGNING`). CI may exercise either with a disposable fixture but must never publish it; if the real key is not provisioned, withhold the package rather than publishing an incompatible one. GitHub Actions artifact quota is exhausted: QA APKs and upload AABs go to GitHub prereleases, and each must be verified against the exact run, commit and asset. Do not infer live OAuth or device behaviour from CI. Never commit secrets, signing keys, private audio or device data.

Release surface: the release may declare only the permissions and reference only the network hosts allowlisted, with a reason, in `docs/RELEASE_SURFACE.md` (CI: `scripts/check-release-surface.sh`). Online lyrics are out of scope for v1; only lyrics embedded in local files are shown.

Source boundaries:
- core/src/main/kotlin: pure matching engine and portable models.
- app/src/main/java: Android MediaStore, JSON codec, private persistence and Compose UI.
- docs: architecture and phased roadmap.
