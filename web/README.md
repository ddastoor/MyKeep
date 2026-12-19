# MyKeep for the web

The web version of MyKeep, served from GitHub Pages at https://ddastoor.github.io/MyKeep/.
It reads and writes the same Google Drive data as the Android app, so notes, checklists,
images, sketches and voice notes made on either side show up on the other.

- **Stack:** React + TypeScript + Vite, IndexedDB for notes and attachments, Google Identity
  Services for sign-in, the Drive REST API for sync. Works offline (service worker) and can be
  installed as an app from the browser.
- **Version:** comes from `mykeep.versionName` in `../gradle.properties`, the same as the APK.
  The `vX.Y.Z` chip next to the app name links to that version's APK on GitHub Releases.
- **Sync format:** `mykeep_vault.json` in the Drive appDataFolder (see `src/sync/bundle.ts` and
  `GoogleDriveSyncManager.kt`), plus one `mykeep_media_<attachment id>` file per image, sketch or
  recording. Locked and sensitive notes stay encrypted with the same AES-GCM scheme (keys from Argon2id, older PBKDF2 keys still read) as
  `VaultCrypto.kt` (a unit test opens data sealed by Java).

## Develop

```
cd web
npm ci
npm run dev          # http://localhost:5173/MyKeep/
npm test             # unit tests
npm run build && npx playwright test   # UI + visual tests on 6 screen sizes
```

Playwright writes screenshots of every screen to `screenshots/<screen size>/` and fails if a
page scrolls sideways, a control sits off-screen, a label is clipped or toolbar items overlap.
Locally, set `PW_CHROMIUM_PATH` to use an already-installed Chromium.

## Google sign-in

Needs a **Web application** OAuth client in the MyKeep Google Cloud project, with
`https://ddastoor.github.io` as an authorized JavaScript origin. Put its client ID in the
repository variable `WEB_GOOGLE_CLIENT_ID` (Settings › Secrets and variables › Actions ›
Variables); the Pages build picks it up.
