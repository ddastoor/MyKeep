# MyKeep handoff guide

Written 2026-12-20 by Claude; updated 2026-12-21 on Gemini takeover for ongoing engineering
continuity. Read this first, then `docs/BACKLOG.md`, `TESTING.md`, `web/README.md` and
`docs/connected-apps.md`.

State at latest update: **main is at v1.72.0** (zero-duplicate Deeper Insights + continuous
`+ More insights` discovery, lossless AI `Restructure note` with Preservation Audit, and
multi-search `Pick notes` merge selection across Android & Web:
- **Part A — Zero-Duplicate Deeper Insights & `+ More insights`** (`AiDeepInsights.kt`,
  `AiDeepInsightsUi.kt`, `web/src/ai/deepInsights.ts`, `web/src/ui/insights.tsx`,
  `web/src/ui/insights.css`): added multi-signal semantic client-side deduplication against the
  live note (title, body, checklist, attachment captions/transcripts, tags, active reminder ±15 min)
  and prior `DeepSeenHistory` (`rounds`, `summaries`, `imageStems`, `imageTitles`), with whole-phrase
  containment, phone/email/code matching, numeric/code conflict guards so distinct numbered specs
  survive, Wikimedia `640px-`/`960px-` canonical filename-stem dedup, multi-page image pagination
  (`page = 1..3`), rotating Pass 2+ fresh-angle prompts, a 1-shot silent novelty retry, and a new
  **`+ More insights`** button that appends `More insights · Round N` turns without wiping prior
  rounds alongside **Refresh**;
- **Part B — Lossless AI `Restructure note`** (`AiPresets.kt`, `AiNoteSheet.kt`, `AiAgent.kt`,
  `NoteDetailScreen.kt`, `web/src/ai/presets.ts`, `web/src/ui/AiNoteDialog.tsx`,
  `web/src/ai/agent.ts`, `web/src/polish.css`): added `AiPreset.RESTRUCTURE` (featured right under
  Deeper insights in ✨ AI + `Organise` + Prompt Library), top style picker (`Restructure
  automatically (best fit)`, 4 quick style chips, optional 1-line focus), deterministic client-side
  **Preservation Audit** (`auditRestructurePreservation`) checking URLs, `[[note links]]`, emails,
  phones, codes/IDs, numbers/prices/dates, checked `[x]` items, and substantive word retention,
  green verified badge or amber warning + 1-tap `Restore missing details` (`runRestructureFix`),
  `Preview` | `Compare before / after` toggle, and `[x]`/`[ ]` checklist-state preservation on apply
  (plus fixed a synchronous-completion `job` race in `AiNoteSheet.kt` with an explicit `busy` flag);
- **Part C — Multi-Search `Pick notes` (Merge)** (`DuplicatesAndMeetingScreens.kt`,
  `web/src/ui/screens.tsx`, `web/src/styles.css`): added inline multi-word keyword search across
  title, body, checklist items, and tag names inside `Duplicates & merges → Pick notes` while
  preserving selections across consecutive searches, plus 1-tap `Select all (N)` / `Deselect
  matches (N)`, `Selected (N)` filter chip, and a horizontally scrollable removable selected-notes
  chip tray;
zero Room DB / Google Drive sync schema changes; builds on v1.71.0 resilient web image previews &
full-screen preview lightbox, v1.70.0 full-screen pull-to-sync, and v1.69.x features; full headless
Android (528 tests across 56 suites) + Wear + Web Vitest (348 tests across 37 files) + Playwright
(412 passed across 6 viewports including WCAG 2.1 AA) verified on Ubuntu 26.04.1 LTS).
All backlog items are complete; remaining items are owner-only real-device and Google Cloud Console
checks (see §9.5).

---

## 1. What MyKeep is

A personal Google-Keep-style notes app owned by DD (GitHub `ddastoor`), built across ~35 Claude threads
on 2026-12-19/20. It has four shipping parts, all in this repo:

