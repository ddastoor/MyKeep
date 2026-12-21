import AxeBuilder from '@axe-core/playwright'
import { expect, test } from '@playwright/test'
import { fresh, newTextNote, settle } from './helpers'

// Accessibility pass: axe-core (WCAG 2.1 A and AA, including colour contrast) on the main screens,
// in light and dark themes. Serious and critical problems fail the test. Runs once, on desktop;
// the visual tour covers the other screen sizes and large text.
const SCREENS = ['notes', 'archive', 'trash', 'tags', 'templates', 'vault', 'settings', 'sync', 'import', 'meeting_notes', 'tasks', 'ai', 'stats', 'habits', 'recent']

for (const scheme of ['light', 'dark'] as const) {
  test(`main screens pass axe accessibility checks (${scheme})`, async ({ page }, info) => {
    test.skip(info.project.name !== 'desktop', 'Runs once, on desktop')
    test.setTimeout(180_000)
    await page.emulateMedia({ colorScheme: scheme })
    await fresh(page)
    await newTextNote(page, 'Groceries', 'Milk, eggs and bread')
    const problems: string[] = []
    for (const screen of SCREENS) {
      await page.goto(`./#/${screen}`)
      await settle(page)
      const r = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
      for (const v of r.violations.filter((x) => x.impact === 'serious' || x.impact === 'critical')) {
        problems.push(`${screen}: ${v.id} (${v.impact}) ${v.help}\n    ${v.nodes.slice(0, 4).map((n) => n.target.join(' ')).join('\n    ')}`)
      }
    }
    expect(problems, problems.join('\n')).toEqual([])
  })
}
