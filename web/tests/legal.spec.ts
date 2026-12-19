import { expect, test } from '@playwright/test'
import { fresh } from './helpers'

// The privacy policy and terms are plain pages next to the app (Google's OAuth consent screen links
// to them), linked from Settings → About and the menu.

test('privacy policy and terms are served and linked from Settings', async ({ page }) => {
  for (const [path, heading] of [['privacy.html', 'Privacy policy'], ['terms.html', 'Terms of service']]) {
    const res = await page.goto(path)
    expect(res?.status()).toBe(200)
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(heading)
  }
  await page.goto('privacy.html')
  await expect(page.getByText(/Limited Use requirements/)).toBeVisible()

  await fresh(page)
  await page.goto('#/settings')
  const links = page.getByTestId('legal-links')
  await expect(links.getByRole('link', { name: 'Privacy policy' })).toHaveAttribute('href', './privacy.html')
  await expect(links.getByRole('link', { name: 'Terms of service' })).toHaveAttribute('href', './terms.html')
})
