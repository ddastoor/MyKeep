# MyKeep backlog

Ideas that are agreed but not started yet.


## Web version on GitHub Pages

Requested by DD on 2026-12-19. Status: **built** (web/, deployed by .github/workflows/web.yml).
Built as a React/TypeScript app rather than Compose Multiplatform, so it ships without
restructuring the Android modules other work is changing. See web/README.md.
Android 1.10.0 syncs images, drawings and voice notes (as `mykeep_media_<id>` files in the Drive
appDataFolder), permanent deletions, synced tag ids and the recurrence, source and when-done fields,
so notes made on either side arrive whole on the other.

### Standing rule: phone and web stay 1:1 (DD, 2026-12-19)
Every feature added to one app is added to the other, unless the platform truly can't do it
(for example background location, the lock screen or Android-only Google app hooks). Where the
phone uses the camera, the web uses the computer's webcam.

### Web parity work
| Item | Status |
|---|---|
| First-launch Google sign-in screen (like Android's) | built |
| Read-only READ mode (no ticking or editing until EDIT) | built (1.12.0) |
| Take a photo: phone camera / computer webcam | built (1.12.0) |
| When done: keep, archive or self-destruct, Mark done, countdown with Keep | built |
| Smart merge suggestions and "merge into a new note" | built |
| Exact-duplicate guard (SHA-256 of note content) | built |
| Ask Gemini (copy the prompt, paste the reply back; review, apply, undo) | removed in 1.57.0, replaced by the in-app AI assistant |
| Import a Google Keep Takeout straight from Google Drive (both apps) | built (1.15.0) |
| Scan a document (webcam on a computer, like the phone's scanner) | built |
| Send via Gmail, send to Google Docs, download as HTML | built |
| Meeting notes from Calendar | built (1.60.0; uses `calendar.readonly`, same ranking and draft format as Android) |
| Live shared lists (which notes are linked travels in Drive sync, so phone and web share one file) | built (Android 1.14.0) |
| Lock-screen pin, home-screen widgets, Wear, "Hey Google" | not possible in a browser |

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

## Time-saving features (phone and web)

Requested by DD on 2026-12-19 ("all" of the list below). Status: **built in 1.16.0** (web shipped first, Android in 1.16.0). Every item is built on
both Android and the web app, as close to 1:1 as each platform allows.

| # | Feature | Android | Web |
|---|---|---|---|
| 1 | **Search filters and saved searches:** narrow by type, color, tag and date (today, 7 days, this month, 30 days, this year); save a search such as "Receipts this month" and reapply it with one tap | built | built |
| 2 | **Quick switcher:** type a few letters to jump to any note | swipe down on the search bar, or Ctrl+K on a keyboard | Ctrl+K / Cmd+K |
| 3 | **Keyboard shortcuts:** new note, new list, search, switcher, archive, pin, trash, toggle checkbox, help (?) | hardware keyboards (Ctrl+N, Ctrl+K, Ctrl+F, Meta+/ shortcut list) | full set, ? shows the list |
| 4 | **Paste to checklist:** pasting several lines into a list item makes one item per line (bullets, numbers and [x] are understood) | built | built |
| 5 | **Web clipper:** save the current page or selected text into MyKeep in one click | "Save to MyKeep" in the text-selection menu, plus the share sheet | bookmarklet in Settings |
| 6 | **Install the web app:** works offline and opens like a desktop app | Settings link to the web app for computers | Install button, offline precache |
| 7 | **Share as image or PDF:** a clean, styled picture or PDF of a note | share sheet | share sheet or download |
| 8 | **Read aloud:** listen to a note | Android text-to-speech | browser speech synthesis |
| 9 | **Daily note:** one tap opens today's checklist; yesterday's unticked items carry over | built | built (shortcut t) |
| 10 | **Snooze reminders:** 1 hour, this evening, tomorrow morning | notification buttons | notification and in-app reminder buttons |
| 11 | **Bulk edit:** tag, color, pin, archive, move to vault, set or clear reminders on many notes at once | built | built |

Notes:
- Saved searches are kept per device (they are view settings, not notes).
- The daily note is a checklist titled with the date and marked with `sourceFingerprint = "daily:YYYY-MM-DD"`, so
  both apps find the same note after sync. Carried-over items are copied; yesterday's note is left as it was.
- Browsers can only snooze while the tab is open, the same limit as web reminders.

## Google app integrations

Requested by DD on 2026-12-19. Status: **built in 1.5.0** (all six). How to use them: docs/connected-apps.md.

1. **Google Tasks sync.** Checklist items with a due date appear in Google Tasks (and so in the
   Calendar and Gmail side panels); ticking them off on either side syncs both ways.
2. **"Hey Google" voice commands.** Assistant/Gemini app actions: "add milk to my Groceries list in
   MyKeep", "open my Packing note", without opening the app.
3. **Notes tied to Calendar events.** Attach a note to a meeting; it pops up as a notification
   5 minutes before the event starts and is linked from the event.
4. **Contacts linking.** Mention a person in a note (`@Shehnaz`) and see every note about them in
   one place, with one-tap call or WhatsApp.
5. **Send to Google Docs.** Turn a long note into a formatted Google Doc for editing or sharing,
   with a link back to the note.
6. **Gmail capture with a link back.** Sharing an email to MyKeep keeps a link that reopens that
   exact email thread.

## Exact-duplicate guard (SHA-256)

Requested by DD on 2026-12-19. Status: **built in 1.6.0**. New notes that match an existing note exactly are rejected with a warning and an Open button.

When a new note is saved, compute a SHA-256 of its normalized content (title, body or checklist
items, and attachment file hashes). If an existing note (not in Trash) has the same hash, warn the
user and reject the new note, with a button to open the existing one. Applies to every way a note
is created: typing, share-to, clipboard catcher, Takeout import, automation and Wear OS. The
existing Duplicate Finder keeps handling near-duplicates.

## Sensitive notes with their own password

Requested by DD on 2026-12-19. Status: **built** (database v5, Argon2id in 1.23.0; `data/vault/SensitiveNotes.kt` and `web/src/domain/sensitive.ts`).

- Any note can be marked **Sensitive** and later turned back into an ordinary note. Off by default.
- A sensitive note shows a separate lock icon. Its content opens only after entering that note's
  own PIN or password; each sensitive note can have a different one.
- Unlocking one note does not unlock others, and the note re-locks when you leave it.
- Removing the sensitive status asks for the note's password first.

## Smart merge suggestions

Requested by DD on 2026-12-19. Status: **built in 1.9.0**. Menu → "Duplicates & merges" → Suggested merges, or select notes on the home screen → ⋮ → "Merge into one note".

- Scan all notes and suggest groups that belong together, based on shared keywords and entities
  (for example "Aadhaar", a PAN or account number, a person's name), tags and similar titles.
- The user picks which notes in a suggested group to merge (or adds/removes notes).
- Ask for the merged note's title, pre-filled with a sensible default (the shared keyword or the
  oldest note's title).
- Merged note combines bodies, checklist items, attachments and tags in date order.
- The user chooses to keep or delete (move to Trash) the original notes; undo is available.

## Reminders with "when done" and self-destruct

Requested by DD on 2026-12-19. Status: **built in 1.8.0**. Note menu → "When done…" (Keep, Archive or Self-destruct, optional end date); "Mark done" in the menu and Done on the reminder.

- Every note can have a reminder (time, repeating, or place) plus a **When done** choice:
  Keep, Archive, or **Self-destruct**.
- "Done" comes from: tapping **Done** on the reminder notification, ticking the last checklist
  item, or a set expiry date ("self-destruct on 31 Dec").
- Self-destruct is safe by default: a countdown badge on the card, a "self-destructs in 24 h,
  Keep?" notification, then the note goes to Trash (restorable for 7 days), never straight to
  permanent delete.
- Pinned, locked and sensitive notes ask before self-destructing.

## Gemini bridge (round trip through the Gemini app)

Requested by DD on 2026-12-19. Status: built in 1.7.0, **removed in 1.57.0** at DD's request: the in-app AI assistant (your own key) does all of this directly.

1. Select some or all notes, tap **Ask Gemini**, pick a task: Summarize, Merge and de-duplicate,
   Pull out to-dos as a checklist, Organize and tag, Rewrite or translate, or a custom instruction.
2. MyKeep builds one message: a tested prompt plus the notes in a compact Markdown format with a
   stable id per note, and shares it to the Gemini app (Android share sheet; falls back to copy).
   Large selections are split into numbered parts.
3. The prompt makes Gemini answer with a single fenced `mykeep` block: updated notes by id, new
   notes, suggested tags, and notes it suggests archiving.
4. Share Gemini's reply back to MyKeep (or just copy it; the clipboard catcher spots the block).
   MyKeep shows a preview: new notes, before/after for edited notes, proposed archives. Approve all
   or one by one.
5. Applied changes are saved with version history, so each note can be undone.

Locked and sensitive notes are left out by default. The user can choose to include them: MyKeep
then asks for explicit permission ("Send 2 sensitive notes to Gemini? Their text will leave this
device."), and each sensitive note needs its own PIN/password before it is unlocked and sent.
Images aren't sent, only their captions and OCR text.

## Knowledge, insights and privacy features (phone and web)

Requested by DD on 2026-12-19 (the "MyKeep — Feature Ideas" list). Items already in MyKeep, or being
built by the time-saver, messaging, organising and editing threads, were skipped: Markdown, checklists,
templates, colours, pins, version history and compare/restore, saved searches, date/tag/colour/type
filters, nested and multiple tags, smart folders, note links and backlinks, Gemini summarize, rewrite,
translate, tag and to-do tasks, duplicate finder, widget, Quick Settings tile, share sheet, voice notes
and transcripts, document scanning, image OCR on capture, sensitive notes and the vault, auto-lock,
hidden notification previews, daily note, recurring reminders, Google Calendar, Drive sync and
conflicts, sync status, backups, JSON/Markdown/HTML/PDF export, read mode and focus mode, timeline,
on this day, recent notes, keyboard shortcuts.

Status: **built on both apps** (Android 1.20.0 and the web app). Platform notes say where the two apps differ.

| # | Feature | Android | Web |
|---|---|---|---|
| 1 | **Ask MyKeep:** ask a question in plain words; MyKeep ranks passages across all notes on the device (BM25), answers with the best sentences and cites each source note with the supporting passage. (The earlier "Ask Gemini with these sources" hand-off was removed in 1.57.0 in favour of the in-app BYOK AI assistant.) | on-device | on-device |
| 2 | **Related notes and suggested connections:** a panel in each note listing similar notes (shared words, tags, people and places), with one tap to insert a [[link]] | yes | yes |
| 3 | **Knowledge graph:** notes as dots, links, backlinks and strong similarities as lines; tap a dot to open the note | Compose canvas | SVG |
| 4 | **Entity extraction:** people, places, dates, amounts, emails, phone numbers and topics found in a note, shown under Insights and searchable | on-device rules | on-device rules |
| 5 | **Automatic tag suggestions:** tags used on the most similar notes are suggested in the editor | yes | yes |
| 6 | **Expand a short note** (originally a Gemini bridge task; replaced by the in-app AI assistant presets in 1.57.0) | yes | yes |
| 7 | **Better search:** "exact phrase" in quotes, `in:all` / "Search everywhere" toggle for Archive and Trash, text inside PDFs, documents and recognised images, recent search history and suggestions while typing | yes | yes |
| 8 | **PDF and document attachments:** attach PDF, TXT, Markdown, CSV or other files; text is extracted for search and Ask MyKeep; a preview opens the file | PDF text by rendering pages and ML Kit text recognition (Android has no PDF text API); Word .docx and text files read directly | PDF text via pdf.js; .docx and text files read directly |
| 9 | **Handwriting and image text recognition:** "Recognise text" on a drawing or image stores the text for search | ML Kit | Tesseract.js (downloads its model on first use) |
| 10 | **Receipt recognition:** recognised text that looks like a receipt suggests merchant, date and total as the title and a Receipts tag | yes | yes |
| 11 | **Encrypted backups and password-protected exports:** export all notes (or the current selection) as a file encrypted with a password (AES-GCM with an Argon2id key, same scheme as the vault; older PBKDF2 files still open); import it on either app | yes | yes |
| 12 | **Biometric app lock:** the whole app asks for fingerprint/face (or the device PIN) when opened | BiometricPrompt (fingerprint, face or screen lock) | passkey (Windows Hello, Touch ID, phone) with the vault PIN as fallback |
| 13 | **Habit tracking:** habits with a tick per day, streaks and a 12-week grid; each habit is a synced note | yes | yes |
| 14 | **Daily journal:** one journal entry per day with a prompt, optionally created automatically; Reading journal and Project journal templates | yes | yes |
| 15 | **Daily summary and dashboard:** today's reminders, overdue items, open daily-note tasks, habits left today, a resurfaced note and stats, with cards the user can show, hide and reorder | yes | yes |
| 16 | **Follow-up reminders:** "Follow up in 3 days / 1 week / 2 weeks" in the reminder picker | yes | yes |
| 17 | **Note activity statistics:** notes per month, words written, busiest days, top tags, longest streak | yes | yes |
| 18 | **Random note and daily resurfacing:** open a random note; one older note resurfaced each day | yes | yes |
| 19 | **Map view:** notes with a place on an OpenStreetMap map | OSM tiles | OSM tiles |
| 20 | **Custom note covers:** pick an image attachment or a colour gradient as the card's cover | yes | yes |
| 21 | **Custom note ordering:** drag notes into your own order (Sort: Custom) | yes | yes |
| 22 | **Undo and redo in the editor** | already built | already built |
| 23 | **Floating quick note:** a small always-on-top window for jotting | a small floating window over the current app (drawer: Floating quick note) | Document Picture-in-Picture in Chrome and Edge; a pop-up window elsewhere |
| 24 | **Cross-device clipboard:** "Send clipboard to my devices" puts the text in a synced Clipboard note; the other app offers to copy the newest clip | yes (needs Drive sync) | yes (needs Drive sync) |

Notes:
- Everything runs on the device; nothing needs a paid backend. Optional AI answers use the in-app BYOK AI
  assistant (which replaced the earlier copy-and-paste Gemini bridge in 1.57.0).
- Habits, journal entries and the clipboard note are ordinary notes marked by `sourceFingerprint`
  (`habit`, `journal:YYYY-MM-DD`, `clipboard`), so Drive sync carries them with no format change.
- Where to find them: drawer › **Insights** (Ask MyKeep, Dashboard, Today's journal, Habits, Random note,
  Knowledge graph, Map, Statistics, Send clipboard, Floating quick note) on both apps; in a note, the
  **Connections** panel, ⋮ › **Attach document** and ⋮ › **Cover…**; on the home screen the **Recent first /
  My order** chip (select one note › ⋮ › Move earlier/later on Android, drag on the web); Settings ›
  **Privacy and backups** (app lock, password-protected backup, journal on start).
- Only on the web: dragging cards to reorder (Android uses Move earlier/later). Only on Android: nothing;
  every item has a counterpart on the web.
- Shared logic is `app/.../domain/Insights.kt` and `web/src/domain/insights.ts`, with the same test
  cases; encrypted backups are `SecureExport.kt` / `secureExport.ts` and each app reads the other's files.

## Messaging, Google apps, browser and everyday capture (items 1–13, phone and web)

Requested by DD on 2026-12-19 ("build out all 50"). Status: **built in 1.18.0**. Shared logic lives in
`app/.../domain/CaptureTools.kt` and `web/src/domain/capture.ts` (same test cases on both sides).
On Android most of it is under note ⋮ › **Send & capture…** and drawer › **Capture & expiry**; on the web
under note ⋮, the **+** button and the **Expiry tracker** page.

| # | Feature | Android | Web |
|---|---|---|---|
| 1 | **Send list to WhatsApp** as a ☐/☑ list; **tick off from a reply** pasted back ("☑ Milk", "got eggs and bread", "rice ✅") | built | built (opens wa.me) |
| 2 | **Import a WhatsApp chat export** (.txt or .zip) as a checklist (one item per line, no repeats) or as the whole chat; filter by sender | built: share the export to MyKeep, or pick the file in Capture & expiry | built: + › Import a WhatsApp chat |
| 3 | **Tap-to-act text:** Call and WhatsApp for phone numbers, Maps for addresses, Pay for UPI IDs, Directions for a note's place | built | built; calls and UPI payments are **phone only** (on a computer the chip copies the number or UPI ID) |
| 4 | **Google Photos picker** | built: opens the Google Photos app's picker (system photo picker if Photos isn't installed) | built with the Google Photos Picker API (needs the API turned on, see below) |
| 5 | **Google Maps places:** sharing a place saves its name, address, map link and a Directions button | built: share from Google Maps to MyKeep | built: + › Place from Google Maps (paste the link), or share to the installed web app |
| 6 | **Reminders on the web** reach the computer as browser notifications | n/a (already native) | built earlier; now asks for notification permission the first time a reminder or expiry is set. **Web limit:** only while a MyKeep tab is open |
| 7 | **Chrome extension:** save page, selection, link, image or screenshot; notes in the side panel | **web only** (Android has no browser extensions; use Share › MyKeep) | built in `extension/`, zipped into every GitHub release |
| 8 | **Paste and drag in images:** into a note, or anywhere on the notes screen for a new note | **web only** (Android uses Share and the image picker) | built |
| 9 | **Slash commands:** `/` for checklist item, date, time, tomorrow, heading, list, table, quote, code, divider, note link, expiry date, template | built (note body) | built (note body) |
| 10 | **Expiry tracker:** an "Expires: 12 Mar 2027" line (or ⋮ › Set expiry date, or `/expiry`) gets a reminder 30 days before, once per date; tracker lists expired, within 30 days and later | built | built |
| 11 | **On this day:** notes written on today's date in earlier years, on top of Notes; hide for today | built | built |
| 12 | **Shortcut to one note** | built: pinned home-screen shortcut (mykeep://note/…) | built: desktop shortcut file (.url / .webloc / .desktop) or drag the link |
| 13 | **Share via QR:** the note travels inside a link to MyKeep for the web, so any phone's camera can open and save it | built | built; the receiving page is `#/qr?d=…` |

Notes:
- No database change: the expiry date is a line in the note text, so it syncs and can be edited as text.
- QR codes hold text only (title, body, list items, ticks); long notes are shortened to fit.
- **Google Photos on the web** needs the Google Photos Picker API enabled in the MyKeep Cloud project
  (https://console.cloud.google.com/apis/library/photospicker.googleapis.com?project=mykeep-518207) and the
  `https://www.googleapis.com/auth/photospicker.mediaitems.readonly` scope added on the OAuth consent screen
  (https://console.cloud.google.com/auth/scopes?project=mykeep-518207). Until then the web dialog says the API isn't turned on.

## Organising, capture, lists, time, housekeeping and sharing (items 14–32, phone and web)

Requested by DD on 2026-12-19 ("build out all 50 features"). Status: **built**. Most live under a new
**Organise & lists** page (drawer and rail on Android, side rail and drawer on the web), and the note
menu's **List & reminder tools…**. Shared logic is in `domain/PowerLists.kt` and
`web/src/domain/powerLists.ts`, with the same test cases on both sides.

| # | Feature | Android | Web |
|---|---|---|---|
| 14 | **Smart folders:** saved rules (tags incl. sub-tags, words, has a reminder, open items, images, pinned, checklists, color, changed in 7/30 days) that fill themselves | Organise → Smart folders | same |
| 15 | **Kanban view:** checklist notes in To do, Doing, Done by progress; drag a card (or use its menu) and the items are ticked to match | long-press drag, or ⋮ | drag, or the Move menu |
| 16 | **Note colors by rule:** a word ("urgent"), an @person or a tag colors notes left in the default color; a hand-picked color wins | yes | yes |
| 17 | **Sub-checklists:** indent up to 3 levels; ticking a parent ticks its children, the last child ticks the parent, unticking a child unticks its parents | yes | yes (Tab / Shift+Tab too) |
| 18 | **Voice to checklist:** "milk, eggs and bread" becomes three items | Android voice typing | Web Speech API where the browser has it, else type or dictate |
| 19 | **Screenshot inbox:** new screenshots offered as notes, with their text read (ML Kit) | yes (asks for photo access when turned on) | **phone only**: browsers can't watch a screenshots folder |
| 20 | **Quick add from a notification:** a pinned notification with a reply box that adds items to a chosen list | yes | **phone only** |
| 21 | **Email to notes through a Gmail label:** each email with the label (default "MyKeep") becomes a note with a link back; checked again on every start after the first import; never imported twice | yes | yes |
| 22 | **Price and quantity:** items like "2 x Milk @ 1.20", "Eggs ₹60" or "Bread x3 - $2.50" show a running total, in-cart and still-to-buy | yes | yes |
| 23 | **Shopping mode:** big tap targets, the screen stays on, ticked items hide | keeps the screen on | Screen Wake Lock API |
| 24 | **Packing list templates:** days, weather and plans (work, beach, hiking, baby, formal, flying) fill a sectioned starter list | yes | yes |
| 25 | **Nag mode:** a reminder repeats every 10 minutes until marked done ("Done, stop reminding" on the notification) | alarm, works with the app closed | only while a MyKeep tab is open |
| 26 | **Time-blocking:** drag a note onto a day (or tap its calendar button), pick a time and length, and it goes on Google Calendar | writes the event directly when Calendar permission is granted, otherwise opens Calendar filled in | opens Google Calendar's new-event page filled in (no API needed) |
| 27 | **Week view:** this week's reminders, meeting notes and checklist items with a date ("pay rent friday"), Monday to Sunday, with previous/next week | yes | yes |
| 28 | **Trash auto-empty with a heads-up:** Never / 7 / 30 (default) / 60 days; a heads-up the day before, and nothing is deleted until a day after it | notification + message | message |
| 29 | **Storage cleanup:** biggest images, sketches and recordings; compress photos to 1600 px, or remove | yes | yes |
| 30 | **Export everything to PDF:** all notes or one tag (locked and sensitive notes left out); a single note from the note tools | share sheet | download |
| 31 | **Read-only share link:** the note becomes a Google Doc in your Drive that anyone with the link can read; it is updated after each edit; "Stop sharing the link" turns it off | yes | yes |
| 32 | **Telegram and Signal:** the same clean list text (⬜/✅) as the WhatsApp sharing | Telegram/Signal app, else Telegram web or share sheet | Telegram share page; Signal via the share sheet on phones, or copied for Signal Desktop |

Notes:
- Smart folders, color rules, nag mode, trash settings, the quick-add list, the screenshot inbox and
  the Gmail label are settings of each device (like saved searches), not synced note data.
- Android's trash had no automatic emptying before; the web's silent 7-day emptying is replaced by
  this rule on both apps. Android dates a trashed note by its last change.
- Google APIs: the Gmail label import uses the Gmail API (gmail.readonly scope, already used by
  Android's Gmail capture); read-only links use the Drive API (drive.file scope, already used by
  "Send to Google Docs"). Both must be enabled in Cloud project mykeep-518207:
  https://console.cloud.google.com/apis/library/gmail.googleapis.com?project=mykeep-518207 and
  https://console.cloud.google.com/apis/library/drive.googleapis.com?project=mykeep-518207 .
  The web client also needs the gmail.readonly scope on its OAuth consent screen
  (https://console.cloud.google.com/auth/scopes?project=mykeep-518207).

## Editing, privacy and reliability (items 33–50, phone and web)

Requested by DD on 2026-12-19 ("build out all 50 features"). Status: **built in 1.19.0**. Shared logic is in
`app/.../domain/EditingTools.kt`, `Reliability.kt`, `Integrations.kt` and `web/src/domain/editing.ts`,
`reliability.ts`, `integrations.ts`, with the same test cases on both sides. On Android the note tools are
under note ⋮ › **Editing tools…** and the rest under drawer › **Recent notes**, **Find & replace, activity,
privacy** and **Good morning & today's agenda** (one "Notes tools" page with tabs; "Tools" on the rail). On
the web they are in the note ⋮ menu, the format bar, Settings, and the Recent, Find & replace and Activity pages.

| # | Feature | Android | Web |
|---|---|---|---|
| 33 | **Find and replace** in a note (title, text and list items; match case, whole word; Replace / Replace all, one undo step) and **across all notes** (locked and trashed notes left alone; Undo) | yes | yes (Ctrl+F / Ctrl+H in a note) |
| 34 | **Tables:** insert or edit a Markdown table in a grid editor; shown as a real table in READ mode | format bar › Table, ⋮ › Editing tools › Edit table | format bar, or the edit button on a table |
| 35 | **Word count, characters and reading time** under every note | yes | yes |
| 36 | **Spell check and auto-capitalise** toggles, both on by default | keyboard suggestions and sentence caps | browser spellcheck and sentence caps |
| 37 | **Code blocks** with a language label and a copy button | yes | yes |
| 38 | **Recent notes:** the last 10 opened or changed | yes | yes |
| 39 | **Pin within a tag:** a note pinned in one tag shows first only in that tag | ⋮ › Editing tools › Pin in “tag” | ⋮ › Pin in “tag”, bulk pin, `f` key |
| 40 | **Note outline:** the note's headings; tap one to jump there | yes | yes |
| 41 | **Auto-lock timer:** the vault and open password notes relock after 1, 2, 5 (default), 15 or 30 minutes idle, or never | counts time in the background too | counts while the tab is open |
| 42 | **Hide note previews:** cards show only titles, for using MyKeep in public | yes | yes |
| 43 | **Activity log:** the device that last changed each note, with its sync state | yes | yes |
| 44 | **"Good morning" briefing:** reads today's reminders and today's open daily-checklist items aloud | "Hey Google, good morning briefing in MyKeep" (App Actions), a launcher shortcut, or add that shortcut to a Google Assistant morning routine | button and installed-app shortcut; **Assistant routines are phone only** |
| 45 | **Export to Google Sheets:** a list (item, quantity, unit, price, line total, done, and a total row) becomes a Google Sheet; also Share / Download as CSV | yes | yes |
| 46 | **Share target on the web:** share photos, recordings and text from other apps into the installed web app | n/a (Android already has Share › MyKeep) | **web only** (installed web app on Android/ChromeOS) |
| 47 | **Calendar agenda note:** today's events as a note with room to write under each; opening it again adds new events | phone calendars (Calendar permission) | Google Calendar API (see below) |
| 48 | **Conflict view:** when a note was changed on two devices between syncs, both versions are kept and shown side by side: Keep this, Use other, Keep both, or Merge | yes | yes |
| 49 | **Sync state per note:** synced, waiting, failed or sync off, on each card and in the note | yes | yes |
| 50 | **Weekly JSON backup to a Drive folder** (default "MyKeep Backups"), keeping the newest 8; Back up now | WorkManager, runs with the app closed | **only while a MyKeep tab is open** (checked at each sync) |

Notes:
- Database version 8 adds `pinnedInTags`, `lastEditedBy` and `conflictJson` to notes (no destructive
  migration); Drive sync carries the same three fields, so the two apps share tag pins, the last-edited
  device and open conflicts.
- A conflict is only raised when this device changed the note since the last sync *and* the other copy is
  newer than that sync and different; locked and password notes stay last-write-wins.
- Google Sheets export and backups use only the Drive API with the drive.file scope (Drive converts the CSV
  into a Sheet), so the Sheets API isn't needed.
- **Google APIs:** the web agenda note needs the Google Calendar API enabled in Cloud project mykeep-518207
  (https://console.cloud.google.com/apis/library/calendar-json.googleapis.com?project=mykeep-518207) and the
  `https://www.googleapis.com/auth/calendar.readonly` scope on the OAuth consent screen
  (https://console.cloud.google.com/auth/scopes?project=mykeep-518207). Drive API is already enabled for sync.

## UI polish pass on both apps

Requested by DD on 2026-12-20. Status: **built** (batches 1–8 shipped in 1.41.0–1.51.0; wide-screen
typography & reading-measure polish shipped in 1.60.0).

## Everyday productivity tools (phone and web)

Requested by DD on 2026-12-21. Status: **built in 1.61.0** on both Android and web (`ProductivityTools.kt` ↔ `web/src/domain/productivity.ts`), zero database or Drive sync schema changes.

| # | Feature | Android | Web |
|---|---|---|---|
| 1 | **Open tasks inbox:** cross-note interactive hub for every unticked checklist item and Markdown `- [ ]` task across active non-private notes, filterable by search and tag, tickable in place with Undo | built | built |
| 2 | **Inline Quick Calculator & Unit Converter:** offline parser for arithmetic, percentages (`18% of 2400`, `450 + 12%`) and unit conversions (`km/mi`, `g/oz`, `°F/°C`, volume, time, data) with one-tap inline Insert | built | built |
| 3 | **Copy formatted (rich text):** copies clean semantic HTML + plain text (`ClipData.newHtmlText` / `ClipboardItem`) for pasting formatted notes into Gmail, Docs, Word or Slack | built | built |
| 4 | **Built-in Focus / Pomodoro Timer:** `5 / 15 / 25 / 45 min` countdown bar inside the note editor with completion alert and one-tap session logging | built | built |
| 5 | **Side-by-Side Reference Note:** pin any non-private note beside the active editor (split pane on desktop/tablet, inline toggle on phone) | built | built |
| 6 | **One-Tap Text Cleanup Utilities (+ AI `text_cleanup` tool):** sort A–Z/Z–A, deduplicate lines, clean blank lines, convert bullets/numbered/tasks/plain, Sentence/Title case, and batch calculate with preview and Undo | built | built |
Timeless look, 1:1 between phone and web. Android refines through the theme (warm surface-container
ladder, themed switch, default content colour); the web through `web/src/polish.css`, loaded after
`styles.css`. The web visual tour now covers the AI screens (`web/tests/visualAi.spec.ts`).
Before/after screenshots for each batch are in `docs/ui-polish/`.
- 1.41.0: warm surfaces, dark-mode text, switches, AI composer card, card type scale, motion.
- 1.42.0: empty states (icon, title and one helpful line, word for word the same on both apps), "Private vault" title.
- 1.44.0: consistent screen headers and names on both apps (Tags, Templates, Google Drive sync); release notes can now carry hand-written notes from `docs/release-notes/<version>.md`.
- 1.48.0: dark-mode background behind every screen, sentence-case labels, note-card press motion on Android.
- 1.51.0 (batches 7–8): fixed web expired-sign-in top bar stretch, labelled sync problems on wide screens, calmer loading screen, soft-faded long card previews, and smooth Android card reordering motion.
