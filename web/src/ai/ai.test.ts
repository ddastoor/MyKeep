import { afterEach, describe, expect, it } from 'vitest'
import { newChecklistItem, newNote, sortedChecklist, uuid, type Attachment, type Note, type NoteTemplate, type NoteVersion, type Tag } from '../model'
import { fetchEffort, staticEffort, effectiveEffort } from './effort'
import { chatModels, fallbackModels, isOutOfCredits, resetBackupKeyForTests, resetBusyForTests, setRetryBaseForTests } from './providers'
import { anthropicRequest, callModel, explainError, geminiReply, geminiRequest, openaiReply, openaiRequest, REQUEST_TIMEOUT_MS, setFetchForTests, setRequestTimeoutForTests, testKey, type AiMessage } from './providers'
import { TOOLS, emptyEffects, type Approval, organizeOverview, parseLocalTime, phoneNumbers, runTool, searchNotes, undoEffects, type NotesPort } from './tools'
import { EMPTY_REPLY, MAX_ROUNDS, PROMPT_LIBRARY, STEPS_RAN_OUT, WRAP_UP, runTurn, speakable, systemPrompt } from './agent'
import { ACTION_GROUPS, ACTIONS, actionPresets, byUse, contextGroups, notePresetUse, searchPresets } from './actions'
import type { SavedSearch } from '../domain/timeSavers'
import { applyFilters, applySuggestion, buildContext, candidates, digestDue, gather, lastSunday, parseWorkflowResult } from './workflows'
import { PRESET_GROUPS, PRESETS, buildPresetPrompt, googleCalendarUrl, mailtoUrl, noteForPrompt, parsePresetResult, presetById } from './presets'
import * as vault from './keyVault'

function fakePort(notes: Note[], tags: Tag[] = []): NotesPort & { notesList: Note[]; tagList: Tag[]; snapshots: string[]; versionList: Record<string, NoteVersion[]>; templateList: NoteTemplate[]; searchList: SavedSearch[]; settingList: Record<string, string>; sharedList: { noteId: string; sharedWith: string; isOwner: boolean }[] } {
  const p = {
    notesList: notes, tagList: tags, snapshots: [] as string[],
    notes: () => p.notesList,
    tags: () => p.tagList,
    tagPath: (id: string) => {
      const parts: string[] = []
      let t = p.tagList.find((x) => x.id === id)
      while (t) { parts.unshift(t.name); t = t.parentId ? p.tagList.find((x) => x.id === t!.parentId) : undefined }
      return parts.join(' › ')
    },
    create: async (partial: Partial<Note>) => { const n = newNote(partial); p.notesList = [...p.notesList, n]; return n },
    save: async (note: Note) => { p.notesList = p.notesList.map((n) => (n.id === note.id ? structuredClone(note) : n)) },
    ensureTag: async (path: string) => {
      let parent = null as Tag | null
      for (const name of path.split('/').map((s) => s.trim()).filter(Boolean)) {
        let t = p.tagList.find((x) => x.name.toLowerCase() === name.toLowerCase() && x.parentId === (parent?.id ?? null))
        if (!t) { t = { id: uuid(), name, parentId: parent?.id ?? null, colorHex: 0, createdAt: 0 }; p.tagList = [...p.tagList, t] }
        parent = t
      }
      return parent
    },
    snapshot: async (note: Note, label: string) => { p.snapshots.push(`${note.id}:${label}`) },
    merge: async (primaryId: string, otherIds: string[]) => {
      const others = p.notesList.filter((n) => otherIds.includes(n.id))
      p.notesList = p.notesList.map((n) => n.id === primaryId ? { ...n, body: [n.body, ...others.map((o) => o.body)].join('\n\n') } : otherIds.includes(n.id) ? { ...n, isTrashed: true } : n)
    },
    copyAttachments: async (list: Attachment[]) => list.map((a) => ({ ...a, id: uuid() })),
    versionList: {} as Record<string, NoteVersion[]>,
    deleteForever: async (ids: string[]) => { p.notesList = p.notesList.filter((n) => !ids.includes(n.id)) },
    updateTag: async (id: string, patch: { name?: string; parentId?: string | null }) => { p.tagList = p.tagList.map((t) => (t.id === id ? { ...t, ...patch } : t)) },
    deleteTag: async (id: string) => {
      const t = p.tagList.find((x) => x.id === id)
      p.tagList = p.tagList.filter((x) => x.id !== id).map((x) => (x.parentId === id ? { ...x, parentId: t?.parentId ?? null } : x))
      p.notesList = p.notesList.map((n) => ({ ...n, tagIds: n.tagIds.filter((x) => x !== id) }))
    },
    versions: async (noteId: string) => p.versionList[noteId] ?? [],
    templateList: [] as NoteTemplate[],
    templates: () => p.templateList,
    saveTemplate: async (t: NoteTemplate) => { p.templateList = [...p.templateList, t] },
    deleteTemplate: async (id: string) => { p.templateList = p.templateList.filter((t) => t.id !== id) },
    togglePinInTag: async (noteId: string, tagId: string) => {
      p.notesList = p.notesList.map((n) => (n.id === noteId ? { ...n, pinnedInTags: (n.pinnedInTags ?? []).includes(tagId) ? n.pinnedInTags.filter((x) => x !== tagId) : [...(n.pinnedInTags ?? []), tagId] } : n))
    },
    setWhenDone: async (id: string, choice: string, expiresAt: number | null) => {
      p.notesList = p.notesList.map((n) => (n.id === id ? { ...n, whenDone: choice === 'KEEP' ? null : choice, expiresAt } : n))
    },
    markDone: async (id: string) => {
      p.notesList = p.notesList.map((n) => (n.id === id ? { ...n, doneAt: 1, ...(n.whenDone === 'ARCHIVE' ? { isArchived: true } : {}) } : n))
    },
    restoreWhenDone: async (b: Note) => {
      p.notesList = p.notesList.map((n) => (n.id === b.id ? { ...n, whenDone: b.whenDone, expiresAt: b.expiresAt, doneAt: b.doneAt, destructAt: b.destructAt } : n))
    },
    settingList: { theme: 'system', layout: 'grid', hide_previews: 'off' } as Record<string, string>,
    settings: () => p.settingList,
    setSetting: async (name: string, value: string) => { p.settingList = { ...p.settingList, [name]: value } },
    syncNow: async () => 'Synced with Google Drive',
    sharedList: [] as { noteId: string; sharedWith: string; isOwner: boolean }[],
    sharedLists: () => p.sharedList,
    stopSharing: async (id: string) => { p.sharedList = p.sharedList.filter((l) => l.noteId !== id) },
    syncShared: async () => 'Synced shared lists',
    searchList: [] as SavedSearch[],
    savedSearches: () => p.searchList,
    setSavedSearches: async (list: SavedSearch[]) => { p.searchList = list },
    journal: async () => { const n = newNote({ title: 'Journal' }); p.notesList = [...p.notesList, n]; return { id: n.id, created: true } },
    dailyNote: async () => {
      const d = p.notesList.find((n) => n.title === 'Today')
      if (d) return { id: d.id, created: false }
      const n = newNote({ title: 'Today', noteType: 'CHECKLIST' }); p.notesList = [...p.notesList, n]; return { id: n.id, created: true }
    },
  }
  return p
}

const call = (name: string, args: Record<string, unknown>) => ({ id: 'c1', name, args })

describe('AI tools', () => {
  it('search finds notes by words, title first, and never shows locked notes', () => {
    const port = fakePort([
      newNote({ id: 'a', title: 'Trip to Goa', body: 'Beach, sunscreen, flights on Friday' }),
      newNote({ id: 'b', title: 'Groceries', body: 'Milk and bread for the trip' }),
      newNote({ id: 'c', title: 'Secret trip plans', body: 'trip', isLocked: true }),
      newNote({ id: 'd', title: 'Old trip', body: 'trip', isArchived: true }),
    ])
    const r = searchNotes(port, { query: 'trip' })
    expect(r.notes.map((n) => n.id)).toEqual(['a', 'b'])
    expect(r.locked_notes_not_searched).toBe(1)
    expect(JSON.stringify(r)).not.toContain('Secret')
    expect(searchNotes(port, { query: 'trip', where: 'archive' }).notes.map((n) => n.id)).toEqual(['d'])
    expect(searchNotes(port, {}).count).toBe(2)
  })

  it('search filters by tag including sub-tags', () => {
    const work: Tag = { id: 't1', name: 'Work', parentId: null, colorHex: 0, createdAt: 0 }
    const proj: Tag = { id: 't2', name: 'Projects', parentId: 't1', colorHex: 0, createdAt: 0 }
    const port = fakePort([newNote({ id: 'a', title: 'Q4 plan', tagIds: ['t2'] }), newNote({ id: 'b', title: 'Recipe' })], [work, proj])
    expect(searchNotes(port, { tag: 'work' }).notes.map((n) => n.id)).toEqual(['a'])
  })

  it('creates a checklist with tags and a reminder, and undo trashes it', async () => {
    const port = fakePort([])
    const fx = emptyEffects()
    const r = await runTool(call('create_note', { title: 'Packing', items: ['Towel', 'Hat'], tags: ['Travel/Beach'], reminder: '2027-01-02T08:30' }), port, fx) as { created: { id: string } }
    const n = port.notesList[0]
    expect(n.noteType).toBe('CHECKLIST')
    expect(n.checklist.map((c) => c.text)).toEqual(['Towel', 'Hat'])
    expect(port.tagPath(n.tagIds[0])).toBe('Travel › Beach')
    expect(new Date(n.reminderTimeMillis!).getHours()).toBe(8)
    expect(r.created.id).toBe(n.id)
    expect(fx.actions[0]).toContain('Packing')
    await undoEffects(fx, port)
    expect(port.notesList[0].isTrashed).toBe(true)
  })

  it('updates a note, ticks items, and undo restores it', async () => {
    const n = newNote({ id: 'x', title: 'Shop', noteType: 'CHECKLIST', checklist: [newChecklistItem('Milk', { sortOrder: 0 }), newChecklistItem('Eggs', { sortOrder: 1 })] })
    const port = fakePort([n])
    const fx = emptyEffects()
    await runTool(call('update_note', { id: 'x', add_items: ['Bread'], check_items: ['milk'] }), port, fx)
    const after = port.notesList[0]
    expect(after.checklist.map((c) => [c.text, c.isChecked])).toEqual([['Milk', true], ['Eggs', false], ['Bread', false]])
    expect(port.snapshots).toEqual(['x:Before AI'])
    await undoEffects(fx, port)
    expect(port.notesList[0].checklist.map((c) => c.text)).toEqual(['Milk', 'Eggs'])
  })

  it('refuses to read or change locked notes', async () => {
    const port = fakePort([newNote({ id: 'p', title: 'Bank', body: 'PIN 1234', isLocked: true })])
    const fx = emptyEffects()
    const r = await runTool(call('get_note', { id: 'p' }), port, fx) as { error: string }
    expect(r.error).toMatch(/locked/)
    expect(JSON.stringify(r)).not.toContain('1234')
    await runTool(call('organize_notes', { ids: ['p'], action: 'trash' }), port, fx)
    expect(port.notesList[0].isTrashed).toBe(false)
  })

  it('tags, reminds and organises several notes', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'A' }), newNote({ id: 'b', title: 'B' })])
    const fx = emptyEffects()
    await runTool(call('tag_notes', { ids: ['a', 'b'], add: ['Cooking'] }), port, fx)
    await runTool(call('set_reminder', { ids: ['a'], at: '2027-03-04' }), port, fx)
    await runTool(call('organize_notes', { ids: ['b'], action: 'archive' }), port, fx)
    expect(port.notesList.every((n) => n.tagIds.length === 1)).toBe(true)
    expect(new Date(port.notesList[0].reminderTimeMillis!).getHours()).toBe(9)
    expect(port.notesList[1].isArchived).toBe(true)
    await undoEffects(fx, port)
    expect(port.notesList.map((n) => [n.tagIds.length, n.reminderTimeMillis, n.isArchived])).toEqual([[0, null, false], [0, null, false]])
  })

  it('parses local times', () => {
    const t = parseLocalTime('2027-05-06T14:05')!
    expect([new Date(t).getDate(), new Date(t).getHours(), new Date(t).getMinutes()]).toEqual([6, 14, 5])
    expect(parseLocalTime('nonsense')).toBeNull()
  })

  it('every tool has a description and an object schema', () => {
    for (const t of TOOLS) { expect(t.description.length).toBeGreaterThan(10); expect(t.parameters.type).toBe('object') }
  })
})

