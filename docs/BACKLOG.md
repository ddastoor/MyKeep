# MyKeep backlog

Ideas that are agreed but not started yet.


## Web version on GitHub Pages

Requested by DD on 2026-12-19. Status: backlog, not started.

### Goal
A web version of MyKeep, like Google Keep's web app, hosted on GitHub Pages from the same repo
(https://ddastoor.github.io/MyKeep/). The repo is public, so Pages is free.

### Parity requirement (DD's words, summarized)
- **Must be exactly 1:1 with Android:** full CRUD for all notes, including:
  - creating, editing and deleting notes
  - adding pictures/images to a note
  - adding voice/audio notes to an existing note
  - every other note content type (checklists, drawings, Markdown, tags)
- **Everything else:** as close to 1:1 as the browser allows, on both versions.

### Known platform limits (agreed acceptable)
- Location reminders only fire while the tab is open (no background geolocation in browsers).
- Biometric vault uses WebAuthn / passkeys instead of Android biometrics.

### Technical direction (proposal)
- Compose Multiplatform (Wasm/JS target) to share the Kotlin UI and domain code with Android.
- Browser storage (IndexedDB/OPFS) for notes and media; Google Drive sync keeps web and phone in step.
- Needs a Web OAuth client in Cloud project mykeep-518207 with origin https://ddastoor.github.io.
- Pages deploy via a GitHub Actions workflow on pushes to main; show the same version number as the APK.