| Part | Folder | Stack | Ships as |
|---|---|---|---|
| Android phone app | `app/` | Kotlin, Jetpack Compose (Material 3), Room (DB version 9), WorkManager, DataStore, CameraX, ML Kit, Credential Manager / Google Sign-In, Retrofit/OkHttp/Moshi, BouncyCastle (Argon2id) | Signed APK in every GitHub release. `applicationId` = `com.aistudio.mykeep.vqtxnb`, Kotlin `namespace` = `com.example`. minSdk 24, target/compile SDK 37 |
| Wear OS app | `wear/` (+ shared `wear-protocol/`) | Compose for Wear, Play Services Wearable | Wear APK in every release (must be signed with the same key as the phone app) |
| Web app | `web/` | React 19 + TypeScript + Vite, IndexedDB, hash-wasm (Argon2id), pdf.js, Tesseract.js, service worker (installable PWA) | GitHub Pages: **https://ddastoor.github.io/MyKeep/** |
| Browser extension (clipper) | `extension/` | Chromium MV3 (`manifest.json`, `background.js`, `popup.*`, `sidepanel.html`) | Zip in every GitHub release; version is rewritten to the app version by CI |

There is **no backend**. Notes live on the device (Room / IndexedDB) and sync through the user's own
Google Drive `appDataFolder`. AI features use the user's own API key (BYOK) called straight from the
device. Firebase libraries are in the Android build from the original AI Studio template
(`firebase-applet-config.json`, `metadata.json` at the root) but the app's features don't depend on a
Firebase backend.

Google Cloud project: **mykeep-518207** (OAuth clients, enabled APIs, consent screen).

### Feature inventory
Everything built is listed, with Android vs web columns, in **`docs/BACKLOG.md`** (despite the name it is
mostly a record of built features). Highlights: checklists with sub-items, Markdown, sketches, voice notes
with transcripts, photos/video (camera on phone, webcam on web), document scanning, OCR, tags (nested),
templates, recurring notes, reminders (time, place, nag, snooze, "when done" / self-destruct), private
vault + per-note passwords ("sensitive notes"), version history, duplicate guard and smart merge,
Takeout import, Drive sync with conflict view, Google Tasks/Calendar/Contacts/Docs/Gmail/Photos
integrations, insights (Ask MyKeep BM25 Q&A, knowledge graph, entities, habits, journal, dashboard,
map), WhatsApp/Telegram/Signal sharing, QR share, smart folders, kanban, week view, shopping mode,
packing templates, find & replace, tables, encrypted backups, app lock, command search (Ctrl+K), and the
AI assistant.

---

## 2. DD's standing rules (follow these always)

1. **Work directly on `main` and always ship a new GitHub Release (no PRs for DD to review).** For every
   change DD asks for, make it directly on `main`, bump `mykeep.versionName` in `gradle.properties` to
   the next free version (MINOR for features, PATCH for fixes), add `docs/release-notes/<version>.md`,
   commit, push to `main`, keep CI green, and verify the new versioned GitHub Release (with phone/Wear
   APKs and Chrome extension zip) and live GitHub Pages deployment. Never ask DD to review or merge.
2. **1:1 parity between Android and web.** Every feature or fix goes into both apps, even if DD only names
   one. Only skip where the platform truly can't (background location, lock screen, widgets, Wear, "Hey
   Google", Android share sheet, etc.). When one side can't, mark it "phone only" / "web only" in docs and
   in `testdata/commands.json` (`platforms`).
3. **Webcam wherever the phone camera is used.** Any camera action on Android needs the same action on the
   web via the computer's webcam (photo, video, scan, AI camera, etc.).
4. Plain language in the UI and in release notes; same wording on both apps (empty states, screen names,
   sentence-case labels).
5. Shared behaviour is driven by shared JSON in `testdata/` with tests on both sides (see §5). Add entries
   there whenever you add a screen/command or an AI action, or the tests fail.

---

## 3. Repository layout (where things live)

