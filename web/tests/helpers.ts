import { expect, type Page, type TestInfo } from '@playwright/test'

/** Opens the app; on a first launch, answers the sign-in screen with "Use without an account". */
export async function fresh(page: Page) {
  await page.goto('./')
  const skip = page.getByTestId('skip-sign-in')
  await expect(skip.or(page.getByTestId('take-note'))).toBeVisible()
  if (await skip.isVisible()) await skip.click()
  await expect(page.getByTestId('take-note')).toBeVisible()
}

/** Waits for dialogs/editor animations so screenshots and layout checks see the settled UI. */
export async function settle(page: Page) {
  await page.evaluate(() => document.fonts.ready)
  await page.waitForTimeout(250)
}

export async function newTextNote(page: Page, title: string, body: string) {
  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill(title)
  await page.getByTestId('editor-body').fill(body)
  await page.getByTestId('mode-read').click()
  await page.getByTestId('editor-back').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
}

export function card(page: Page, text: string) {
  return page.getByTestId('note-card').filter({ hasText: text })
}

/** A tiny PNG, so tests don't need image files on disk. */
export function pngBuffer(): Buffer {
  return Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAKklEQVR4nGP8z4AKGBkY/jMwMDCiCzAxoAKmQQUYGRkZ0QWYGNABE4QDAMm1AQ8nN4wRAAAAAElFTkSuQmCC',
    'base64',
  )
}

/**
 * Layout checks run on every screen of the visual tour:
 *  - the page never scrolls sideways (wide content must scroll inside its own container),
 *  - no visible control sits partly off-screen unless it is inside a scroll container,
 *  - no button or chip clips its label without an ellipsis,
 *  - no two controls in the same toolbar overlap.
 */
export async function checkLayout(page: Page, where: string) {
  const problems = await page.evaluate(() => {
    const out: string[] = []
    const vw = document.documentElement.clientWidth
    if (document.documentElement.scrollWidth > vw + 1) out.push(`page scrolls sideways: ${document.documentElement.scrollWidth} > ${vw}`)
    const visible = (el: Element) => {
      const r = el.getBoundingClientRect()
      const cs = getComputedStyle(el)
      return r.width > 0 && r.height > 0 && cs.visibility !== 'hidden' && cs.display !== 'none' && Number(cs.opacity) > 0.05
    }
    const scrollParent = (el: Element): Element | null => {
      let p = el.parentElement
      while (p && p !== document.body) {
        const cs = getComputedStyle(p)
        if (/(auto|scroll)/.test(cs.overflowX) && p.scrollWidth > p.clientWidth) return p
        if (/(auto|scroll)/.test(cs.overflowY) && p.scrollHeight > p.clientHeight) return p
        p = p.parentElement
      }
      return null
    }
    const name = (el: Element) => (el.getAttribute('aria-label') || el.textContent || el.tagName).trim().slice(0, 40)
    const controls = [...document.querySelectorAll('button, a[href], input:not([type=hidden]), select, textarea, .chip, .badge')].filter(visible)
    for (const el of controls) {
      const r = el.getBoundingClientRect()
      if ((r.left < -1 || r.right > vw + 1) && !scrollParent(el)) out.push(`off-screen: "${name(el)}" (${Math.round(r.left)}..${Math.round(r.right)})`)
      if (el.matches('button, .chip, .btn') && !el.matches('.md-note-link')) {
        const cs = getComputedStyle(el)
        const clips = el.scrollWidth > el.clientWidth + 2 && cs.overflowX !== 'visible'
        const ell = [el, ...el.querySelectorAll('*')].some((x) => getComputedStyle(x).textOverflow === 'ellipsis')
        if (clips && !ell) out.push(`clipped label: "${name(el)}" (${el.scrollWidth} > ${el.clientWidth})`)
      }
    }
    for (const bar of document.querySelectorAll('.topbar, .editor-top-inner, .editor-tools, .format-bar, .chips, .capture, .selbar, .row, .dialog footer, .note-meta, .card-meta')) {
      if (!visible(bar)) continue
      const kids = [...bar.children].filter(visible)
      for (let i = 0; i < kids.length; i++) for (let j = i + 1; j < kids.length; j++) {
        const a = kids[i].getBoundingClientRect(), b = kids[j].getBoundingClientRect()
        const ox = Math.min(a.right, b.right) - Math.max(a.left, b.left)
        const oy = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top)
        if (ox > 2 && oy > 2) out.push(`overlap in ${bar.className.split(' ')[0]}: "${name(kids[i])}" / "${name(kids[j])}"`)
      }
    }
    return [...new Set(out)]
  })
  expect(problems, `layout problems on ${where}`).toEqual([])
}

export async function shot(page: Page, info: TestInfo, name: string) {
  await settle(page)
  await checkLayout(page, name)
  await page.screenshot({ path: `screenshots/${info.project.name}/${name}.png` })
}