describe('AI providers', () => {
  const convo: AiMessage[] = [
    { role: 'user', text: 'Find Goa', images: [{ mimeType: 'image/png', base64: 'AAA' }] },
    { role: 'model', text: '', toolCalls: [{ id: 'call_1', name: 'search_notes', args: { query: 'Goa' } }] },
    { role: 'tool', results: [{ id: 'call_1', name: 'search_notes', result: { count: 0 } }] },
  ]
  it('builds Gemini requests with function declarations and responses', () => {
    const body = geminiRequest('sys', convo, TOOLS, false) as any
    expect(body.systemInstruction.parts[0].text).toBe('sys')
    expect(body.contents[0].parts[0].inlineData.mimeType).toBe('image/png')
    expect(body.contents[1].parts[0].functionCall.name).toBe('search_notes')
    expect(body.contents[2].parts[0].functionResponse.response.result.count).toBe(0)
    expect(body.tools[0].functionDeclarations[0].parameters.type).toBe('OBJECT')
  })
  it('echoes Gemini parts back unchanged (thought signatures)', () => {
    const r = geminiReply({ candidates: [{ content: { parts: [{ functionCall: { name: 'get_note', args: { id: 'a' } }, thoughtSignature: 'sig' }] } }] })
    expect(r.toolCalls[0].name).toBe('get_note')
    const body = geminiRequest('s', [{ role: 'model', text: '', toolCalls: r.toolCalls, raw: r.raw, provider: 'gemini' }], [], false) as any
    expect(body.contents[0].parts[0].thoughtSignature).toBe('sig')
  })
  it('builds OpenAI and Claude requests', () => {
    const o = openaiRequest('m', 'sys', convo, TOOLS, false) as any
    expect(o.messages[0]).toEqual({ role: 'system', content: 'sys' })
    expect(o.messages[2].tool_calls[0].function.arguments).toBe('{"query":"Goa"}')
    expect(o.messages[3]).toMatchObject({ role: 'tool', tool_call_id: 'call_1' })
    expect(openaiReply({ choices: [{ message: { content: null, tool_calls: [{ id: 'x', function: { name: 'list_tags', arguments: '{}' } }] } }] }).toolCalls[0].name).toBe('list_tags')
    const a = anthropicRequest('claude-opus-5-5', 'sys', convo, TOOLS, false, 'low') as any
    expect(a.messages.map((m: any) => m.role)).toEqual(['user', 'assistant', 'user'])
    expect(a.messages[2].content[0]).toMatchObject({ type: 'tool_result', tool_use_id: 'call_1' })
    expect(a.output_config).toEqual({ effort: 'low' })
    expect(a.tools[0].input_schema.type).toBe('object')
  })
  it('explains errors in plain words', () => {
    expect(explainError('gemini', 429, '{}')).toMatch(/rate limit/)
    expect(explainError('openai', 401, '{}')).toMatch(/refused the key/)
  })
})

describe('Model list', () => {
  it('keeps the chat models a key can use, aliases first then newest', () => {
    expect(chatModels('openai', [{ id: 'gpt-4o' }, { id: 'whisper-1' }, { id: 'gpt-4o-realtime-preview' }, { id: 'text-embedding-3-small' }, { id: 'o3' }, { id: 'gpt-6-luna' }, { id: 'dall-e-3' }]))
      .toEqual(['o3', 'gpt-6-luna', 'gpt-4o'])
    expect(chatModels('anthropic', [{ id: 'claude-haiku-5-5' }, { id: 'claude-opus-5-5' }])).toEqual(['claude-opus-5-5', 'claude-haiku-5-5'])
    expect(chatModels('gemini', [
      { name: 'models/gemini-2.5-flash', supportedGenerationMethods: ['generateContent'] },
      { name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] },
      { name: 'models/gemini-embedding-001', supportedGenerationMethods: ['embedContent'] },
      { name: 'models/gemini-2.5-flash-image', supportedGenerationMethods: ['generateContent'] },
    ])).toEqual(['gemini-flash-latest', 'gemini-2.5-flash'])
  })
})

describe('Busy models', () => {
  afterEach(() => { setFetchForTests((...a) => fetch(...a)); resetBusyForTests(); setRetryBaseForTests(2000) })
  const ok = (text: string) => new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text }] } }] }), { status: 200 })
  it('lists fallbacks without the chosen model, and Claude only steps down', () => {
    expect(fallbackModels('gemini', 'gemini-flash-latest')).toEqual(['gemini-2.5-flash', 'gemini-flash-lite-latest', 'gemini-2.5-flash-lite'])
    expect(fallbackModels('gemini', 'gemini-2.5-flash')).not.toContain('gemini-2.5-flash')
    expect(fallbackModels('anthropic', 'claude-sonnet-5-5')).toEqual(['claude-haiku-5-5'])
    expect(fallbackModels('anthropic', 'claude-haiku-5-5')).toEqual([])
  })
  it('retries a busy Gemini, then answers with the next model and says which', async () => {
    setRetryBaseForTests(1)
    const urls: string[] = []
    setFetchForTests((async (url: string) => {
      urls.push(url)
      return url.includes('gemini-flash-latest') ? new Response('{"error":{"message":"overloaded"}}', { status: 503 }) : ok('hi')
    }) as typeof fetch)
    const r = await callModel({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'k', effort: 'high' }, 's', [{ role: 'user', text: 'q' }])
    expect(r).toMatchObject({ text: 'hi', model: 'gemini-2.5-flash' })
    expect(urls.filter((u) => u.includes('gemini-flash-latest'))).toHaveLength(4)
    // Still busy a moment later: straight to the fallback.
    urls.length = 0
    await callModel({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'k' }, 's', [{ role: 'user', text: 'q' }])
    expect(urls).toHaveLength(1)
    expect(urls[0]).toContain('gemini-2.5-flash')
  })
  it('says which models it tried when all are busy', async () => {
    setRetryBaseForTests(1)
    setFetchForTests((async () => new Response('{}', { status: 503 })) as unknown as typeof fetch)
    await expect(callModel({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'k' }, 's', [{ role: 'user', text: 'q' }]))
      .rejects.toThrow(/Also tried gemini-2.5-flash, gemini-flash-lite-latest, gemini-2.5-flash-lite/)
  })
  it("swaps another model's thought signatures when the turn moves to a fallback", () => {
    const msg: AiMessage = { role: 'model', text: '', toolCalls: [], provider: 'gemini', model: 'gemini-flash-latest', raw: { parts: [{ functionCall: { name: 'x', args: {} }, thoughtSignature: 'sig' }, { text: 't', thoughtSignature: 'sig2' }] } }
    const to3 = geminiRequest('s', [msg], [], false, undefined, 'gemini-flash-lite-latest') as any
    expect(to3.contents[0].parts[0].thoughtSignature).toBe('skip_thought_signature_validator')
    expect(to3.contents[0].parts[1].thoughtSignature).toBeUndefined()
    const to25 = geminiRequest('s', [msg], [], false, undefined, 'gemini-2.5-flash') as any
    expect(to25.contents[0].parts[0].thoughtSignature).toBeUndefined()
    const same = geminiRequest('s', [msg], [], false, undefined, 'gemini-flash-latest') as any
    expect(same.contents[0].parts[0].thoughtSignature).toBe('sig')
  })
})

describe('Backup key', () => {
  afterEach(() => { setFetchForTests((...a) => fetch(...a)); resetBusyForTests(); resetBackupKeyForTests() })
  const ok = (text: string) => new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text }] } }] }), { status: 200 })
  const quota = () => new Response(JSON.stringify({ error: { code: 429, status: 'RESOURCE_EXHAUSTED', message: 'You exceeded your current quota, please check your plan and billing details.' } }), { status: 429 })
  it('tells running out of credits apart from a busy server', () => {
    expect(isOutOfCredits(429, '{"error":{"status":"RESOURCE_EXHAUSTED","message":"You exceeded your current quota"}}')).toBe(true)
    expect(isOutOfCredits(400, '{"error":{"message":"Your credit balance is too low"}}')).toBe(true)
    expect(isOutOfCredits(402, '')).toBe(true)
    expect(isOutOfCredits(503, '{"error":{"message":"The model is overloaded"}}')).toBe(false)
    expect(isOutOfCredits(400, '{"error":{"message":"Invalid JSON"}}')).toBe(false)
  })
  it('switches to the backup key at once when the main key is out of quota, and stays on it', async () => {
    const keys: string[] = []
    setFetchForTests((async (_url: string, init: RequestInit) => {
      const k = (init.headers as Record<string, string>)['x-goog-api-key']
      keys.push(k)
      return k === 'PAID' ? quota() : ok('free answer')
    }) as typeof fetch)
    const cfg = { provider: 'gemini' as const, model: 'gemini-flash-latest', apiKey: 'PAID', backupKey: 'FREE' }
    const r = await callModel(cfg, 's', [{ role: 'user', text: 'q' }])
    expect(r).toMatchObject({ text: 'free answer', usedBackupKey: true, model: 'gemini-flash-latest' })
    expect(keys).toEqual(['PAID', 'FREE'])
    keys.length = 0
    await callModel(cfg, 's', [{ role: 'user', text: 'q' }])
    expect(keys).toEqual(['FREE'])
  })
  it('without a backup key, a quota error is reported as before', async () => {
    setFetchForTests((async () => quota()) as unknown as typeof fetch)
    setRetryBaseForTests(1)
    try {
      await expect(callModel({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'PAID' }, 's', [{ role: 'user', text: 'q' }])).rejects.toThrow(/quota/)
    } finally { setRetryBaseForTests(2000) }
  })
})

describe('Thinking effort', () => {
  afterEach(() => { setFetchForTests((...a) => fetch(...a)); resetBusyForTests() })
  it('offers the levels each model takes', () => {
    expect(staticEffort('gemini', 'gemini-flash-latest')?.options.map((o) => o.value)).toEqual(['low', 'medium', 'high'])
    expect(staticEffort('gemini', 'gemini-3.6-flash')?.options.map((o) => o.value)).toEqual(['minimal', 'low', 'medium', 'high'])
    expect(staticEffort('gemini', 'gemini-pro-latest')?.options.map((o) => o.value)).toEqual(['low', 'high'])
    expect(staticEffort('gemini', 'gemini-flash-lite-latest')?.default).toBe('minimal')
    expect(staticEffort('gemini', 'gemini-2.5-flash')).toMatchObject({ kind: 'budget', default: '1024' })
    expect(staticEffort('gemini', 'gemini-2.5-pro')?.options.some((o) => o.value === '0')).toBe(false)
    expect(staticEffort('gemini', 'gemini-2.0-flash')).toBeNull()
    expect(staticEffort('openai', 'gpt-6.3-astra')?.options.map((o) => o.value)).toContain('max')
    expect(staticEffort('openai', 'gpt-4o')).toBeNull()
    expect(staticEffort('anthropic', 'claude-opus-5-5')?.options.map((o) => o.value)).toEqual(['low', 'medium', 'high', 'xhigh', 'max'])
    expect(staticEffort('anthropic', 'claude-haiku-4-5')).toBeNull()
    expect(effectiveEffort(staticEffort('anthropic', 'claude-opus-5-5'), 'high')).toBe('high')
    expect(effectiveEffort(staticEffort('anthropic', 'claude-opus-5-5'), 'bogus')).toBe('low')
  })
  it("reads Claude's effort levels and Gemini's thinking flag from the models API", async () => {
    setFetchForTests((async (url: string) => {
      if (url.includes('anthropic')) return new Response(JSON.stringify({ capabilities: { effort: { supported: true, low: { supported: true }, medium: { supported: true }, high: { supported: true }, xhigh: { supported: false }, max: { supported: true } } } }), { status: 200 })
      return new Response(JSON.stringify({ name: 'models/gemini-x', thinking: false }), { status: 200 })
    }) as typeof fetch)
    expect((await fetchEffort('anthropic', 'k', 'claude-new-9'))?.options.map((o) => o.value)).toEqual(['low', 'medium', 'high', 'max'])
    expect(await fetchEffort('gemini', 'k', 'gemini-flash-latest')).toBeNull()
  })
  it('sends the chosen effort in each provider\'s own field', async () => {
    const bodies: any[] = []
    setFetchForTests((async (url: string, init: RequestInit) => {
      bodies.push(JSON.parse(String(init.body)))
      if (url.includes('openai')) return new Response(JSON.stringify({ choices: [{ message: { content: 'ok' } }] }), { status: 200 })
      if (url.includes('anthropic')) return new Response(JSON.stringify({ content: [{ type: 'text', text: 'ok' }] }), { status: 200 })
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: 'ok' }] } }] }), { status: 200 })
    }) as typeof fetch)
    const hi = [{ role: 'user' as const, text: 'hi' }]
    await callModel({ provider: 'gemini', model: 'gemini-2.5-flash', apiKey: 'k', effort: '8192' }, 's', hi)
    await callModel({ provider: 'gemini', model: 'gemini-3.6-flash', apiKey: 'k', effort: 'high' }, 's', hi)
    await callModel({ provider: 'openai', model: 'gpt-6-luna', apiKey: 'k', effort: 'xhigh' }, 's', hi)
    await callModel({ provider: 'openai', model: 'gpt-4o', apiKey: 'k' }, 's', hi)
    await callModel({ provider: 'anthropic', model: 'claude-opus-5-5', apiKey: 'k', effort: 'max' }, 's', hi)
    expect(bodies[0].generationConfig.thinkingConfig).toEqual({ thinkingBudget: 8192 })
    expect(bodies[1].generationConfig.thinkingConfig).toEqual({ thinkingLevel: 'high' })
    expect(bodies[2].reasoning_effort).toBe('xhigh')
    expect(bodies[3].reasoning_effort).toBeUndefined()
    expect(bodies[4].output_config).toEqual({ effort: 'max' })
  })
})