```
app/src/main/java/com/example/
  MainActivity.kt
  ai/            BYOK AI assistant (providers, agent loop, tools, actions, presets, prompt library,
                 key store, deep insights, usage meter, effort, workflows, share)
  capture/       camera/video, clipboard catcher, OCR, quick capture tile/widget, link preview
  connect/       automation intents (Tasker/Home Assistant), Markdown folder export, places, wear bridge
  data/local     Room DB (MyKeepDatabase.kt, version 9, no destructive migrations)
  data/remote    GoogleDriveSyncManager.kt (sync bundle), DriveAutoSync.kt, GoogleDriveApi.kt
  data/vault     VaultCrypto, Kdf (Argon2id), VaultRecovery, SensitiveNotes, SecureExport, DeviceKeyWrapper, VaultSession
  domain/        pure logic shared 1:1 with web/src/domain (Insights, PowerLists, CaptureTools,
                 EditingTools, Reliability, Integrations, TimeSavers, WhenDone, SmartDateParser, ...)
  google/        Google APIs (Tasks, Calendar, Contacts, Docs, Drive extras, Gmail, Assistant app actions)
  insights/      Insights controller, document text, floating note
  integrations/  location reminders, lock-screen notes, meeting notes from Calendar, read aloud, voice, auto-lock
  ui/            MyKeepApp.kt, MyKeepViewModel.kt, AppCommands.kt (command search), screens/, components/, theme/
app/src/test/    Robolectric + Roborazzi tests (see TESTING.md), visual tour in test/.../visual/

web/src/
  App.tsx, store.ts, db.ts (IndexedDB), model.ts, nav.ts, commands.ts, vault.ts, kdf.ts, reminders.ts
  ai/            providers.ts, agent.ts, tools.ts, actions.ts, presets.ts, promptLibrary.ts, keyVault.ts,
                 deepInsights.ts, effort.ts, usage.ts, wishList.ts, workflows.ts
  domain/        same logic as Android's domain/ with matching *.test.ts
  sync/          bundle.ts (Drive sync format), drive.ts, driveTakeout.ts, googleDocs.ts, googleExtras.ts, googlePhotos.ts, sharedLists.ts
  ui/            screens and dialogs (AiScreen, NoteEditor, NotesView, SearchEverywhere, VaultScreens, insights, ...)
  styles.css + polish.css (polish layer loaded after styles.css)
web/tests/       Playwright specs (6 screen sizes, visual tour, a11y with axe-core, ai.spec.ts, commands.spec.ts)
web/public/      privacy.html, terms.html, manifest, sw.js, icons, fonts

testdata/        SHARED test data used by both apps:
  ai-actions.json          every AI tool/action + its preset (83+ actions, 14 groups)
  commands.json            every command for the search bar / Ctrl+K
  kdf-vectors.json         Argon2id/PBKDF2 vectors (both apps must produce identical keys)
  vault-recovery-vector.json
docs/            BACKLOG.md, connected-apps.md, release-notes/<version>.md, ui-polish/ (before/after)
.github/workflows/release.yml   Android + Wear + extension build, tests, release
.github/workflows/web.yml       web build, unit tests, Playwright, Pages deploy
```

---

## 4. Build, test and release

### Versioning
The **only** place to bump the version is `mykeep.versionName` in `gradle.properties` (currently
`1.61.0`). versionCode, BuildConfig links, the web app's displayed version and the release tag
`v<versionName>` are all derived from it. Bump MINOR for features, PATCH for fixes. Versions are taken in
order by parallel threads, so check the latest release tag before picking one (some numbers, e.g. 1.56.0,
were skipped because of collisions).

### CI: `.github/workflows/release.yml` (Android)
- Runs on pushes to main and PRs, **ignoring** `web/**` changes.
- Steps: JDK 21, SDK platform android-37.0, `./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true`
  (unit + Robolectric UI + screenshot tour + layout lint), build `:app:assembleRelease :wear:assembleRelease`,
  zip the extension, verify APK version with aapt2.
- On main, if tag `v<versionName>` does not exist yet, it **publishes a GitHub Release** with the phone
  APK, Wear APK and extension zip, plus `docs/release-notes/<version>.md` if that file exists.
- If the version wasn't bumped, the release step is skipped (notice in the log).

### CI: `.github/workflows/web.yml` (web)
- Runs on changes to `web/**`, `testdata/**`, `gradle.properties` or the workflow.
- `npm ci`, `npm run build` (tsc + vite), `npm test` (vitest), Playwright (`--trace off`), then deploys
  `web/dist` to GitHub Pages on main.
- Uses repository **variable** `WEB_GOOGLE_CLIENT_ID` (web OAuth client; origin `https://ddastoor.github.io`).

### Signing secrets (exist already, values NOT in this file)
GitHub Actions secrets: `KEYSTORE_BASE64` (base64 of the PKCS12 release keystore) and `STORE_PASSWORD`
(key password is the same as the store password for PKCS12). A copy of the keystore and notes live in
the Claude project's files under `release-signing/` (private to DD). Never commit keystores or passwords.
All releases share this key, so new APKs install over old ones.

