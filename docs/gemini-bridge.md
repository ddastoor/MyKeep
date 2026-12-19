# Ask Gemini (the Gemini bridge)

Send some or all of your notes to your own Gemini app with a ready-made prompt, then bring Gemini's
answer back into MyKeep. Nothing is applied until you've reviewed it. MyKeep never talks to Gemini
itself: no API key, no account linking, and nothing leaves the phone except what you share.

## Use it

1. **Pick notes.** Long-press notes on Home to select them, then **⋮ → Ask Gemini**. Or open
   **Ask Gemini** from the menu to use every note in Notes (not Archive or Trash).
2. **Pick a task:** Summarize, Merge and de-duplicate, Pull out to-dos, Organize and tag, Rewrite,
   Translate, or your own instruction.
3. **Send to Gemini.** The Gemini app opens with the prompt and your notes. (Without the Gemini app,
   the share sheet opens and the text is also copied, so you can paste it anywhere.) Big selections
   are split into numbered parts: send them in order in the same Gemini chat.
4. **Bring back the answer.** In Gemini tap **Copy** under the answer and return to MyKeep (it
   notices the answer on the clipboard), or **Share** the answer to MyKeep, or tap
   **Paste Gemini's answer** on the Ask Gemini screen.
5. **Review.** You see every change: new notes, before/after for edited notes, tags to add and
   notes to archive. Untick what you don't want and tap **Apply**.
6. **Undo.** The snackbar's **Undo** reverts the whole batch. Each edited note also gets a
   "Before Gemini" entry in its version history, so you can roll back a single note later.

## Private notes

Locked (vault) and sensitive notes are left out by default. Turn on **Include private notes** to
send them: MyKeep asks first ("Their text will leave this device"), then asks for each sensitive
note's own password (and the vault PIN for locked notes). A note you skip stays on the device.
Sensitive notes opened for this close again as soon as the message is built. Gemini's changes to a
private note are only applied after you unlock that note on the review screen.

## What is sent

Title, text, checklist items, tags, pinned/archived state, last edit date, image and drawing
captions and voice-note transcripts. Images, audio, locations and reminders are never sent. Each
note is tagged with a short id (the first 8 characters of its MyKeep id) so the answer can be
matched back to the right note.

## The answer format

The prompt asks Gemini for one fenced block of JSON:

````
```mykeep
{"mykeep": 1, "summary": "…",
 "update": [{"id": "3f2a9c1b", "title": "…", "body": "…", "items": [{"text": "…", "done": false}], "addTags": ["Work/Q4"]}],
 "create": [{"title": "…", "body": "…", "items": […], "tags": ["…"]}],
 "archive": ["3f2a9c1b"]}
```
````

If Gemini's answer can't be read, ask it to "repeat the mykeep block as valid JSON".