describe('AI assistant loop', () => {
  afterEach(() => { setFetchForTests((...a) => fetch(...a)); resetBusyForTests() })
  it('runs tool calls until the model answers, and records effects', async () => {
    const port = fakePort([newNote({ id: 'n1', title: 'Wifi', body: 'Password is hunter2' })])
    const bodies: any[] = []
    const replies = [
      { candidates: [{ content: { parts: [{ functionCall: { name: 'search_notes', args: { query: 'wifi' } } }] } }] },
      { candidates: [{ content: { parts: [{ functionCall: { name: 'show_notes', args: { ids: ['n1'] } } }] } }] },
      { candidates: [{ content: { parts: [{ text: 'It is hunter2.' }] } }] },
    ]
    setFetchForTests((async (_url: string, init: RequestInit) => {
      bodies.push(JSON.parse(String(init.body)))
      return new Response(JSON.stringify(replies.shift()), { status: 200 })
    }) as typeof fetch)
    const r = await runTurn({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'k' }, [], 'wifi password?', port)
    expect(r.reply).toBe('It is hunter2.')
    expect(r.effects.sources).toEqual(['n1'])
    expect(bodies).toHaveLength(3)
    expect(JSON.stringify(bodies[1])).toContain('hunter2')
    expect(r.messages[0]).toMatchObject({ role: 'user', text: 'wifi password?' })
  })
  const gemini = { provider: 'gemini' as const, model: 'gemini-flash-latest', apiKey: 'k' }
  const toolCall = { candidates: [{ content: { parts: [{ functionCall: { name: 'search_notes', args: { query: 'x' } } }] } }] }
  const say = (text: string) => ({ candidates: [{ content: { parts: [{ text }] } }] })
  it('answers from what it found when the tool steps run out', async () => {
    let calls = 0
    const bodies: any[] = []
    setFetchForTests((async (_url: string, init: RequestInit) => {
      calls++
      const parsed = JSON.parse(String(init.body))
      bodies.push(parsed)
      const wrap = JSON.stringify(parsed.systemInstruction).includes(WRAP_UP)
      return new Response(JSON.stringify(wrap ? say('A partial answer.') : toolCall), { status: 200 })
    }) as typeof fetch)
    const r = await runTurn(gemini, [], 'go', fakePort([]))
    expect(calls).toBe(MAX_ROUNDS)
    expect(r.reply).toBe('A partial answer.')
    expect(r.incomplete).toBeUndefined()
    // Earlier rounds allow tool calls; the final wrap-up round hard-blocks tools via Gemini toolConfig NONE.
    expect(bodies[0].toolConfig).toBeUndefined()
    expect(bodies.at(-1).toolConfig).toEqual({ functionCallingConfig: { mode: 'NONE' } })
  })
  it('enforces API-level tool blocking on wrap-up for Gemini, OpenAI, and Anthropic while preserving tool history', () => {
    const msgs: AiMessage[] = [{ role: 'user', text: 'Find duplicates' }]
    const gem = geminiRequest('sys', msgs, TOOLS, false, undefined, 'gemini-flash-latest', false)
    expect(gem.tools).toBeDefined()
    expect(gem.toolConfig).toEqual({ functionCallingConfig: { mode: 'NONE' } })

    const oai = openaiRequest('gpt-5.4-mini', 'sys', msgs, TOOLS, false, undefined, false)
    expect(oai.tools).toBeDefined()
    expect(oai.tool_choice).toBe('none')

    const ant = anthropicRequest('claude-sonnet-5-5', 'sys', msgs, TOOLS, false, undefined, false)
    expect(ant.tools).toBeDefined()
    expect(ant.tool_choice).toEqual({ type: 'none' })
  })
  it('organize_overview returns near-duplicate groups with similarity % and snippets in one call while skipping private/trashed/archived notes', () => {
    const port = fakePort([
      newNote({ id: 'd1', title: 'Groceries', body: 'Milk eggs bread apples coffee beans' }),
      newNote({ id: 'd2', title: 'Groceries list', body: 'Milk eggs bread apples coffee beans butter' }),
      newNote({ id: 'tr', title: 'Groceries', body: 'Milk eggs bread apples coffee beans', isTrashed: true }),
      newNote({ id: 'lk', title: 'Groceries', body: 'Milk eggs bread apples coffee beans', isLocked: true }),
      newNote({ id: 'ar', title: 'Groceries', body: 'Milk eggs bread apples coffee beans', isArchived: true }),
      newNote({ id: 'u1', title: 'Dentist', body: 'Dr Rao Friday 4pm' }),
    ])
    const ov = organizeOverview(port)
    expect(ov.duplicate_groups).toHaveLength(1)
    expect(ov.duplicate_groups[0].ids.sort()).toEqual(['d1', 'd2'])
    expect(ov.duplicate_groups[0].similarity_pct).toBeGreaterThanOrEqual(65)
    expect(ov.duplicate_groups[0].snippets.every((s: string) => s.includes('Milk eggs bread'))).toBe(true)
    expect(systemPrompt()).toContain('duplicate_groups')
  })
  it('says plainly when steps ran out or the reply was empty, so the app can offer Retry', async () => {
    setFetchForTests((async () => new Response(JSON.stringify(toolCall), { status: 200 })) as unknown as typeof fetch)
    const r = await runTurn(gemini, [], 'go', fakePort([]))
    expect(r.reply).toBe(STEPS_RAN_OUT)
    expect(r.incomplete).toBe(STEPS_RAN_OUT)
    expect(r.messages.at(-1)).toMatchObject({ role: 'model', toolCalls: [] })
    setFetchForTests((async () => new Response(JSON.stringify(say('')), { status: 200 })) as unknown as typeof fetch)
    const e = await runTurn(gemini, [], 'go', fakePort([]))
    expect(e.incomplete).toBe(EMPTY_REPLY)
  })
  it('every built-in preset ends in a real answer, even with a model that keeps calling tools', async () => {
    setFetchForTests((async (_url: string, init: RequestInit) => {
      const wrap = JSON.stringify(JSON.parse(String(init.body)).systemInstruction).includes(WRAP_UP)
      return new Response(JSON.stringify(wrap ? say('Here is what I found.') : toolCall), { status: 200 })
    }) as typeof fetch)
    const presets = PROMPT_LIBRARY.flatMap((g) => g.prompts).filter((p) => !p.endsWith('…'))
    expect(presets.length).toBeGreaterThan(10)
    for (const p of presets) {
      const r = await runTurn(gemini, [], p, fakePort([newNote({ id: 'j', title: 'Journal', body: 'Calm day' })]))
      expect(r.incomplete, p).toBeUndefined()
      expect(r.reply, p).toBe('Here is what I found.')
    }
  })
  it('regression: "show me all notes that have doctors phone numbers" finds them in one search and shows them', async () => {
    const port = fakePort([
      newNote({ id: 'd1', title: 'Dr. Mehta', body: 'Cardiologist, call 98200 12345' }),
      newNote({ id: 'd2', title: 'Family clinic', body: 'Dr Shah: +91 22 2345 6789. Open 9-5.' }),
      newNote({ id: 'd3', title: 'Doctors to try', body: 'Ask around for a good dentist' }),
      newNote({ id: 'p1', title: 'Plumber', body: '555-123-4567' }),
      newNote({ id: 'x1', title: 'Dentist appointment', body: 'On 2026-12-20 at 10.30' }),
    ])
    const q = 'show me all notes that have doctors phone numbers'
    const bodies: any[] = []
    const replies: any[] = [
      { candidates: [{ content: { parts: [{ functionCall: { name: 'search_notes', args: { query: 'doctor OR dr OR physician OR clinic OR dentist', has_phone: true } } }] } }] },
      null,
      { candidates: [{ content: { parts: [{ text: 'These 2 notes have doctors\' phone numbers.' }] } }] },
    ]
    setFetchForTests((async (_url: string, init: RequestInit) => {
      const body = JSON.parse(String(init.body))
      bodies.push(body)
      let reply = replies.shift()
      if (reply === null) {
        // Show exactly the notes the search returned.
        const found = body.contents.flatMap((c: any) => c.parts).filter((x: any) => x.functionResponse).pop().functionResponse.response.result
        expect(found.notes.map((n: any) => n.id).sort()).toEqual(['d1', 'd2'])
        expect(found.notes.find((n: any) => n.id === 'd2').phones).toEqual(['+91 22 2345 6789'])
        reply = { candidates: [{ content: { parts: [{ functionCall: { name: 'show_notes', args: { ids: found.notes.map((n: any) => n.id) } } }] } }] }
      }
      return new Response(JSON.stringify(reply), { status: 200 })
    }) as typeof fetch)
    const r = await runTurn({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'k' }, [], q, port)
    expect(r.incomplete).toBeUndefined()
    expect(r.reply).toContain('doctors')
    expect([...r.effects.sources].sort()).toEqual(['d1', 'd2'])
    expect(bodies).toHaveLength(3)
    expect(bodies[0].systemInstruction.parts[0].text).toContain('has_phone')
    expect(TOOLS.find((t) => t.name === 'search_notes')!.description + JSON.stringify(TOOLS.find((t) => t.name === 'search_notes')!.parameters)).toContain('OR')
  })
  it('spots phone numbers but not dates or times', () => {
    expect(phoneNumbers('Call 98200 12345 or (022) 2345-6789, +1 415.555.0100')).toEqual(['98200 12345', '(022) 2345-6789', '+1 415.555.0100'])
    expect(phoneNumbers('Meet on 2026-12-20 at 10.30, room 12, 20/12/2026')).toEqual([])
  })
  it('a search with nothing found hints at OR words and filters', () => {
    const r = searchNotes(fakePort([newNote({ id: 'a', title: 'Groceries', body: 'Milk' })]), { query: 'zebra' })
    expect(r.count).toBe(0)
    expect((r as any).hint).toMatch(/OR/)
  })
  it('finds recent journal entries with their full text in one search', () => {
    const now = Date.UTC(2026, 11, 20)
    const day = 86_400_000
    const port = fakePort([
      newNote({ id: 'j1', title: 'Journal · today', body: 'Felt calm. '.repeat(30), sourceFingerprint: 'journal:2026-12-20', createdAt: now - day, updatedAt: now - day }),
      newNote({ id: 'j2', title: 'Journal · old', body: 'Old', sourceFingerprint: 'journal:2026-11-01', createdAt: now - 40 * day, updatedAt: now - 40 * day }),
      newNote({ id: 'n1', title: 'Shopping', body: 'Milk', createdAt: now - day, updatedAt: now - day }),
    ])
    const r = searchNotes(port, { journal: true, days: 7, full_text: true }, now)
    expect(r.notes.map((n) => n.id)).toEqual(['j1'])
    expect((r.notes[0] as any).text).toContain('Felt calm. Felt calm.')
    expect(searchNotes(port, { journal: true, days: 60 }, now).notes.map((n) => n.id).sort()).toEqual(['j1', 'j2'])
  })
  it('retries on rate limits and then reports them', async () => {
    let calls = 0
    setFetchForTests((async () => { calls++; return new Response('{}', { status: 429, headers: { 'retry-after': '0.01' } }) }) as unknown as typeof fetch)
    await expect(runTurn({ provider: 'openai', model: 'm', apiKey: 'k' }, [], 'hi', fakePort([]))).rejects.toThrow(/rate limit/)
    // 4 tries of the chosen model, then 2 of the fallback (gpt-5.4-mini).
    expect(calls).toBe(6)
  })
  it('asks Gemini 3 and the -latest aliases to think low, and drops it if a model refuses', async () => {
    const bodies: any[] = []
    setFetchForTests((async (_url: string, init: RequestInit) => {
      const b = JSON.parse(String(init.body))
      bodies.push(b)
      if (b.generationConfig?.thinkingConfig) return new Response(JSON.stringify({ error: { message: 'Thinking level is not supported for this model.' } }), { status: 400 })
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: 'ok' }] } }] }), { status: 200 })
    }) as typeof fetch)
    const r = await callModel({ provider: 'gemini', model: 'gemini-flash-latest', apiKey: 'k' }, 's', [{ role: 'user', text: 'hi' }])
    expect(r.text).toBe('ok')
    expect(bodies[0].generationConfig.thinkingConfig).toEqual({ thinkingLevel: 'low' })
    expect(bodies[1].generationConfig).toBeUndefined()
    expect((geminiRequest('s', [], [], false) as any).generationConfig).toBeUndefined()
  })
  it("gives up on a request that never answers instead of thinking forever", async () => {
    const before = REQUEST_TIMEOUT_MS
    setRequestTimeoutForTests(30)
    let calls = 0
    setFetchForTests(((_url: string, init: RequestInit) => {
      calls++
      return new Promise((_res, rej) => init.signal?.addEventListener('abort', () => rej(new DOMException('Aborted', 'AbortError'))))
    }) as typeof fetch)
    try {
      await expect(callModel({ provider: 'openai', model: 'm', apiKey: 'k' }, 's', [{ role: 'user', text: 'hi' }])).rejects.toThrow(/didn't answer within/)
      // 2 tries of the chosen model, then 2 of the fallback.
      expect(calls).toBe(4)
    } finally { setRequestTimeoutForTests(before) }
  })
  it('stops at once when the user presses Stop', async () => {
    setFetchForTests(((_url: string, init: RequestInit) =>
      new Promise((_res, rej) => init.signal?.addEventListener('abort', () => rej(new DOMException('Aborted', 'AbortError'))))) as typeof fetch)
    const ctl = new AbortController()
    const p = callModel({ provider: 'openai', model: 'm', apiKey: 'k' }, 's', [{ role: 'user', text: 'hi' }], [], { signal: ctl.signal })
    ctl.abort()
    await expect(p).rejects.toMatchObject({ name: 'AbortError' })
  })
  it('tests a key by listing models', async () => {
    setFetchForTests((async () => new Response(JSON.stringify({ models: [{ name: 'models/gemini-x', supportedGenerationMethods: ['generateContent'] }] }), { status: 200 })) as unknown as typeof fetch)
    expect(await testKey('gemini', 'k')).toEqual({ ok: true, models: ['gemini-x'] })
  })
  it('puts the date and the note context in the system prompt', () => {
    const s = systemPrompt(new Date(2027, 0, 5, 10, 0).getTime(), { noteId: 'z', title: 'Trip' })
    expect(s).toContain('2027-01-05 10:00')
    expect(s).toContain('"Trip"')
  })
})

