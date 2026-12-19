import type { NoteTemplate } from '../model'

const list = (items: string[]) => JSON.stringify(items.map((text) => ({ text, isChecked: false, indentLevel: 0 })))

// Same starter templates as NotesRepository.ensureBuiltInTemplatesSeeded on Android.
export const BUILT_IN_TEMPLATES: NoteTemplate[] = [
  {
    id: 'tpl_meeting', name: 'Editorial Meeting Notes', description: 'Structured agenda, attendees, decisions & follow-up actions.',
    category: 'Work', defaultTitle: 'Meeting — ',
    defaultBody: '## Agenda\n- Topic 1\n- Topic 2\n\n## Key Decisions\n> Capture clear decisions here.\n\n## Action Items\n- [ ] Owner: Next step',
    defaultNoteType: 'TEXT', defaultChecklistJson: '[]', defaultColorKey: 'BLUE', isBuiltIn: true,
  },
  {
    id: 'tpl_groceries', name: 'Reusable Weekly Groceries', description: 'Resettable checklist — use Uncheck All every weekend.',
    category: 'Home', defaultTitle: 'Weekly Groceries', defaultBody: '', defaultNoteType: 'CHECKLIST',
    defaultChecklistJson: list(['Fresh produce & greens', 'Coffee beans & oat milk', 'Sourdough bread', 'Olive oil & pantry staples']),
    defaultColorKey: 'GREEN', isBuiltIn: true,
  },
  {
    id: 'tpl_packing', name: 'Trip Packing Checklist', description: 'Essentials grouped so nothing gets left behind.',
    category: 'Travel', defaultTitle: 'Packing List — ', defaultBody: '', defaultNoteType: 'CHECKLIST',
    defaultChecklistJson: list(['Passport & boarding passes', 'Chargers & universal adapter', 'Medications & toiletries', 'Light rain jacket']),
    defaultColorKey: 'ORANGE', isBuiltIn: true,
  },
  {
    id: 'tpl_standup', name: 'Daily Standup Log', description: 'Quick Yesterday / Today / Blockers Markdown template.',
    category: 'Work', defaultTitle: 'Daily Standup',
    defaultBody: '### Yesterday\n- Completed core deliverable\n\n### Today\n- Focus milestone\n\n### Blockers\n- None',
    defaultNoteType: 'TEXT', defaultChecklistJson: '[]', defaultColorKey: 'YELLOW', isBuiltIn: true,
  },
  {
    id: 'tpl_snippet', name: 'Quick-Copy Reference Card', description: 'Store Wi-Fi, addresses, or code snippets with 1-tap copy.',
    category: 'Reference', defaultTitle: 'Quick Reference',
    defaultBody: 'Useful commands or info:\n\n```\n# Paste snippet here for 1-tap copy in READ mode\n```',
    defaultNoteType: 'TEXT', defaultChecklistJson: '[]', defaultColorKey: 'PURPLE', isBuiltIn: true,
  },
]