### Running locally
```bash
# On the headless Ubuntu 26.04.1 LTS server, load the user-space toolchains first
# (JDK 21 in ~/.local/jdk-21, Node 22 in ~/.local/node, Android SDK 37 in ~/Android/Sdk,
# plus user-space rg/shellcheck/shfmt in ~/.local/bin and cached Playwright Chromium):
source ~/.config/mykeep/env.sh

# Android (JDK 21, Android SDK with platforms;android-37.0, ./debug.keystore — see TESTING.md)
./gradlew :app:testDebugUnitTest
./gradlew :app:recordRoborazziDebug
./gradlew :app:assembleDebug :wear:assembleDebug
./gradlew :app:testDebugUnitTest --tests 'com.example.AiAssistantTest'   # one class

# Web
cd web && npm ci && npm run build && npm test
npx playwright test --trace off            # uses the preinstalled headless Chromium
npm run dev                                # local dev server
```
Rerun only failing tests while fixing; run the full suite before pushing to main.

### Release history (short)
All on 2026-12-19/21. ~58 releases, v1.0.0 → v1.61.0.
- 1.0–1.4: initial app, sign-in/Drive backup fixes, versioned releases, quick capture, smart checklists, linking/history.
- 1.5: Google app integrations (Tasks, Hey Google, Calendar-linked notes, Contacts, Docs, Gmail capture).
- 1.6 duplicate guard · 1.7 Gemini bridge (removed in 1.57) · 1.8 when-done/self-destruct · 1.9 smart merge · 1.10 media sync for web.
- 1.12–1.15: web parity (read mode, webcam photo), live shared lists, Takeout from Drive.
- 1.16 time-savers · 1.18 messaging & capture (1–13) · 1.19 editing/privacy/reliability (33–50) · 1.20 insights · 1.20.2 privacy/terms pages.
- 1.21–1.22 camera note (photo or ≤1 min 720p video) · 1.23 Argon2id everywhere · 1.24 automatic Drive sync · 1.25 Ctrl/Cmd+J AI, dictation.
- 1.26–1.40: BYOK AI assistant grows: presets (1.26), AI helpers 1–50, voice conversation (1.32), merge/split/move/plan-first + Include locked notes (1.32–1.34), action batches (1.35–1.40), editable prompt library (1.37), data-safety (1.38).
- 1.41–1.51: UI polish batches 1–8 (warm palette, empty states, headers, dark mode, motion), AI settings/place reminders/shared lists actions (1.46, 1.49), search everywhere (1.50), web sign-in bar fix (1.51).
- 1.52 AI summarise found notes · 1.53 AI settings freeze fix · 1.54 live model list · 1.55 command search split from notes, typo tolerance · 1.57 Gemini app hand-off removed · 1.58 AI finishes simple requests (one smart search, Retry) · 1.59 Deeper insights web research with optional personal-detail masking · 1.60 Web Meeting notes from Calendar parity, remaining AI assistant action batches, web Text from photo OCR, and wide-screen typography polish · **1.61 Everyday productivity tools (Open Tasks inbox, Inline Quick Calculator & Unit Converter, Copy Formatted rich text, Focus/Pomodoro Timer, Side-by-Side Reference Note, and Text Cleanup utilities + AI actions)**.

---

## 5. Shared contracts and parity tests

| Contract | File | Android side | Web side |
|---|---|---|---|
| AI actions + presets | `testdata/ai-actions.json` | `ai/AiActions.kt`, `AiAssistantTest` | `web/src/ai/actions.ts`, `ai.test.ts` |
| Command search | `testdata/commands.json` | `ui/AppCommands.kt`, `AppCommandsTest` | `web/src/commands.ts`, `commands.test.ts`, `tests/commands.spec.ts` |
| KDF vectors | `testdata/kdf-vectors.json` | `KdfVectorsTest` | `kdf.test.ts` |
| Vault recovery | `testdata/vault-recovery-vector.json` | `VaultRecoveryTest` | `vault.test.ts` |
| Drive sync bundle | `GoogleDriveSyncManager.kt` (DriveSyncBundle) | `MyKeepDomainAndSyncTest` | `web/src/sync/bundle.ts` + `bundle.test.ts` |
| Domain logic | `app/.../domain/*.kt` | `*Test.kt` | `web/src/domain/*.ts` + same test cases |