describe('AI note presets', () => {
  it('reads JSON answers, fenced or not, and falls back to plain text', () => {
    expect(parsePresetResult('```json\n{"text":"Hi","items":null,"tags":["A"]}\n```')).toMatchObject({ text: 'Hi', items: null, tags: ['A'] })
    expect(parsePresetResult('{"reminders":[{"what":"Dentist","at":"2027-01-02T09:00"}]}')!.reminders).toEqual([{ what: 'Dentist', at: '2027-01-02T09:00' }])
    expect(parsePresetResult('Just text')!.text).toBe('Just text')
  })
  it('sends the note, or only the selection, with the task', () => {
    const n = newNote({ title: 'T', body: 'Body text', noteType: 'TEXT' })
    expect(noteForPrompt(n, ['Work'])).toContain('Body text')
    expect(noteForPrompt(n, [], 'just this')).not.toContain('Body text')
    expect(buildPresetPrompt(presetById('translate'), 'Hindi', [])).toContain('into Hindi')
  })
  it('groups every preset, asks for input only where the prompt uses it, and builds send-on links', () => {
    for (const p of PRESETS) {
      expect(PRESET_GROUPS).toContain(p.group)
      expect(p.instruction.includes('{input}')).toBe(!!p.needsInput)
    }
    expect(PRESETS.filter((p) => p.usesImages).map((p) => p.id)).toEqual(['images', 'photo_note', 'handwriting', 'ask_photo'])
    expect(buildPresetPrompt(presetById('tone'), 'Friendly', [])).toContain('a Friendly tone')
    const url = new URL(googleCalendarUrl('Dentist', new Date(2027, 0, 2, 9, 30).getTime(), 'Teeth'))
    expect(url.hostname).toBe('calendar.google.com')
    expect(url.searchParams.get('dates')).toBe('20270102T093000/20270102T103000')
    expect(url.searchParams.get('text')).toBe('Dentist')
    expect(mailtoUrl('Hi there', 'A & B')).toBe('mailto:?subject=Hi%20there&body=A%20%26%20B')
    expect(PRESETS.filter((p) => p.group === 'Everyday helpers').map((p) => p.id)).toEqual(
      ['replies', 'bills', 'expiry', 'medicine', 'recipe', 'explain', 'code', 'decision', 'breakdown', 'followups', 'cleanup', 'circular', 'maintenance'])
    expect(buildPresetPrompt(presetById('recipe'), 'for 6 people', [])).toContain('Rewrite it for 6 people')
  })
})

describe('AI key vault', () => {
  it('encrypts the key with the password and only that password opens it', async () => {
    const sealed = await vault.seal('AIzaSECRET', 'correct horse', 'gemini', 'm', { memoryKiB: 64, iterations: 1, parallelism: 1 })
    expect(sealed.kdf).toBe('argon2id')
    expect(JSON.stringify(sealed)).not.toContain('SECRET')
    expect(await vault.unseal(sealed, 'correct horse')).toBe('AIzaSECRET')
    expect(await vault.unseal(sealed, 'wrong')).toBeNull()
  })
  it('saves, locks, unlocks and deletes', async () => {
    await vault.saveKey('gemini', '', 'AIzaKEY123456', 'pw123456')
    expect(vault.isConfigured()).toBe(true)
    expect(vault.config()?.apiKey).toBe('AIzaKEY123456')
    expect(vault.config()?.model).toBe('gemini-flash-latest')
    vault.lock()
    expect(vault.config()).toBeNull()
    expect(await vault.unlock('nope')).toBe(false)
    expect(await vault.unlock('pw123456')).toBe(true)
    vault.deleteKey()
    expect(vault.isConfigured()).toBe(false)
    expect(localStorage.getItem('mykeep-ai-key-v1')).toBeNull()
  })
  it('keeps a backup key sealed with the same password, and drops it with a new main key', async () => {
    await vault.saveKey('gemini', '', 'AIzaPAID123456', 'pw123456')
    expect(await vault.saveBackupKey('AIzaFREE123456', 'wrong')).toBe(false)
    expect(await vault.saveBackupKey('AIzaFREE123456', 'pw123456')).toBe(true)
    expect(vault.getSnapshot().hasBackup).toBe(true)
    expect(localStorage.getItem('mykeep-ai-backup-key-v1')).not.toContain('FREE')
    expect(vault.config()?.backupKey).toBe('AIzaFREE123456')
    vault.lock()
    expect(await vault.unlock('pw123456')).toBe(true)
    expect(vault.config()?.backupKey).toBe('AIzaFREE123456')
    await vault.saveKey('gemini', '', 'AIzaOTHER123456', 'pw123456')
    expect(vault.getSnapshot().hasBackup).toBe(false)
    expect(vault.config()?.backupKey).toBeUndefined()
    vault.deleteKey()
  })
  it('opens a key saved with PBKDF2 and seals it again with Argon2id', async () => {
    // A key saved by an earlier version: PBKDF2-HMAC-SHA256, no kdf field.
    const password = 'pw123456'
    const salt = crypto.getRandomValues(new Uint8Array(16))
    const iv = crypto.getRandomValues(new Uint8Array(12))
    const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveKey'])
    const k = await crypto.subtle.deriveKey({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: 1000 }, base, { name: 'AES-GCM', length: 256 }, false, ['encrypt'])
    const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, k, new TextEncoder().encode('AIzaOLD'))
    const b64 = (b: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(b instanceof Uint8Array ? b : new Uint8Array(b))))
    const old = { provider: 'gemini', model: 'm', salt: b64(salt), iv: b64(iv), data: b64(data), iterations: 1000, savedAt: 5 }
    expect(vault.needsReseal(old as vault.SealedKey)).toBe(true)
    localStorage.setItem('mykeep-ai-key-v1', JSON.stringify(old))
    vault.resetForTests()
    expect(await vault.unlock(password)).toBe(true)
    expect(vault.config()?.apiKey).toBe('AIzaOLD')
    const now = JSON.parse(localStorage.getItem('mykeep-ai-key-v1')!) as vault.SealedKey
    expect(now.kdf).toBe('argon2id')
    expect(now.savedAt).toBe(5)
    expect(vault.needsReseal(now)).toBe(false)
    expect(await vault.unseal(now, password)).toBe('AIzaOLD')
    vault.deleteKey()
  })
  it('syncs AI key state across browser tabs via storage events', async () => {
    vault.deleteKey()
    let notifications = 0
    const unsub = vault.subscribe(() => { notifications++ })
    try {
      // Another tab saves a key into localStorage
      const sealed = await vault.seal('AIzaTAB1', 'pw123456', 'gemini', 'gemini-flash-latest', { memoryKiB: 64, iterations: 1, parallelism: 1 })
      localStorage.setItem('mykeep-ai-key-v1', JSON.stringify(sealed))
      window.dispatchEvent(new StorageEvent('storage', { key: 'mykeep-ai-key-v1' }))
      expect(vault.isConfigured()).toBe(true)
      expect(vault.getSnapshot().sealed?.model).toBe('gemini-flash-latest')
      expect(notifications).toBeGreaterThan(0)

      // Unlock here, then another tab changes only the model -> stays unlocked with updated model
      expect(await vault.unlock('pw123456')).toBe(true)
      expect(vault.isUnlocked()).toBe(true)
      const currentSealed = JSON.parse(localStorage.getItem('mykeep-ai-key-v1')!) as vault.SealedKey
      localStorage.setItem('mykeep-ai-key-v1', JSON.stringify({ ...currentSealed, model: 'gemini-2.5-flash' }))
      window.dispatchEvent(new StorageEvent('storage', { key: 'mykeep-ai-key-v1' }))
      expect(vault.isUnlocked()).toBe(true)
      expect(vault.getSnapshot().sealed?.model).toBe('gemini-2.5-flash')

      // Another tab clears storage -> locks and clears sealed state
      localStorage.removeItem('mykeep-ai-key-v1')
      window.dispatchEvent(new StorageEvent('storage', { key: null }))
      expect(vault.isConfigured()).toBe(false)
      expect(vault.isUnlocked()).toBe(false)
    } finally {
      unsub()
      vault.deleteKey()
    }
  })
})

