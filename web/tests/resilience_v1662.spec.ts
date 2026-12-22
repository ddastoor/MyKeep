import { expect, test } from '@playwright/test'
import { fresh } from './helpers'

test.use({ serviceWorkers: 'block' })

test('Duplicates screen loads cleanly and recovers instead of blanking if a lazy chunk 404s', async ({ page }) => {
  // Register route BEFORE fresh() so the service worker precache does not bypass the simulated 404.
  let failedOnce = false
  await page.route(/\/assets\/screens-.*\.js/, async (route) => {
    if (!failedOnce) {
      failedOnce = true
      await route.fulfill({ status: 404, contentType: 'text/plain', body: 'Not Found' })
      return
    }
    await route.continue()
  })

  await fresh(page)
  await page.goto('./#/duplicates')

  // lazyRetry / vite:preloadError automatically reloads once and renders Duplicates cleanly (never a blank page!).
  await expect(page.getByRole('heading', { name: 'Duplicates & merges' })).toBeVisible({ timeout: 10_000 })
  await expect(page.getByTestId('duplicates-tab')).toBeVisible()
  await expect(page.getByTestId('merge-suggestions-tab')).toBeVisible()
})

test('If a lazy chunk stays unavailable (offline), ErrorBoundary shows a friendly recovery panel instead of a blank screen', async ({ page }) => {
  // Block screens chunk permanently BEFORE fresh() so sw.js cannot precache it.
  await page.route(/\/assets\/screens-.*\.js/, (route) => route.fulfill({ status: 404, contentType: 'text/plain', body: 'Not Found' }))

  await fresh(page)
  // Pre-set the reload cooldown so ErrorBoundary renders its fallback UI instead of triggering a reload.
  await page.evaluate(() => sessionStorage.setItem('mykeep-chunk-reload-ts', String(Date.now())))

  await page.goto('./#/duplicates')
  await expect(page.getByTestId('error-boundary')).toBeVisible({ timeout: 10_000 })
  await expect(page.getByTestId('error-boundary')).toContainText('MyKeep was just updated')
  await expect(page.getByTestId('error-reload')).toBeVisible()

  // Clicking "Back to Notes" recovers immediately without even needing a full reload!
  await page.getByTestId('error-go-home').click()
  await expect(page.getByTestId('take-note')).toBeVisible()
})