Tests fail if a tool/action lacks an `ai-actions.json` entry (or its preset is empty), or if a drawer,
rail or create-menu entry has no command, or a search example ranks differently.

### Command search (`testdata/commands.json`)
Every screen, create action, tool and setting reachable with the mouse is a command, searchable from the
search bar and Ctrl+K (web) / swipe-down or Ctrl+K (Android). Groups: Create, Go to, Tools, Settings,
Help, Ask AI. `platforms` defaults to both. Settings commands are generated from the AI settings list;
"Ask AI" rows come from `ai-actions.json`. Commands are shown clearly apart from notes; matching is
typo-tolerant (1.55). **Add an entry with every new screen or action.**

---

## 6. The BYOK AI assistant

Files: Android `app/src/main/java/com/example/ai/`, web `web/src/ai/` + `web/src/ui/Ai*.tsx`. Kept in step
file-for-file (`AiProviders.kt` ↔ `providers.ts`, `AiAgent.kt` ↔ `agent.ts`, `AiTools.kt` ↔ `tools.ts`,
`AiKeyStore.kt` ↔ `keyVault.ts`, `AiPresets.kt`/`PromptLibrary.kt` ↔ `presets.ts`/`promptLibrary.ts`,
`AiDeepInsights*.kt` ↔ `deepInsights.ts` + `ui/insights.tsx`).

- **Providers:** Google Gemini (default model `gemini-flash-latest`), OpenAI (`gpt-5.4-mini`), Anthropic
  Claude (`claude-opus-5-5`). Called directly from device with the user's key; conversations kept in a
  provider-neutral `AiMessage` shape; raw model turns are kept because Gemini thought signatures and
  Claude thinking blocks must be sent back unchanged.
- **Live model list (1.54):** the Model menu lists every model the key can use, fetched from the
  provider's models endpoint (paged) and cached with a timestamp.
- **Thinking effort** per model (`AiEffort.kt` / `effort.ts`), probed from the provider where possible.
- **Key storage:**
  - Android: the key is encrypted with an Android Keystore key that never leaves the phone and only works
    for 30 s after fingerprint/face/screen-lock unlock (`AiKeyStore.kt`).
  - Web: encrypted in this browser only with a password the user picks (Argon2id → AES-GCM; PBKDF2 keys
    from before are re-sealed on unlock). Unlocked key lives in memory only and relocks after idle
    minutes. Never synced, backed up or exported (`keyVault.ts`).
  - **Backup key:** optional second key for the same provider (e.g. a free one) sealed the same way, used
    automatically when the main key runs out of credits/quota.
- **Retry / fallback:** busy statuses (408, 429, 500, 503, 529) are retried with backoff honouring
  `retry-after`; if the chosen model stays busy, `callChain` tries `fallbackModels()` in turn (each with
  its own default effort). Out-of-credits switches to the backup key. Each request has a timeout and one
  retry. Friendly one-line error messages per provider.
- **Agent loop:** tool calls against the user's notes (search, read, create, edit, checklist, tags,
  reminders, merge/split/move, templates, habits/journal, settings, sync, places, shared lists, open
  screens...). Since 1.58: one "smart search" expands related words in one go (doctor/Dr/clinic...), can
  filter notes containing phone numbers, reads recent journal entries in one step; when it runs out of
  steps it answers with what it found; failures show a **Retry** button.
- **Plan first:** multi-step or bulk requests call `plan_steps` before changing anything, marking each
  step ✓ doable / ✗ not; the user can untick steps; "Run the doable steps" or Cancel. Never silently skip.
  Unsupported requests are saved to a local **AI wish list** (`wishList.ts`). Workarounds are offered
  (e.g. draft an email as a note).
- **Undo:** every AI change can be undone with one Undo button under the reply (changes are recorded with
  version history).
- **Include locked notes:** switch in the prompt box, off by default, per chat. When on, still needs vault
  PIN / note password / biometrics, and shows a free-tier privacy warning. AI may open the lock screen but
  never unlocks the vault, removes a note password or deletes the AI key. Security settings and app lock
  stay user-only. Risky actions (delete forever, empty trash, sharing, anything leaving MyKeep) always ask.