describe('AI tools across notes', () => {
  const DAY = 86_400_000
  const now = new Date(2027, 2, 14, 10, 0).getTime() // a Sunday
  it('gathers only readable notes, the right ones for each tool', () => {
    const notes = [
      newNote({ id: 'r', title: 'Dal recipe', body: 'Ingredients: 2 cups lentils, 1 tsp salt', updatedAt: now - DAY }),
      newNote({ id: 'x', title: 'Bill', body: 'Paid ₹1,200 electricity', updatedAt: now - 2 * DAY }),
      newNote({ id: 'l', title: 'Bank', body: 'Paid ₹9,999', isLocked: true, updatedAt: now }),
      newNote({ id: 'u', title: '', body: 'call the plumber about the tap', updatedAt: now - 40 * DAY }),
      newNote({ id: 'm', title: 'Last year', body: 'Holi with family', createdAt: new Date(2026, 2, 14, 9).getTime(), updatedAt: new Date(2026, 2, 14, 9).getTime() }),
    ]
    expect(gather('digest', notes, now).map((n) => n.id)).toEqual(['r', 'x'])
    expect(gather('expenses', notes, now).map((n) => n.id)).toEqual(['x'])
    expect(gather('titles', notes, now).map((n) => n.id)).toEqual(['u'])
    expect(gather('memory', notes, now).map((n) => n.id)).toEqual(['m'])
    expect(gather('grocery', notes, now, ['r', 'l']).map((n) => n.id)).toEqual(['r'])
    expect(candidates('grocery', notes)[0].id).toBe('r')
    expect(JSON.stringify(gather('tidy', notes, now))).not.toContain('9,999')
    expect(buildContext('digest', gather('digest', notes, now), () => '', now)).toContain('[r] Dal recipe')
  })
  it('reads suggestions, keeping only known ids, and search filters', () => {
    const r = parseWorkflowResult(JSON.stringify({ message: null, suggestions: [
      { action: 'merge', ids: ['a', 'b'], reason: 'Same list' },
      { action: 'archive', ids: ['zz'], reason: 'Unknown id' },
      { action: 'title', ids: ['a'], value: 'Groceries', reason: 'List of food' },
      { action: 'delete', ids: ['a'], reason: 'Never allowed' },
    ], filters: { words: ['car'], from: '2026-03-01', to: '2026-03-31', type: 'banana' } }), new Set(['a', 'b']))!
    expect(r.suggestions!.map((s) => s.action)).toEqual(['merge', 'title'])
    expect(r.filters).toMatchObject({ words: ['car'], from: '2026-03-01', type: null, where: 'notes' })
    const notes = [
      newNote({ id: 'c1', title: 'Car service', createdAt: new Date(2026, 2, 10).getTime(), updatedAt: new Date(2026, 2, 10).getTime() }),
      newNote({ id: 'c2', title: 'Car insurance', createdAt: new Date(2026, 5, 1).getTime(), updatedAt: new Date(2026, 5, 1).getTime() }),
      newNote({ id: 'c3', title: 'Car secrets', isLocked: true, createdAt: new Date(2026, 2, 10).getTime(), updatedAt: new Date(2026, 2, 10).getTime() }),
    ]
    expect(applyFilters(r.filters!, notes, () => '').map((n) => n.id)).toEqual(['c1'])
  })
  it('approved suggestions run through the tools and undo together', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Milk', body: 'milk' }), newNote({ id: 'b', title: 'Milk 2', body: 'eggs' }), newNote({ id: 'c', title: '', body: 'x' })])
    const fx = emptyEffects()
    expect(await applySuggestion({ action: 'merge', ids: ['a', 'b'], value: null, from: null, color: null, reason: '' }, port, fx)).toBeNull()
    expect(await applySuggestion({ action: 'title', ids: ['c'], value: 'Plumber', from: null, color: null, reason: '' }, port, fx)).toBeNull()
    expect(port.notesList.find((n) => n.id === 'b')!.isTrashed).toBe(true)
    expect(port.notesList.find((n) => n.id === 'c')!.title).toBe('Plumber')
    await undoEffects(fx, port)
    expect(port.notesList.find((n) => n.id === 'b')!.isTrashed).toBe(false)
    expect(port.notesList.find((n) => n.id === 'a')!.body).toBe('milk')
    expect(port.notesList.find((n) => n.id === 'c')!.title).toBe('')
  })
  it('the weekly digest is due once a week, from Sunday', () => {
    expect(lastSunday(now)).toBe(new Date(2027, 2, 14).getTime())
    expect(digestDue(true, 0, now)).toBe(true)
    expect(digestDue(true, now - 3600_000, now)).toBe(false)
    expect(digestDue(true, now - 2 * DAY, now)).toBe(true)
    expect(digestDue(false, 0, now)).toBe(false)
    expect(lastSunday(new Date(2027, 2, 17, 8).getTime())).toBe(new Date(2027, 2, 14).getTime())
  })
})

describe('AI merge, split, move and plans', () => {
  const att = (id: string, caption: string, createdAt = 1): Attachment => ({ id, type: 'IMAGE', caption, mimeType: 'image/jpeg', durationMs: 0, createdAt, transcript: '' })
  const yes = (log: Approval[]) => async (a: Approval) => { log.push(a); return true }

  it('merges notes into a new one with items, ticks, images and tags, trashes the originals, and undoes', async () => {
    const port = fakePort([
      newNote({ id: 'a', title: 'Groceries', noteType: 'CHECKLIST', createdAt: 1, tagIds: ['t1'], checklist: [newChecklistItem('Milk', { isChecked: true }), newChecklistItem('Eggs', { sortOrder: 1 })], attachments: [att('i1', 'receipt')] }),
      newNote({ id: 'b', title: 'More groceries', noteType: 'CHECKLIST', createdAt: 2, tagIds: ['t2'], checklist: [newChecklistItem('eggs'), newChecklistItem('Bread', { sortOrder: 1 })] }),
    ])
    const fx = emptyEffects()
    const asked: Approval[] = []
    const r = await runTool(call('merge_notes', { ids: ['a', 'b'], title: 'Shopping' }), port, fx, yes(asked)) as { merged: { id: string } }
    expect(asked[0].title).toContain('Merge 2 notes')
    const m = port.notesList.find((n) => n.id === r.merged.id)!
    expect(m.title).toBe('Shopping')
    expect(m.checklist.map((c) => [c.text, c.isChecked])).toEqual([['Milk', true], ['Eggs', false], ['Bread', false]])
    expect(m.attachments).toHaveLength(1)
    expect(m.attachments[0].id).not.toBe('i1')
    expect(m.tagIds.sort()).toEqual(['t1', 't2'])
    expect(port.notesList.filter((n) => n.isTrashed).map((n) => n.id).sort()).toEqual(['a', 'b'])
    await undoEffects(fx, port)
    expect(port.notesList.find((n) => n.id === 'a')!.isTrashed).toBe(false)
    expect(port.notesList.find((n) => n.id === m.id)!.isTrashed).toBe(true)
  })

  it('changes nothing when the user declines, and never merges locked notes', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'A' }), newNote({ id: 'b', title: 'B' }), newNote({ id: 'p', title: 'Secret', isLocked: true })])
    const fx = emptyEffects()
    const r = await runTool(call('merge_notes', { ids: ['a', 'b'] }), port, fx, async () => false) as { declined: boolean }
    expect(r.declined).toBe(true)
    expect(port.notesList).toHaveLength(3)
    const locked = await runTool(call('merge_notes', { ids: ['a', 'p'] }), port, fx, async () => true) as { error: string }
    expect(locked.error).toMatch(/locked/)
    expect(JSON.stringify(locked)).not.toContain('Secret')
  })

  it('splits a note into parts keeping ticks and every image', async () => {
    const port = fakePort([newNote({ id: 'x', title: 'Weekend', noteType: 'CHECKLIST', colorKey: 'BLUE', tagIds: ['t'], checklist: [newChecklistItem('Buy milk', { isChecked: true }), newChecklistItem('Call mum', { sortOrder: 1 })], attachments: [att('i1', 'a'), att('i2', 'b')] })])
    const fx = emptyEffects()
    const r = await runTool(call('split_note', { id: 'x', parts: [{ title: 'Shopping', items: ['Buy milk'] }, { title: 'Calls', items: ['Call mum'], attachments: [1] }] }), port, fx, yes([])) as { created: { id: string }[] }
    const [a, b] = r.created.map((c) => port.notesList.find((n) => n.id === c.id)!)
    expect(a.checklist[0]).toMatchObject({ text: 'Buy milk', isChecked: true })
    expect(a.attachments.map((x) => x.caption)).toEqual(['a'])
    expect(b.attachments.map((x) => x.caption)).toEqual(['b'])
    expect(b.colorKey).toBe('BLUE')
    expect(b.tagIds).toEqual(['t'])
    expect(port.notesList.find((n) => n.id === 'x')!.isTrashed).toBe(true)
  })

  it('moves items, text and images between notes, and undo puts them back', async () => {
    const from = newNote({ id: 'f', title: 'Inbox', body: 'Intro\n\nMove this part\n\nEnd', noteType: 'CHECKLIST', checklist: [newChecklistItem('Paint fence', { isChecked: true }), newChecklistItem('Pay rent', { sortOrder: 1 })], attachments: [att('i1', 'photo')] })
    const to = newNote({ id: 't', title: 'House', noteType: 'CHECKLIST', checklist: [newChecklistItem('Fix tap')] })
    const port = fakePort([from, to])
    const fx = emptyEffects()
    await runTool(call('move_items', { from: 'f', to: 't', items: ['fence'], text: 'Move this part', attachments: [0] }), port, fx, yes([]))
    const f = port.notesList.find((n) => n.id === 'f')!
    const t = port.notesList.find((n) => n.id === 't')!
    expect(f.checklist.map((c) => c.text)).toEqual(['Pay rent'])
    expect(f.body).toBe('Intro\n\nEnd')
    expect(f.attachments).toHaveLength(0)
    expect(t.checklist.map((c) => [c.text, c.isChecked])).toEqual([['Fix tap', false], ['Paint fence', true]])
    expect(t.body).toBe('Move this part')
    expect(t.attachments.map((x) => x.id)).toEqual(['i1'])
    expect(port.snapshots).toEqual(['f:Before AI', 't:Before AI'])
    await undoEffects(fx, port)
    expect(port.notesList.find((n) => n.id === 'f')!.attachments).toHaveLength(1)
    expect(port.notesList.find((n) => n.id === 't')!.checklist).toHaveLength(1)
  })

  it('a plan marks steps, puts the ones it can\'t do on the wish list, and covers the later changes', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'A' }), newNote({ id: 'b', title: 'B' })])
    const fx = emptyEffects()
    const asked: Approval[] = []
    const r = await runTool(call('plan_steps', { steps: [{ step: 'Merge A and B', doable: true }, { step: 'Email it to Sam', doable: false, why_not: 'the app can\'t send email', workaround: 'Draft the email as a note' }, { step: 'Print it', doable: false }] }), port, fx, yes(asked)) as { approved: boolean; do_now: string[]; skip: string[] }
    expect(asked[0].kind).toBe('plan')
    expect(asked[0].title).toBe('I can do 2 of 3 steps')
    expect(asked[0].lines[1]).toMatch(/^✗ Email it to Sam/)
    expect(r.do_now).toEqual(['Merge A and B', 'Draft the email as a note'])
    expect(r.skip).toEqual(['Print it'])
    expect(fx.wishes).toEqual(['Email it to Sam', 'Print it'])
    await runTool(call('merge_notes', { ids: ['a', 'b'] }), port, fx, yes(asked))
    expect(asked).toHaveLength(1)
    const none = await runTool(call('plan_steps', { steps: [{ step: 'Order pizza', doable: false }] }), port, emptyEffects(), yes(asked)) as { approved: boolean }
    expect(none.approved).toBe(false)
    expect(asked).toHaveLength(1)
  })

  it('with Include locked notes on, unlocked locked notes can be used, stay locked when merged, and password notes are never merged', async () => {
    const notes = [
      newNote({ id: 'a', title: 'Trip budget', body: 'flights', isLocked: true }),
      newNote({ id: 'b', title: 'Trip hotels', body: 'hotel' }),
      newNote({ id: 's', title: 'Trip passwords', body: 'pw', sensitiveKey: 'k' }),
      newNote({ id: 'c', title: 'Trip sealed', body: 'still locked', isLocked: true }),
    ]
    const port = Object.assign(fakePort(notes), { canUsePrivate: (n: Note) => n.id !== 'c' })
    expect(searchNotes(port, { query: 'trip' }).notes.map((n) => n.id).sort()).toEqual(['a', 'b', 's'])
    expect(searchNotes(port, { query: 'trip' }).locked_notes_not_searched).toBe(1)
    const fx = emptyEffects()
    const r = await runTool(call('merge_notes', { ids: ['a', 'b'] }), port, fx) as { merged: { id: string } }
    expect(port.notesList.find((n) => n.id === r.merged.id)!.isLocked).toBe(true)
    const pw = await runTool(call('merge_notes', { ids: [r.merged.id, 's'] }), port, fx) as { error: string }
    expect(pw.error).toMatch(/own password/)
    expect(((await runTool(call('get_note', { id: 'c' }), port, fx)) as { error: string }).error).toMatch(/locked/)
    expect(searchNotes(fakePort(notes), { query: 'trip' }).notes.map((n) => n.id)).toEqual(['b'])
  })
})

