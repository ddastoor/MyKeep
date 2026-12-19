# Connected apps

Everything here lives in the app under **Menu → Connected Apps**.

## Tasker, Home Assistant and other automation apps

Turn on **Allow automation apps**. MyKeep makes a secret token; every request must include it,
so other apps on the phone can't write notes on their own. Vault notes can't be changed this way.

Send a **broadcast** intent to package `com.aistudio.mykeep.vqtxnb` with one of these actions:

| Action | Extras |
| --- | --- |
| `com.mykeep.action.CREATE_NOTE` | `token` (required), `title`, `text`, `items`, `checklist` (true/false), `tags`, `color`, `pinned` |
| `com.mykeep.action.APPEND_TO_NOTE` | `token` (required), `note_title` or `note_id`, `text`, `items`, `create_if_missing` (default true) |

- `items` and `tags` take several entries separated by `;`, `|` or new lines (commas are kept, so
  `Milk, 2%` is one item). Tags can be nested: `Home/Kitchen`.
- `APPEND_TO_NOTE` adds `items` as new checklist rows on a checklist, or as lines on a text note.
  It matches `note_title` without caring about upper or lower case, and creates the note if none matches.
- `color` is one of DEFAULT, RED, ORANGE, YELLOW, GREEN, TEAL, BLUE, PURPLE, PINK, BROWN, GRAY.
- Ordered broadcasts get a result code back: 1 done (result data is the note id), 2 automation off,
  3 wrong token, 4 invalid request, 5 note not found.

**Tasker:** Action *Send Intent*, Target *Broadcast Receiver*, Package as above, extras as `name:value`.

**Home Assistant** (companion app notification command):

```yaml
action: notify.mobile_app_YOUR_PHONE
data:
  message: command_broadcast_intent
  data:
    intent_package_name: com.aistudio.mykeep.vqtxnb
    intent_action: com.mykeep.action.APPEND_TO_NOTE
    intent_extras: "token:YOUR_TOKEN,note_title:Groceries,items:Milk;Eggs"
```

## Markdown folder (Obsidian)

Choose a folder, for example your Obsidian vault. MyKeep writes one `.md` file per note with YAML
front matter (title, dates, tags, colour, pinned, reminder, location), checklists as `- [ ]`, and
pictures, drawings and voice notes copied into `attachments/`. With **Keep the folder up to date**
on, changes are exported each time you leave the app. MyKeep tracks the files it wrote in a hidden
`.mykeep-export.json` and never touches other files. Vault and trashed notes are never exported.
This is one-way: edits made in Obsidian are not read back into MyKeep.

## Places

Save the places you go (grocery store, pharmacy, gym...). When you arrive, MyKeep notifies you with
the notes that belong there, listing a checklist's unticked items:

- notes you link to that place,
- notes you link to every place of that kind ("every grocery store"),
- with **Match notes by name** on, notes whose title or tags fit the kind of place, like
  "Groceries" at any grocery store. Finished checklists are skipped.

Alerts while the app is closed need location set to **Allow all the time**. Places and per-note
location reminders are restored after the phone restarts.

## Wear OS

Install `MyKeep-Wear-vX.Y.Z.apk` from the GitHub release on the watch (for example with
`adb install` over Wi-Fi debugging). It must come from the same release as the phone app, since
both are signed with the same key. The watch shows your 30 most recent checklists (pinned first,
vault notes excluded): tick items, add items by voice, or dictate a new note. Changes made while
the phone is out of reach are sent when it's back.

## Google apps

The **Google apps** card at the top of Connected apps, and **Google apps…** in a note's ⋮ menu.
Everything uses the Google account you signed in with.

| Feature | How it works | Google Cloud API (project `mykeep-518207`) |
| --- | --- | --- |
| **Google Tasks sync** | Checklist items with a date in their text ("Call the dentist friday 3pm") become tasks, due that day, in a Google Tasks list named **MyKeep**. Ticking or renaming either side updates the other (if both changed, MyKeep wins). Tasks you add to that list in Google Tasks appear in a checklist note called **Google Tasks**. Deleting an item deletes its task; deleting a task only unlinks the item. Vault and password-protected notes are never synced. Syncs when you open or leave the app, and hourly. | Google Tasks API |
| **"Hey Google"** | "Hey Google, add milk and eggs to my grocery list in MyKeep", "create a packing list in MyKeep", "open my trip plan in MyKeep". Matches list names loosely ("grocery list" finds "Groceries") and creates the list if none matches. Vault and password-protected notes are never matched. | none |
| **Notes on calendar events** | Note ⋮ → Google apps → Attach to a calendar event. You get a notification 5 minutes before it starts that opens the note. Moved or recurring events are followed; a deleted event detaches the note. The event chip on the note opens it in Google Calendar. | none (reads the phone's calendar) |
| **@mentions** | Note ⋮ → Google apps → Mention a contact adds `@Name` and links the person (no Contacts permission needed). Typing `@Name` for someone already linked in another note links them too. Tap a person's chip, or **People in your notes** on the card, for every note about them with Call and WhatsApp buttons. | none |
| **Send to Google Docs** | Makes a formatted Doc (headings, lists, task boxes, bold, links) with an "Open this note in MyKeep" link at the top (`mykeep://note/<id>`). Sending again updates the same Doc. Vault and password-protected notes can't be sent. | Google Drive API (already on) |
| **Gmail capture** | Sharing text from Gmail to MyKeep adds a Gmail chip that finds the email again (a Gmail search for its subject or first words). Turn on **Find the exact email** to link the exact thread instead. | Gmail API (only for "Find the exact email") |

Voice commands use Android App Actions (`res/xml/shortcuts.xml`); Google only offers them for apps
installed from the Play Store. You can try them on a sideloaded APK with the *App Actions Test Tool*
plugin for Android Studio.