- **Presets / prompt library:** each action in `ai-actions.json` carries a preset; presets are grouped like
  the app's menus, searchable, context-aware (checklist presets when a checklist is open), most-used first.
  Users can add/edit/delete presets and groups and hide built-ins (1.37); the library syncs via Drive.
- **Other AI surfaces:** ✨ note sheet (per-note presets), AI tools sheet, voice conversation (1.32),
  dictation mic, Ctrl/Cmd+J opens the assistant, weekly digest note, usage meter (`AiUsage*`), camera
  input (webcam on web), summarise found notes into one note (1.52), Deeper insights (see Pending §1).
- The old **Gemini app hand-off / bridge was removed in 1.57.0** at DD's request.

---

## 7. Encryption design

- **KDF** (`data/vault/Kdf.kt` ↔ `web/src/kdf.ts`): Argon2id v1.3, 32-byte output, default 19 MiB / 2
  passes / 1 lane (OWASP). Each derived key carries a spec string
  `argon2id$v=19$m=<KiB>,t=<passes>,p=<lanes>$<b64 salt>`; a bare Base64 salt means legacy
  PBKDF2-HMAC-SHA256 (120,000 iterations), still readable and upgraded on next successful unlock.
  Passwords are UTF-8. Vectors in `testdata/kdf-vectors.json`.
- **Envelope encryption for the vault** (`VaultCrypto.kt` ↔ `vault.ts`): notes are sealed with a random
  256-bit AES "vault key"; that key is stored only wrapped by the PIN-derived key, so it travels with
  Drive sync and unwraps on any device with the PIN. Changing devices/PIN never re-encrypts notes. Sealed
  string format: `mkv1:` + Base64(12-byte IV + AES-GCM ciphertext+tag). Empty strings stay empty.
- **Biometric unlock** (Android, `DeviceKeyWrapper.kt`): vault key wrapped again with a non-exportable
  Android Keystore key. Web uses passkeys (WebAuthn: Windows Hello/Touch ID/phone) with PIN fallback.
- **Sensitive notes:** each has its own password; stored as `<spec>|<wrapped key>`; unlocking one doesn't
  unlock others; relocks on leave.
- **Vault recovery kit** (`VaultRecovery.kt` ↔ vault.ts): a printable recovery code (alphabet
  `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`) also wraps the vault key; the code never leaves the printout; newest
  kit wins on sync. Vector: `testdata/vault-recovery-vector.json`.
- **Encrypted backups / password exports** (`SecureExport.kt` ↔ `domain/secureExport.ts`): AES-GCM with an
  Argon2id key, cross-readable between apps; older PBKDF2 files still open.
- **Auto-lock** timer (1/2/5/15/30 min or never) for vault and open password notes.

---

## 8. Google Drive sync

- One JSON bundle `mykeep_vault.json` in the Drive **appDataFolder**, plus media files
  `mykeep_media_<id>` (images, drawings, voice, video). Format: `DriveSyncBundle` in
  `GoogleDriveSyncManager.kt` and `web/src/sync/bundle.ts`, `SCHEMA_VERSION = 2` (v2 added attachments,
  deletions/tombstones (180-day TTL), recurrence, source and when-done fields). **An absent field means
  "unknown, keep what you have", never "empty"** — keep that rule when adding fields; old builds ignore new
  fields.
- Carries notes, tags (ids, nested), checklist items with indent, vault key material (wrapped), recovery
  kit, prompt library, shared-list links, `pinnedInTags`, `lastEditedBy`, `conflictJson`.
- **Automatic sync** (1.24) on edit on both apps, with per-note sync state (synced/waiting/failed/off) and a
  header label on wide web screens. Android uses `DriveAutoSync.kt` + WorkManager; web syncs while a tab is open.
- **Conflicts:** raised only when this device changed the note since last sync and the other copy is newer
  and different; both versions kept; Keep this / Use other / Keep both / Merge. Locked and password notes
  stay last-write-wins.
- Weekly JSON backup to a Drive folder "MyKeep Backups" (newest 8). Device settings (saved searches,
  smart folders, colour rules, etc.) are per device, not synced.
- Scopes: `drive.appdata`, `drive.file`, `drive.readonly` (Takeout import from Drive) (Docs/Sheets export, backups, read-only share links), plus
  Gmail readonly, Calendar readonly, Tasks, Contacts, Photos Picker where those features are used.

---

## 9. PENDING WORK (pick up here)