describe('voice conversation', () => {
  it('reads replies without Markdown marks', () => {
    expect(speakable('## Today\n- **Call** the [bank](https://x.y)\n- Pay `rent`')).toBe('Today\nCall the bank\nPay rent')
  })

})

describe('AI app actions', () => {
  it('tidies a checklist and undoes it', async () => {
    const port = fakePort([newNote({ id: 'l', title: 'Shop', noteType: 'CHECKLIST', checklist: [newChecklistItem('pears', { isChecked: true }), newChecklistItem('apples', { sortOrder: 1 }), newChecklistItem('Bread', { sortOrder: 2, isChecked: true })] })])
    const fx = emptyEffects()
    await runTool(call('checklist_tools', { id: 'l', action: 'sort_az' }), port, fx)
    expect(sortedChecklist(port.notesList[0]).map((c) => c.text)).toEqual(['apples', 'Bread', 'pears'])
    await runTool(call('checklist_tools', { id: 'l', action: 'delete_checked' }), port, fx)
    expect(sortedChecklist(port.notesList[0]).map((c) => c.text)).toEqual(['apples'])
    await undoEffects(fx, port)
    expect(sortedChecklist(port.notesList[0]).map((c) => c.text)).toEqual(['pears', 'apples', 'Bread'])
  })

  it('duplicates a note with its images, and locks notes', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Plan', body: 'x', attachments: [{ id: 'i', type: 'IMAGE', caption: '', mimeType: '', durationMs: 0, createdAt: 0, transcript: '' }] })])
    const fx = emptyEffects()
    const r = await runTool(call('note_tools', { ids: ['a'], action: 'duplicate' }), port, fx) as { created: { id: string }[] }
    const copy = port.notesList.find((n) => n.id === r.created[0].id)!
    expect(copy.title).toBe('Plan (Copy)')
    expect(copy.attachments[0].id).not.toBe('i')
    await runTool(call('note_tools', { ids: ['a'], action: 'lock' }), port, fx)
    expect(port.notesList.find((n) => n.id === 'a')!.isLocked).toBe(true)
    await undoEffects(fx, port)
    expect(port.notesList.find((n) => n.id === 'a')!.isLocked).toBe(false)
  })

  it('renames and moves tags with undo; deleting a tag or notes for good asks first', async () => {
    const tags: Tag[] = [{ id: 'w', name: 'Work', parentId: null, colorHex: 0, createdAt: 0 }, { id: 'p', name: 'Proj', parentId: null, colorHex: 0, createdAt: 0 }]
    const port = fakePort([newNote({ id: 'a', title: 'A', tagIds: ['p'] }), newNote({ id: 't', title: 'Old', isTrashed: true }), newNote({ id: 'k', title: 'Secret', isTrashed: true, isLocked: true })], tags)
    const fx = emptyEffects()
    await runTool(call('tag_tools', { action: 'rename', tag: 'Proj', name: 'Projects' }), port, fx)
    await runTool(call('tag_tools', { action: 'move', tag: 'Projects', parent: 'Work' }), port, fx)
    expect(port.tagPath('p')).toBe('Work › Projects')
    await undoEffects(fx, port)
    expect(port.tagPath('p')).toBe('Proj')
    const asked: Approval[] = []
    const no = await runTool(call('tag_tools', { action: 'delete', tag: 'Proj' }), port, emptyEffects(), async (x) => { asked.push(x); return false }) as { declined: boolean }
    expect(no.declined).toBe(true)
    expect(port.tagList).toHaveLength(2)
    const fx2 = emptyEffects()
    fx2.planApproved = true
    await runTool(call('trash_tools', { action: 'empty_trash' }), port, fx2, async (x) => { asked.push(x); return true })
    expect(asked.map((x) => x.title)).toEqual(['Delete the tag Proj?', 'Delete 1 note for good?'])
    expect(port.notesList.map((n) => n.id).sort()).toEqual(['a', 'k'])
    expect(fx2.permanent).toHaveLength(1)
  })

  it('lists and restores versions, and opens screens', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Now', body: 'new' })])
    port.versionList.a = [{ id: 'v', noteId: 'a', titleSnapshot: 'Then', bodySnapshot: 'old', checklistJsonSnapshot: '[]', changeLabel: 'Edited', savedAt: 1 }]
    const fx = emptyEffects()
    const l = await runTool(call('note_history', { id: 'a', action: 'list' }), port, fx) as { versions: { version: number }[] }
    expect(l.versions[0].version).toBe(1)
    await runTool(call('note_history', { id: 'a', action: 'restore', version: 1 }), port, fx)
    expect(port.notesList[0].body).toBe('old')
    await runTool(call('open_screen', { screen: 'trash' }), port, fx)
    expect(fx.screen).toBe('trash')
  })
})

describe('every AI action has an entry and a preset (testdata/ai-actions.json)', () => {
  const choices = (t: (typeof TOOLS)[number]): string[] | null => {
    const props = (t.parameters as { properties: Record<string, { enum?: string[] }> }).properties
    return props.action?.enum ?? props.screen?.enum ?? null
  }
  it('covers every tool and every action, and nothing else', () => {
    const want = TOOLS.flatMap((t) => choices(t)?.map((a) => `${t.name}:${a}`) ?? [t.name]).sort()
    const have = ACTIONS.map((a) => (a.action ? `${a.tool}:${a.action}` : a.tool)).sort()
    expect(have).toEqual(want)
  })
  it('gives every action a preset in a known group, and the library shows them all', () => {
    for (const a of ACTIONS) {
      expect(a.preset.trim().length, a.tool).toBeGreaterThan(5)
      expect(ACTION_GROUPS).toContain(a.group)
    }
    expect(PROMPT_LIBRARY.find((g) => g.id === 'actions')!.prompts).toEqual(actionPresets())
  })
  it('finds presets by words and sorts the most used first', () => {
    const groups = [{ prompts: [{ text: 'Sort my grocery list A to Z' }, { text: 'Empty my trash' }] }]
    expect(searchPresets(groups, 'grocery sort').map((p) => p.text)).toEqual(['Sort my grocery list A to Z'])
    notePresetUse('Empty my trash')
    expect(byUse(groups[0].prompts, (p) => p.text)[0].text).toBe('Empty my trash')
    expect(contextGroups('CHECKLIST')).toContain('Checklists')
  })
})

describe('AI app actions, batch 2', () => {
  it('uses and saves templates, and undo removes what it made', async () => {
    const port = fakePort([newNote({ id: 'w', title: 'Week plan', body: 'Mon', noteType: 'CHECKLIST', checklist: [newChecklistItem('Gym', { isChecked: true })] })])
    port.templateList = [{ id: 't', name: 'Meeting notes', description: '', category: 'Work', defaultTitle: 'Meeting', defaultBody: 'Agenda', defaultNoteType: 'TEXT', defaultChecklistJson: '[]', defaultColorKey: 'BLUE', isBuiltIn: true }]
    const fx = emptyEffects()
    const r = await runTool(call('template_tools', { action: 'use', name: 'meeting' }), port, fx) as { created: { id: string } }
    expect(port.notesList.find((n) => n.id === r.created.id)!.body).toBe('Agenda')
    await runTool(call('template_tools', { action: 'save', id: 'w', name: 'Weekly' }), port, fx)
    expect(JSON.parse(port.templateList[1].defaultChecklistJson)[0]).toMatchObject({ text: 'Gym', isChecked: false })
    await undoEffects(fx, port)
    expect(port.templateList).toHaveLength(1)
  })

  it('sets a weekly repeat, resets now and turns it off', async () => {
    const port = fakePort([newNote({ id: 'l', title: 'Chores', noteType: 'CHECKLIST', checklist: [newChecklistItem('Bins', { isChecked: true })] })])
    const fx = emptyEffects()
    await runTool(call('repeat_tools', { id: 'l', action: 'weekly', day: 'Monday' }), port, fx)
    expect(port.notesList[0].recurrenceRule).toBe('WEEKLY:2')
    expect(fx.actions[0]).toContain('every Monday')
    await runTool(call('repeat_tools', { id: 'l', action: 'reset_now' }), port, fx)
    expect(port.notesList[0].checklist[0].isChecked).toBe(false)
    await runTool(call('repeat_tools', { id: 'l', action: 'off' }), port, fx)
    expect(port.notesList[0].recurrenceRule).toBeNull()
  })

  it('finds and replaces across notes after asking, never in locked notes, and undoes', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Call Bob', body: 'bob said hi' }), newNote({ id: 'b', title: 'List', noteType: 'CHECKLIST', checklist: [newChecklistItem('Gift for Bob')] }), newNote({ id: 'k', title: 'Bob secret', isLocked: true })])
    const fx = emptyEffects()
    const asked: Approval[] = []
    const r = await runTool(call('replace_text', { find: 'bob', replace: 'Robert' }), port, fx, async (x) => { asked.push(x); return true }) as { notes: number; matches: number }
    expect(r).toEqual({ notes: 2, matches: 3 })
    expect(asked[0].title).toContain('in 2 notes')
    expect(port.notesList.find((n) => n.id === 'a')!.body).toBe('Robert said hi')
    expect(port.notesList.find((n) => n.id === 'k')!.title).toBe('Bob secret')
    await undoEffects(fx, port)
    expect(port.notesList.find((n) => n.id === 'a')!.title).toBe('Call Bob')
  })

  it('opens today\'s daily note, making it once', async () => {
    const port = fakePort([])
    const fx = emptyEffects()
    expect(((await runTool(call('daily_note', {}), port, fx)) as { created: boolean }).created).toBe(true)
    expect(((await runTool(call('daily_note', {}), port, fx)) as { created: boolean }).created).toBe(false)
    expect(fx.open).toBeTruthy()
  })
})

describe('AI app actions, batch 3', () => {
  it('adds, lists and ticks habits, and opens a random note', async () => {
    const port = fakePort([newNote({ id: 'n', title: 'Idea' })])
    const fx = emptyEffects()
    const r = await runTool(call('habit_tools', { action: 'add', name: 'Walk' }), port, fx) as { added: { id: string } }
    await runTool(call('habit_tools', { action: 'tick', id: r.added.id }), port, fx)
    const l = await runTool(call('habit_tools', { action: 'list' }), port, fx) as { habits: { name: string; done_today: boolean; streak: number }[] }
    expect(l.habits).toEqual([expect.objectContaining({ name: 'Walk', done_today: true, streak: 1 })])
    await runTool(call('random_note', {}), port, fx)
    expect(fx.open).toBe('n')
    await runTool(call('journal_entry', {}), port, fx)
    expect(fx.created).toHaveLength(2)
  })
})

describe('AI app actions, batch 4', () => {
  it('pins a note in a tag and undo unpins it', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Top', tagIds: ['w'] })], [{ id: 'w', name: 'Work', parentId: null, colorHex: 0, createdAt: 0 }])
    const fx = emptyEffects()
    await runTool(call('pin_in_tag', { id: 'a', tag: 'Work', pinned: true }), port, fx)
    expect(port.notesList[0].pinnedInTags).toEqual(['w'])
    await undoEffects(fx, port)
    expect(port.notesList[0].pinnedInTags).toEqual([])
  })
})

