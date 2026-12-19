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