All engineering backlog items agreed with DD on 2026-12-21 are now **complete and shipped through `v1.61.0`**.
Only owner-only real-device / live API key / Google Cloud Console steps remain (see §9.5).

### 9.1 Recently shipped: `v1.61.0` (everyday productivity tools)
- Shared domain logic in `app/.../domain/ProductivityTools.kt` ↔ `web/src/domain/productivity.ts` (zero DB/sync schema changes; locked & sensitive notes strictly excluded):
  - **Open Tasks inbox** (`Routes.OPEN_TASKS` ↔ `#/tasks`, `go_tasks`, `open_screen:tasks`): cross-note interactive hub for unticked checklist items and Markdown `- [ ]` tasks with search, tag filter chips, and in-place ticking with Undo.
  - **Inline Quick Calculator & Unit Converter:** offline safe parser for arithmetic, percentages, and 6 unit dimensions with one-tap inline Insert.
  - **Copy formatted:** clean XSS-safe semantic HTML + plain text (`ClipData.newHtmlText` on Android, `ClipboardItem` on web).
  - **Built-in Focus / Pomodoro Timer:** `5 / 15 / 25 / 45 min` countdown bar inside the note editor with one-tap `## Focus log` entry.
  - **Side-by-Side Reference Note:** split pane on desktop (`>= 1024px`) & Android tablet (`>= 840dp`), compact inline toggle bar on phones.
  - **One-Tap Text Cleanup Utilities** (`Text cleanup…` dialog + AI `text_cleanup` tool in `testdata/ai-actions.json` with Undo).

### 9.2 Recently shipped: `v1.60.0` (backlog completion)
- **Web parity — Meeting notes from Calendar** (`web/src/domain/integrations.ts`, `web/src/sync/googleExtras.ts`,
  `web/src/ui/screens.tsx`, `web/src/nav.ts`, `testdata/commands.json`): uses `calendar.readonly` over
  `[now - 2h, now + 12h]`, ranks ongoing → upcoming → recently ended, ignores cancelled & all-day events,
  and creates pre-filled Markdown meeting notes matching Android's `MeetingNotesFromCalendar.kt` 1:1.
  Also enabled **Text from photo (OCR)** on the web via Tesseract.js (`docText.ts`).
- **Remaining AI assistant action batches** (`testdata/ai-actions.json`, `AiActions.kt`, `AiTools.kt`,
  `web/src/ai/tools.ts`, `AiAssistantController.kt`, `MyKeepViewModel.kt`, `MyKeepApp.kt`, `AiScreen.tsx`,
  `App.tsx`):
  - Note colour search (`search_notes.color`) and colour filter views (`filter_by_color`, including aliases &
    display names, opening Notes filtered to a colour or clearing with `all`).
  - Capture screens (`open_capture`: `photo`, `video`, `scan`, `ocr`, `voice`, `sketch`, `clipboard`) on both
    Android and web (webcam for photo/video/scan).
  - Meeting notes & Takeout screens (`open_screen`: `meeting_notes`, `import`).
  - Export/import (`export_notes`: `import_keep`, `json_backup`, `markdown_zip` — always confirms before
    anything leaves MyKeep; reports excluded locked notes on Markdown export).
  - Lock-screen notes (`lock_screen`: `list`, `pin`, `unpin` on Android; phone-only explanation on web;
    asks confirmation before pinning; supports Undo; hard-blocks vault-locked and password-protected notes
    even when `IncludeLockedPort` is active).
  - User-tap-only boundary preserved: starting/joining shared lists, app lock, unlocking vault, removing note
    passwords, and deleting AI keys remain strictly manual.
- **Wide-screen typography & reading measure polish:** editorial reading line lengths and spacing on desktop
  (`web/src/polish.css` `@media (min-width: 1100px)`), centered `FormMaxWidth` on Android tablets
  (`DuplicatesAndMeetingScreens.kt`, `TimelineScreen.kt`, `AiAssistantScreen.kt`), and horizontal filter-chip
  scrolling on narrow screens.

### 9.3 Recently shipped: Deeper insights upgrade (`v1.59.0`)
Merged `origin/claude/project-thread-ekyhq9` (`5923c12`) into `main` and shipped as `v1.59.0` (2026-12-21):
- Provider web search (Gemini Google Search grounding, OpenAI `web_search`, Claude `web_search`) returning
  summary, key facts, official links, suggested next steps, related notes, tags, dates and to-dos, with
  cited sources, searches used, and one-tap "Add to note".