describe('AI app actions, batch 5', () => {
  it('sets what happens when done, marks done, and undo puts it all back', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Trip' })])
    const fx = emptyEffects()
    await runTool(call('when_done', { id: 'a', action: 'archive', ends: '2030-01-02' }), port, fx)
    expect(port.notesList[0].whenDone).toBe('ARCHIVE')
    expect(port.notesList[0].expiresAt).not.toBeNull()
    await runTool(call('when_done', { id: 'a', action: 'mark_done' }), port, fx)
    expect(port.notesList[0].isArchived).toBe(true)
    await undoEffects(fx, port)
    expect(port.notesList[0]).toMatchObject({ whenDone: null, expiresAt: null, doneAt: null, isArchived: false })
  })
  it('snoozes reminders and sets covers, never on locked notes', async () => {
    const port = fakePort([
      newNote({ id: 'a', title: 'Call', reminderTimeMillis: 5 }),
      newNote({ id: 'l', title: 'Secret', isLocked: true, reminderTimeMillis: 5 }),
      newNote({ id: 'p', title: 'Photo', attachments: [{ id: 'img1', type: 'IMAGE', caption: '', mimeType: 'image/png', durationMs: 0, createdAt: 0, transcript: '' }] }),
    ])
    const fx = emptyEffects()
    const r = await runTool(call('snooze_reminder', { ids: ['a', 'l'], minutes: 30 }), port, fx) as { snoozed: number }
    expect(r.snoozed).toBe(1)
    expect(port.notesList[0].reminderTimeMillis).toBeGreaterThan(Date.now() + 29 * 60_000)
    expect(port.notesList[1].reminderTimeMillis).toBe(5)
    await runTool(call('set_cover', { id: 'p', cover: 'image' }), port, fx)
    await runTool(call('set_cover', { id: 'a', cover: 'ocean' }), port, fx)
    expect(port.notesList[2].coverKey).toBe('img:img1')
    expect(port.notesList[0].coverKey).toBe('grad:ocean')
    expect(await runTool(call('set_cover', { id: 'a', cover: 'image' }), port, emptyEffects())).toHaveProperty('error')
    await undoEffects(fx, port)
    expect(port.notesList[0].reminderTimeMillis).toBe(5)
    expect(port.notesList[0].coverKey ?? null).toBeNull()
    expect(port.notesList[2].coverKey ?? null).toBeNull()
  })
  it('saves, lists and deletes saved searches, and undo restores them', async () => {
    const port = fakePort([], [{ id: 'w', name: 'Work', parentId: null, colorHex: 0, createdAt: 0 }])
    const fx = emptyEffects()
    await runTool(call('saved_searches', { action: 'save', name: 'Work ideas', query: 'idea', tag: 'Work' }), port, fx)
    expect(port.searchList).toMatchObject([{ name: 'Work ideas', query: 'idea', tagId: 'w' }])
    const listed = await runTool(call('saved_searches', { action: 'list' }), port, fx) as { searches: { tag: string }[] }
    expect(listed.searches[0].tag).toBe('Work')
    await undoEffects(fx, port)
    expect(port.searchList).toEqual([])
  })
})

describe('AI app actions, batch 6', () => {
  it('changes allowed settings, refuses others, and undo puts them back', async () => {
    const port = fakePort([])
    const fx = emptyEffects()
    await runTool(call('app_settings', { action: 'change', setting: 'theme', value: 'Dark' }), port, fx)
    await runTool(call('app_settings', { action: 'change', setting: 'theme', value: 'light' }), port, fx)
    await runTool(call('app_settings', { action: 'change', setting: 'hide_previews', value: 'on' }), port, fx)
    expect(port.settingList).toMatchObject({ theme: 'light', hide_previews: 'on' })
    expect(await runTool(call('app_settings', { action: 'change', setting: 'vault_pin', value: '1234' }), port, fx)).toHaveProperty('error')
    expect(await runTool(call('app_settings', { action: 'change', setting: 'layout', value: 'masonry' }), port, fx)).toHaveProperty('error')
    await undoEffects(fx, port)
    expect(port.settingList).toMatchObject({ theme: 'system', hide_previews: 'off' })
  })
  it('syncs now', async () => {
    const fx = emptyEffects()
    expect(await runTool(call('sync_now', {}), fakePort([]), fx)).toEqual({ result: 'Synced with Google Drive' })
  })
})

describe('AI app actions, batch 7', () => {
  it('sets and removes a place, and undo puts it back', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Groceries' }), newNote({ id: 'l', title: 'Secret', isLocked: true })])
    const fx = emptyEffects()
    await runTool(call('place_reminder', { id: 'a', action: 'set', place: 'Trader Joe\'s', lat: 37.77, lng: -122.41, radius_m: 200 }), port, fx)
    expect(port.notesList[0]).toMatchObject({ locationName: 'Trader Joe\'s', locationLat: 37.77, locationRadiusMeters: 200, isGeofenceActive: true })
    expect(await runTool(call('place_reminder', { id: 'l', action: 'set', place: 'Bank' }), port, fx)).toHaveProperty('error')
    await undoEffects(fx, port)
    expect(port.notesList[0]).toMatchObject({ locationName: null, locationLat: null, isGeofenceActive: false })
  })
  it('lists and syncs shared lists, and stopping always asks first', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Groceries' })])
    port.sharedList = [{ noteId: 'a', sharedWith: 'sam@example.com', isOwner: true }]
    const fx = emptyEffects()
    const listed = await runTool(call('shared_lists', { action: 'list' }), port, fx) as { lists: { title: string }[] }
    expect(listed.lists[0].title).toBe('Groceries')
    expect(await runTool(call('shared_lists', { action: 'sync' }), port, fx)).toEqual({ result: 'Synced shared lists' })
    const asked: Approval[] = []
    fx.planApproved = true
    const r = await runTool(call('shared_lists', { action: 'stop', id: 'a' }), port, fx, async (x) => { asked.push(x); return false })
    expect(asked).toHaveLength(1)
    expect(r).toHaveProperty('declined', true)
    expect(port.sharedList).toHaveLength(1)
    await runTool(call('shared_lists', { action: 'stop', id: 'a' }), port, fx, async () => true)
    expect(port.sharedList).toHaveLength(0)
    expect(fx.permanent).toHaveLength(1)
  })
})

describe('summarise selected notes', () => {
  it('writes one note from several, asks about the originals, and undo puts everything back', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Paris ideas', body: 'Louvre', tagIds: ['t1'] }), newNote({ id: 'b', title: 'Paris food', body: 'Crêpes', tagIds: ['t2'] })])
    const fx = emptyEffects()
    const asked: Approval[] = []
    const r = await runTool(call('summarize_notes', { ids: ['a', 'b'], title: 'Paris summary', text: 'Louvre and crêpes' }), port, fx, async (x) => { asked.push(x); return true }) as { originals: string }
    expect(asked[0]).toMatchObject({ kind: 'question', yes: 'Move them to Trash', no: 'Keep them' })
    expect(r.originals).toBe('moved to trash')
    const made = port.notesList.find((n) => n.title === 'Paris summary')!
    expect(made.body).toBe('Louvre and crêpes')
    expect(made.tagIds.sort()).toEqual(['t1', 't2'])
    expect(port.notesList.filter((n) => n.isTrashed).map((n) => n.id).sort()).toEqual(['a', 'b'])
    await undoEffects(fx, port)
    expect(port.notesList.find((n) => n.id === 'a')!.isTrashed).toBe(false)
    expect(port.notesList.find((n) => n.title === 'Paris summary')!.isTrashed).toBe(true)
  })
  it('keeps the originals when the user says so, and the prompt names the selection', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'A' }), newNote({ id: 'b', title: 'B' })])
    await runTool(call('summarize_notes', { ids: ['a', 'b'], title: 'S', text: 'x' }), port, emptyEffects(), async () => false)
    expect(port.notesList.some((n) => n.isTrashed)).toBe(false)
    expect(systemPrompt(0, undefined, [{ noteId: 'a', title: 'A' }, { noteId: 'b', title: 'B' }])).toContain('selected these 2 notes')
  })
})

describe('reorganising notes and tags', () => {
  const T = (id: string, name: string, parentId: string | null = null): Tag => ({ id, name, parentId, colorHex: 0, createdAt: 0 })
  it('merges a tag into another (made if missing) with its sub-tags, and undo brings it all back', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'Soup', tagIds: ['r'] }), newNote({ id: 'b', title: 'Cake', tagIds: ['r', 'x'] })], [T('r', 'Recipes'), T('s', 'Soups', 'r'), T('x', 'Easy')])
    const fx = emptyEffects()
    const r = await runTool(call('tag_tools', { action: 'merge', tag: 'Recipes', into: 'Food/Cooking' }), port, fx) as { notes: number }
    expect(r.notes).toBe(2)
    const cooking = port.tagList.find((t) => t.name === 'Cooking')!
    expect(port.tagList.some((t) => t.id === 'r')).toBe(false)
    expect(port.notesList.every((n) => n.tagIds.includes(cooking.id))).toBe(true)
    expect(port.tagPath('s')).toBe('Food › Cooking › Soups')
    await undoEffects(fx, port)
    const back = port.tagList.find((t) => t.name === 'Recipes')!
    expect(back).toBeTruthy()
    expect(port.tagPath('s')).toBe('Recipes › Soups')
    expect(port.notesList.find((n) => n.id === 'b')!.tagIds.sort()).toEqual([back.id, 'x'].sort())
    expect(port.tagList.some((t) => t.name === 'Cooking' || t.name === 'Food')).toBe(false)
  })
  it('deleting a tag asks first and can now be undone', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'A', tagIds: ['p'] })], [T('p', 'Proj')])
    const fx = emptyEffects()
    await runTool(call('tag_tools', { action: 'delete', tag: 'Proj' }), port, fx, async () => true)
    expect(port.tagList).toHaveLength(0)
    expect(fx.permanent ?? []).toHaveLength(0)
    await undoEffects(fx, port)
    expect(port.notesList[0].tagIds).toEqual([port.tagList.find((t) => t.name === 'Proj')!.id])
  })
  it('creates tag paths, clears tags in bulk, and finds untagged notes', async () => {
    const port = fakePort([newNote({ id: 'a', title: 'A', tagIds: ['p'] }), newNote({ id: 'b', title: 'B' })], [T('p', 'Proj')])
    const fx = emptyEffects()
    await runTool(call('tag_tools', { action: 'create', tag: 'Work/Projects/2026' }), port, fx)
    expect(port.tagList.map((t) => t.name)).toEqual(['Proj', 'Work', 'Projects', '2026'])
    expect(searchNotes(port, { untagged: true }).notes.map((n) => n.id)).toEqual(['b'])
    await runTool(call('tag_notes', { ids: ['a'], clear: true, add: ['Work/Projects'] }), port, fx)
    expect(port.notesList[0].tagIds).toEqual([port.tagList.find((t) => t.name === 'Projects')!.id])
    await undoEffects(fx, port)
    expect(port.notesList[0].tagIds).toEqual(['p'])
    expect(port.tagList.map((t) => t.name)).toEqual(['Proj'])
  })
  it('gives an overview: tag tree, empty and similar tags, untagged notes; locked notes stay out', async () => {
    const port = fakePort([
      newNote({ id: 'a', title: 'Trip', tagIds: ['t'] }), newNote({ id: 'b', title: 'Loose note' }), newNote({ id: 'l', title: 'Secret', isLocked: true }),
    ], [T('t', 'Travel'), T('t2', 'travels'), T('e', 'Empty')])
    const o = organizeOverview(port)
    expect(o.empty_tags).toEqual(['Empty', 'travels'])
    expect(o.similar_tags).toEqual([['Travel', 'travels']])
    expect(o.untagged.notes.map((n) => n.id)).toEqual(['b'])
    expect(JSON.stringify(o)).not.toContain('Secret')
  })
  it('a plan runs only the steps the user left ticked', async () => {
    const r = await runTool(call('plan_steps', { steps: [{ step: 'Merge Recipe into Cooking', doable: true }, { step: 'Put Work under Life', doable: true }] }), fakePort([]), emptyEffects(), async (x) => { expect(x.pickable).toEqual([true, true]); x.picked = [true, false]; return true }) as { do_now: string[]; user_unticked: string[] }
    expect(r.do_now).toEqual(['Merge Recipe into Cooking'])
    expect(r.user_unticked).toEqual(['Put Work under Life'])
  })
})

