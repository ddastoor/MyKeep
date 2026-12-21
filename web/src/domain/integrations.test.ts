import { describe, expect, it } from 'vitest'
import {
  MEETING_LOOK_AHEAD_MS,
  MEETING_LOOK_BACK_MS,
  buildMeetingDraft,
  cleanCalendarDescription,
  meetingStatus,
  rankMeetingEvents,
  type MeetingEvent,
} from './integrations'

const NOW = new Date(2026, 4, 10, 10, 0, 0).getTime()
const MIN = 60_000
const HOUR = 60 * MIN

function ev(partial: Partial<MeetingEvent> = {}): MeetingEvent {
  return {
    eventId: 'e1',
    title: 'Design Review',
    startMillis: NOW + 30 * MIN,
    endMillis: NOW + 90 * MIN,
    location: 'Room 4B',
    description: 'Review prototypes\n- Finalise icons',
    attendees: ['Maya Patel', 'Sam Chen'],
    ...partial,
  }
}

describe('meeting notes from Calendar (1:1 with Android MeetingNotesFromCalendar.kt)', () => {
  it('uses the same 2h look-back and 12h look-ahead window as Android', () => {
    expect(MEETING_LOOK_BACK_MS).toBe(2 * HOUR)
    expect(MEETING_LOOK_AHEAD_MS).toBe(12 * HOUR)
  })

  it('classifies exact boundary timestamps as NOW, UP NEXT, and JUST ENDED', () => {
    expect(meetingStatus(ev({ startMillis: NOW, endMillis: NOW + 30 * MIN }), NOW)).toBe('NOW')
    expect(meetingStatus(ev({ startMillis: NOW - 30 * MIN, endMillis: NOW + 1 }), NOW)).toBe('NOW')
    expect(meetingStatus(ev({ startMillis: NOW + 1, endMillis: NOW + 30 * MIN }), NOW)).toBe('UP NEXT')
    expect(meetingStatus(ev({ startMillis: NOW - 60 * MIN, endMillis: NOW }), NOW)).toBe('JUST ENDED')
    expect(meetingStatus(ev({ startMillis: NOW - 90 * MIN, endMillis: NOW - 30 * MIN }), NOW)).toBe('JUST ENDED')
  })

  it('ranks ongoing (start desc), then upcoming (start asc), then ended (end desc), deduplicating same (eventId, startMillis)', () => {
    const events: MeetingEvent[] = [
      ev({ eventId: 'ended-old', startMillis: NOW - 110 * MIN, endMillis: NOW - 50 * MIN }),
      ev({ eventId: 'ended-recent', startMillis: NOW - 60 * MIN, endMillis: NOW - 5 * MIN }),
      ev({ eventId: 'upcoming-later', startMillis: NOW + 120 * MIN, endMillis: NOW + 180 * MIN }),
      ev({ eventId: 'upcoming-soon', startMillis: NOW + 15 * MIN, endMillis: NOW + 45 * MIN }),
      ev({ eventId: 'ongoing-earlier', startMillis: NOW - 45 * MIN, endMillis: NOW + 15 * MIN }),
      ev({ eventId: 'ongoing-later', startMillis: NOW - 10 * MIN, endMillis: NOW + 50 * MIN }),
      // Duplicate of ongoing-later with identical (eventId, startMillis) must be dropped.
      ev({ eventId: 'ongoing-later', title: 'Duplicate copy', startMillis: NOW - 10 * MIN, endMillis: NOW + 50 * MIN }),
      // Same eventId at a different startMillis (recurring instance) must be kept.
      ev({ eventId: 'upcoming-soon', title: 'Second recurring slot', startMillis: NOW + 180 * MIN, endMillis: NOW + 210 * MIN }),
    ]
    const ranked = rankMeetingEvents(events, NOW)
    expect(ranked.map((e) => `${e.eventId}@${e.startMillis}`)).toEqual([
      `ongoing-later@${NOW - 10 * MIN}`,
      `ongoing-earlier@${NOW - 45 * MIN}`,
      `upcoming-soon@${NOW + 15 * MIN}`,
      `upcoming-later@${NOW + 120 * MIN}`,
      `upcoming-soon@${NOW + 180 * MIN}`,
      `ended-recent@${NOW - 60 * MIN}`,
      `ended-old@${NOW - 110 * MIN}`,
    ])
    // First occurrence wins on deduplication.
    expect(ranked[0].title).toBe('Design Review')
  })

  it('builds a full Markdown meeting draft with attendees, agenda bullets, decisions and action items', () => {
    const draft = buildMeetingDraft(ev({
      title: '  Q4 Roadmap Sync  ',
      location: '  Glass Room 2  ',
      attendees: ['Alice', '  ', 'Bob', 'Alice'],
      description: 'Review KPIs\n- Confirm dates\n* Check budget\n\n',
    }))
    expect(draft.title).toBe('Meeting — Q4 Roadmap Sync')
    expect(draft.body).toContain('**When:** ')
    expect(draft.body).toContain('**Where:** Glass Room 2')
    expect(draft.body).toContain('## Attendees\n- Alice\n- Bob')
    expect(draft.body).toContain('## Agenda\n- Review KPIs\n- Confirm dates\n* Check budget')
    expect(draft.body).toContain('## Notes\n\n## Decisions\n- \n\n## Action items\n- [ ] ')
  })

  it('handles blank title, location, attendees, and HTML calendar descriptions cleanly', () => {
    const draft = buildMeetingDraft(ev({
      title: '   ',
      location: '   ',
      attendees: [],
      description: '<p>Discuss <b>launch</b> &amp; QA</p><br><ul><li>Sign-off&nbsp;checklist</li></ul>',
    }))
    expect(draft.title).toBe('Meeting — Meeting')
    expect(draft.body).not.toContain('**Where:**')
    expect(draft.body).toContain('## Attendees\n- ')
    expect(draft.body).toContain('## Agenda\n- Discuss launch & QA\n- Sign-off checklist')

    const emptyAgenda = buildMeetingDraft(ev({ description: '   \n  ' }))
    expect(emptyAgenda.body).toContain('## Agenda\n- ')
  })

  it('leaves plain-text descriptions untouched in cleanCalendarDescription', () => {
    expect(cleanCalendarDescription('Line 1\nLine 2')).toBe('Line 1\nLine 2')
    expect(cleanCalendarDescription('')).toBe('')
  })
})