- **"Mask personal details"** (off by default, remembered) with optional **"Also mask names"** and
  per-run **"Send without masking this time"** (`AiRedact.kt` ↔ `web/src/ai/redact.ts`), plus **"What was
  sent"** preview. Locked/sensitive notes never sent.
- Still needs a real API key from DD to verify live Google Search grounding end-to-end (see §9.5).

### 9.4 Known-flaky tests
- **Robolectric nested-dialog tests:** Compose dialogs that contain a text field (especially nested dialogs,
  e.g. the prompt library editor) can never reach idle under Robolectric, so tests hang/fail intermittently.
  Past fixes: `f3afb39`, `5cb37a2` (test the editor without typing into a nested dialog), `b97a99f`
  (AppCommandsTest on Robolectric for org.json). If a UI test with a dialog + TextField goes flaky, test the
  state/logic directly or avoid text entry inside the nested dialog rather than adding sleeps. Never disable
  or skip tests to get green.
- *(Fixed in `v1.59.0`)* `MyKeepDomainAndSyncTest.kt`: `automatic sync uploads an edit on its own and retries
  after a failure` now waits until both `!isDirty` and `syncStatus is DriveSyncStatus.Synced`, eliminating the
  race between `markNotesClean()` and `_syncStatus.value = synced`.

### 9.5 Things only DD can do (not code)
1. **Verify AI features with a real Gemini key** (free key from https://aistudio.google.com/apikey):
   assistant chat, plan-first, undo, include-locked, backup key fallback, live model list, Deeper insights
   with Google Search grounding and masking.
2. **Test video recording on a real phone** (New note with camera → video, up to 1 min, 720p). Robolectric
   can't exercise CameraX recording.
3. **Google Cloud Branding page** (project mykeep-518207): App name MyKeep; home page
   `https://ddastoor.github.io/MyKeep/`; privacy `https://ddastoor.github.io/MyKeep/privacy.html`; terms
   `https://ddastoor.github.io/MyKeep/terms.html`; authorized domain `ddastoor.github.io`; no logo (avoids
   extra review). Save, then **Audience → Publish app**. Gmail/full Drive are restricted scopes, so an
   "unverified app" warning remains until Google verification; fine for personal use.
4. **Enable APIs** in mykeep-518207 and add scopes on the consent screen
   (https://console.cloud.google.com/auth/scopes?project=mykeep-518207):
   - Google Calendar API (`calendar.readonly`) — web agenda note and web meeting notes from Calendar.
   - Google Photos Picker API (`photospicker.mediaitems.readonly`) — web Google Photos picker.
   - Gmail API (`gmail.readonly`) — Gmail label import on web/Android.
   - Drive API is already enabled.

### 9.6 Housekeeping
- Audited all 32 `origin/claude/*` remote branches (2026-12-21): all historical `origin/claude/*` branches
  (including `claude/project-thread-ekyhq9`, merged for `v1.59.0`) are now merged into `main` and are
  intentionally kept untouched for audit history per DD.
- `docs/BACKLOG.md` stale statuses reconciled on 2026-12-21 (Time-savers table, Sensitive notes, UI polish
  batches 1–8, and removed Gemini bridge notes).
- Keep `docs/release-notes/<version>.md` for anything user-visible.

---

## 10. How to work on this repo (checklist for each change)
1. Implement on **both** Android (`app/`) and web (`web/`), with the same wording and behaviour; webcam for
   any camera feature.
2. Add/update entries in `testdata/commands.json` (new screens/actions) and `testdata/ai-actions.json`
   (new AI tools, each with a preset).
3. Add tests on both sides (mirror test cases for domain logic).
4. Bump `mykeep.versionName` in `gradle.properties`; add `docs/release-notes/<version>.md`.
5. Commit to main (or merge your branch into main), push, and watch both workflows:
   `gh api 'repos/ddastoor/mykeep/actions/runs?branch=main&per_page=4' --jq '.workflow_runs[]|"\(.name) \(.status) \(.conclusion)"'`.
6. Confirm the GitHub release `v<version>` exists with the APKs and the Pages site shows the new version.
7. Update `docs/BACKLOG.md` and this file's Pending section.