describe('AI app actions, v1.60.0 (colour filters, capture screens, meeting notes, export, lock screen)', () => {
  it('filters search_notes by colour including aliases and display names, and rejects unknown colours', () => {
    const port = fakePort([
      newNote({ id: 'y', title: 'Sun', colorKey: 'YELLOW' }),
      newNote({ id: 'c', title: 'Sunset', colorKey: 'CORAL' }),
      newNote({ id: 'g', title: 'Forest', colorKey: 'GREEN' }),
      newNote({ id: 's', title: 'Slate', colorKey: 'GRAY' }),
      newNote({ id: 'l', title: 'Locked yellow', colorKey: 'YELLOW', isLocked: true }),
    ])
    expect(searchNotes(port, { color: 'YELLOW' }).notes.map((n) => n.id)).toEqual(['y'])
    expect(searchNotes(port, { color: 'red' }).notes.map((n) => n.id)).toEqual(['c'])
    expect(searchNotes(port, { color: 'Sage Mist' }).notes.map((n) => n.id)).toEqual(['g'])
    expect(searchNotes(port, { color: 'grey' }).notes.map((n) => n.id)).toEqual(['s'])
    const bad = searchNotes(port, { color: 'neon' }) as { error?: string }
    expect(bad.error).toContain('Unknown colour')
  })

  it('filter_by_color opens the Notes view filtered to a colour and clears it with "all"', async () => {
    const port = fakePort([
      newNote({ id: 'y1', title: 'One', colorKey: 'YELLOW' }),
      newNote({ id: 'y2', title: 'Archived yellow', colorKey: 'YELLOW', isArchived: true }),
      newNote({ id: 'y3', title: 'Locked yellow', colorKey: 'YELLOW', isLocked: true }),
      newNote({ id: 'b1', title: 'Blue', colorKey: 'BLUE' }),
    ])
    const fx = emptyEffects()
    const r = await runTool(call('filter_by_color', { color: 'yellow' }), port, fx) as { color: string; name: string; count: number; opened: string }
    expect(r).toEqual({ color: 'YELLOW', name: 'Buttercream', count: 1, opened: 'notes' })
    expect(fx.colorFilter).toBe('YELLOW')
    expect(fx.screen).toBe('notes')

    const fxClear = emptyEffects()
    const cleared = await runTool(call('filter_by_color', { color: 'all' }), port, fxClear) as { color: string; opened: string }
    expect(cleared).toEqual({ color: 'all', opened: 'notes' })
    expect(fxClear.colorFilter).toBe('')
    expect(fxClear.screen).toBe('notes')

    const badFx = emptyEffects()
    const bad = await runTool(call('filter_by_color', { color: 'ultraviolet' }), port, badFx) as { error?: string }
    expect(bad.error).toContain('Unknown colour')
    expect(badFx.colorFilter).toBeUndefined()
  })

  it('open_capture opens every supported capture flow and rejects unknown actions', async () => {
    const port = fakePort([])
    for (const action of ['photo', 'video', 'scan', 'ocr', 'voice', 'sketch', 'clipboard']) {
      const fx = emptyEffects()
      const r = await runTool(call('open_capture', { action }), port, fx) as { opened: string }
      expect(r.opened).toBe(action)
      expect(fx.capture).toBe(action)
      expect(fx.actions).toHaveLength(1)
    }
    const bad = await runTool(call('open_capture', { action: 'hologram' }), port, emptyEffects()) as { error?: string }
    expect(bad.error).toContain('Unknown capture action')
  })

  it('open_screen supports meeting_notes and import', async () => {
    const port = fakePort([])
    const fx1 = emptyEffects()
    expect(await runTool(call('open_screen', { screen: 'meeting_notes' }), port, fx1)).toEqual({ opened: 'meeting_notes' })
    expect(fx1.screen).toBe('meeting_notes')
    const fx2 = emptyEffects()
    expect(await runTool(call('open_screen', { screen: 'import' }), port, fx2)).toEqual({ opened: 'import' })
    expect(fx2.screen).toBe('import')
  })

  it('export_notes requires user confirmation for exports even after planApproved and counts excluded locked notes', async () => {
    const exported: string[] = []
    const port = {
      ...fakePort([
        newNote({ id: 'a', title: 'Public' }),
        newNote({ id: 'l1', title: 'Vault note', isLocked: true }),
        newNote({ id: 'l2', title: 'Password note', sensitiveKey: 'salt|wrap' }),
        newNote({ id: 'lt', title: 'Trashed locked', isLocked: true, isTrashed: true }),
      ]),
      exportNotes: async (format: 'json_backup' | 'markdown_zip') => { exported.push(format); return `Exported ${format}` },
    }

    // import_keep opens the import screen without confirmation.
    const fxImp = emptyEffects()
    expect(await runTool(call('export_notes', { action: 'import_keep' }), port, fxImp, async () => { throw new Error('should not ask') })).toEqual({ opened: 'import' })
    expect(fxImp.screen).toBe('import')

    // json_backup asks even if planApproved is true; declining prevents export.
    const fxDecline = { ...emptyEffects(), planApproved: true }
    const declined = await runTool(call('export_notes', { action: 'json_backup' }), port, fxDecline, async () => false) as { declined?: boolean }
    expect(declined.declined).toBe(true)
    expect(exported).toEqual([])

    // Approving runs the export.
    const fxJson = emptyEffects()
    const okJson = await runTool(call('export_notes', { action: 'json_backup' }), port, fxJson, async () => true) as { exported: string; result: string }
    expect(okJson).toEqual({ exported: 'json_backup', result: 'Exported json_backup' })

    // markdown_zip reports non-trashed private notes excluded.
    const asked: string[] = []
    const fxMd = emptyEffects()
    const okMd = await runTool(call('export_notes', { action: 'markdown_zip' }), port, fxMd, async (a) => { asked.push(a.lines.join(' ')); return true }) as { exported: string; locked_notes_excluded: number }
    expect(okMd.exported).toBe('markdown_zip')
    expect(okMd.locked_notes_excluded).toBe(2)
    expect(asked[0]).toContain('2 locked notes are left out')
    expect(exported).toEqual(['json_backup', 'markdown_zip'])
  })

  it('lock_screen explains phone-only limit on web, blocks private notes even when unlocked, asks before pinning, and supports undo', async () => {
    // Web default: supportsLockScreen is absent/false.
    const webPort = fakePort([newNote({ id: 'a', title: 'Groceries' })])
    for (const action of ['list', 'pin', 'unpin']) {
      const r = await runTool(call('lock_screen', { action, id: 'a' }), webPort, emptyEffects()) as { error?: string }
      expect(r.error).toContain('Android phones')
    }

    // Simulated Android lock-screen capable port, even with canUsePrivate = true!
    const pinnedSet = new Set<string>(['already'])
    const base = fakePort([
      newNote({ id: 'ok', title: 'Groceries' }),
      Object.assign(newNote({ id: 'already', title: 'Gate code' }), { pinnedToLockScreen: true }),
      newNote({ id: 'vault', title: 'Bank PIN', isLocked: true }),
      newNote({ id: 'sens', title: 'Diary', sensitiveKey: 's|k' }),
      newNote({ id: 'trash', title: 'Old', isTrashed: true }),
    ])
    const phonePort = {
      ...base,
      notes: () => base.notesList.map((n) => Object.assign({}, n, { pinnedToLockScreen: pinnedSet.has(n.id) })),
      canUsePrivate: () => true,
      supportsLockScreen: () => true,
      setLockScreen: async (id: string, pinned: boolean) => { if (pinned) pinnedSet.add(id); else pinnedSet.delete(id) },
    }

    const listed = await runTool(call('lock_screen', { action: 'list' }), phonePort, emptyEffects()) as { count: number; notes: { id: string }[] }
    expect(listed.count).toBe(1)
    expect(listed.notes.map((n) => n.id)).toEqual(['already'])

    // Hard security check: private notes can NEVER be pinned to the lock screen.
    expect((await runTool(call('lock_screen', { action: 'pin', id: 'vault' }), phonePort, emptyEffects()) as { error?: string }).error).toContain("can't be shown on the lock screen")
    expect((await runTool(call('lock_screen', { action: 'pin', id: 'sens' }), phonePort, emptyEffects()) as { error?: string }).error).toContain("can't be shown on the lock screen")
    expect((await runTool(call('lock_screen', { action: 'pin', id: 'trash' }), phonePort, emptyEffects()) as { error?: string }).error).toContain('trash')
    expect(pinnedSet.has('vault')).toBe(false)
    expect(pinnedSet.has('sens')).toBe(false)

    // Pin requires confirmation; declining leaves it unpinned.
    const declined = await runTool(call('lock_screen', { action: 'pin', id: 'ok' }), phonePort, emptyEffects(), async () => false) as { declined?: boolean }
    expect(declined.declined).toBe(true)
    expect(pinnedSet.has('ok')).toBe(false)

    // Approving pins it, and Undo takes it back off the lock screen.
    const fxPin = emptyEffects()
    const pinned = await runTool(call('lock_screen', { action: 'pin', id: 'ok' }), phonePort, fxPin, async () => true) as { pinned: boolean }
    expect(pinned.pinned).toBe(true)
    expect(pinnedSet.has('ok')).toBe(true)
    await undoEffects(fxPin, phonePort)
    expect(pinnedSet.has('ok')).toBe(false)

    // Unpinning removes it, and Undo puts it back.
    const fxUnpin = emptyEffects()
    const unpinned = await runTool(call('lock_screen', { action: 'unpin', id: 'already' }), phonePort, fxUnpin) as { pinned: boolean }
    expect(unpinned.pinned).toBe(false)
    expect(pinnedSet.has('already')).toBe(false)
    await undoEffects(fxUnpin, phonePort)
    expect(pinnedSet.has('already')).toBe(true)
  })

  it('text_cleanup runs all cleanup and calculation actions with Undo, and open_screen supports tasks', async () => {
    const port = fakePort([
      newNote({ id: 'n1', title: 'List', body: 'zebra\napple\nApple\n\n\nbanana' }),
      newNote({ id: 'm1', title: 'Budget', body: 'Dinner: 120 + 45 =\n10 km to miles' }),
      newNote({ id: 'l1', title: 'Secret', body: 'b\na', isLocked: true }),
    ])
    const fxScreen = emptyEffects()
    expect(await runTool(call('open_screen', { screen: 'tasks' }), port, fxScreen)).toEqual({ opened: 'tasks' })
    expect(fxScreen.screen).toBe('tasks')

    const fxClean = emptyEffects()
    await runTool(call('text_cleanup', { id: 'n1', action: 'deduplicate_lines' }), port, fxClean)
    await runTool(call('text_cleanup', { id: 'n1', action: 'sort_lines' }), port, fxClean)
    await runTool(call('text_cleanup', { id: 'n1', action: 'to_tasks' }), port, fxClean)
    expect(port.notesList.find((n) => n.id === 'n1')!.body).toBe('- [ ] apple\n- [ ] banana\n- [ ] zebra')
    await undoEffects(fxClean, port)
    expect(port.notesList.find((n) => n.id === 'n1')!.body).toBe('zebra\napple\nApple\n\n\nbanana')

    const fxCalc = emptyEffects()
    const calc = await runTool(call('text_cleanup', { id: 'm1', action: 'calculate' }), port, fxCalc) as { calculated: number }
    expect(calc.calculated).toBe(2)
    expect(port.notesList.find((n) => n.id === 'm1')!.body).toBe('Dinner: 120 + 45 = 165\n10 km to miles = 6.2137 mi')
    await undoEffects(fxCalc, port)
    expect(port.notesList.find((n) => n.id === 'm1')!.body).toBe('Dinner: 120 + 45 =\n10 km to miles')

    // Private notes stay refused.
    expect((await runTool(call('text_cleanup', { id: 'l1', action: 'sort_lines' }), port, emptyEffects()) as { error?: string }).error).toContain('locked')
  })
})
