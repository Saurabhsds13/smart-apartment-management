import { expect, test, type Locator, type Page } from '@playwright/test';

/**
 * Opt-in MVP journeys against a running stack (Req 19.1, 20.1).
 *
 * These specs need a real backend, so they are skipped unless `E2E_BASE_URL` is set
 * (which also stops Playwright from starting the local dev server; see
 * `playwright.config.ts`). They never run in `npm test` (Vitest excludes `e2e/`).
 *
 * Required environment:
 *   E2E_BASE_URL         origin serving the SPA and the same-origin /api/v1
 *   E2E_ADMIN_EMAIL      society admin (or equivalent) in a seeded society
 *   E2E_ADMIN_PASSWORD
 *   E2E_ADMIN_MFA_CODE   optional; a current TOTP code if the account has MFA
 *
 * Seed data the journeys assume: at least one building with one flat, an active
 * charge rule, and one active facility. Records created here use unique,
 * timestamped values so reruns do not collide (payment references must be unique).
 */
// The e2e project does not pull in @types/node; declare only what is read here.
declare const process: { env: Record<string, string | undefined> };

const BASE_URL = process.env.E2E_BASE_URL;
const EMAIL = process.env.E2E_ADMIN_EMAIL ?? '';
const PASSWORD = process.env.E2E_ADMIN_PASSWORD ?? '';
const MFA_CODE = process.env.E2E_ADMIN_MFA_CODE ?? '';

test.skip(!BASE_URL || !EMAIL || !PASSWORD, 'Set E2E_BASE_URL, E2E_ADMIN_EMAIL and E2E_ADMIN_PASSWORD to run live journeys.');

const RUN_ID = Date.now().toString(36);

async function signIn(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByLabel('Email').fill(EMAIL);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();

  const code = page.getByLabel('Authentication code');
  if (await code.isVisible({ timeout: 3_000 }).catch(() => false)) {
    expect(MFA_CODE, 'account requires MFA: set E2E_ADMIN_MFA_CODE').not.toBe('');
    await code.fill(MFA_CODE);
    await page.getByRole('button', { name: /verify and sign in/i }).click();
  }
  await expect(page.getByRole('heading', { name: /sign in/i })).toBeHidden();
}

/** Picks the first real option of a select once the server has populated it. */
async function pickFirstOption(select: Locator): Promise<void> {
  await expect.poll(async () => select.locator('option').count()).toBeGreaterThan(1);
  await select.selectOption({ index: 1 });
}

/** Chooses a building, then a flat, in a dialog that uses the shared target selects. */
async function pickBuildingAndFlat(dialog: Locator): Promise<void> {
  await pickFirstOption(dialog.getByLabel('Building'));
  await pickFirstOption(dialog.getByLabel('Flat'));
}

test.describe.configure({ mode: 'serial' });

test.describe('MVP journeys (live stack)', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page);
  });

  test('sign in lands on the role-aware shell', async ({ page }) => {
    await expect(page.getByRole('navigation').first()).toBeVisible();
    await expect(page.getByRole('main')).toBeVisible();
  });

  test('raise a maintenance request', async ({ page }) => {
    await page.goto('/maintenance');
    await page.getByRole('button', { name: 'Raise request' }).click();

    const dialog = page.getByRole('dialog', { name: /raise a maintenance request/i });
    await pickBuildingAndFlat(dialog);
    await dialog.getByLabel('What needs fixing?').fill(`E2E ${RUN_ID}: kitchen tap is leaking`);
    await dialog.getByRole('button', { name: 'Raise request' }).click();

    await expect(dialog).toBeHidden();
    await expect(page.getByText(`E2E ${RUN_ID}`).first()).toBeVisible();
  });

  test('generate invoices for the current month', async ({ page }) => {
    await page.goto('/billing/invoices');
    await page.getByRole('button', { name: 'Run invoicing' }).click();

    const confirm = page.getByRole('alertdialog').or(page.getByRole('dialog', { name: /run invoicing for/i }));
    await confirm.getByRole('button', { name: 'Run invoicing' }).click();

    // Either a fresh run or an idempotent re-run reports an outcome for the month (Req 8.x).
    await expect(page.getByRole('alert').or(page.getByRole('status')).first()).toBeVisible();
  });

  test('record a payment and open its receipt', async ({ page }) => {
    const reference = `E2E-${RUN_ID}`;
    await page.goto('/billing/payments');
    await page.getByRole('button', { name: 'Record payment' }).click();

    const dialog = page.getByRole('dialog', { name: /record a payment/i });
    await pickBuildingAndFlat(dialog);
    await dialog.getByLabel('Payment reference').fill(reference);
    await dialog.getByLabel('Amount (\u20B9)').fill('100.00');
    await dialog.getByRole('button', { name: 'Record payment' }).click();

    await expect(dialog).toBeHidden();
    await page.getByRole('link', { name: reference }).click();
    await expect(page.getByRole('heading', { name: new RegExp(`Receipt ${reference}`) })).toBeVisible();
  });

  test('book a facility', async ({ page }) => {
    await page.goto('/facilities');
    await page.getByRole('button', { name: 'Book' }).first().click();

    const dialog = page.getByRole('dialog', { name: /^book /i });
    await pickBuildingAndFlat(dialog);

    // A date well ahead of today avoids same-day cut-offs and other bookings; the time is
    // randomised within the run so repeated runs rarely collide on the same slot.
    const date = new Date(Date.now() + 45 * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
    const hour = 8 + (Date.now() % 12);
    await dialog.getByLabel('Date (IST)').fill(date);
    await dialog.getByLabel('Start time (IST)').fill(`${String(hour).padStart(2, '0')}:00`);
    await dialog.getByLabel('Attendees').fill('2');
    await dialog.getByRole('button', { name: 'Request booking' }).click();

    await expect(dialog).toBeHidden();
    await page.goto('/bookings');
    await expect(page.getByRole('table')).toBeVisible();
  });

  test('record a visitor entry and exit', async ({ page }) => {
    const visitor = `E2E Visitor ${RUN_ID}`;
    await page.goto('/visitors');
    await page.getByRole('button', { name: 'Record entry' }).click();

    const dialog = page.getByRole('dialog', { name: /record visitor entry/i });
    await dialog.getByLabel('Visitor name').fill(visitor);
    await pickBuildingAndFlat(dialog);
    await dialog.getByRole('button', { name: 'Record entry' }).click();
    await expect(dialog).toBeHidden();

    // The entry may wait for a resident's approval; exit is offered once the visitor is inside.
    const exit = page.getByRole('button', { name: `Record exit for ${visitor}` });
    if (await exit.isVisible({ timeout: 5_000 }).catch(() => false)) {
      await exit.click();
      await page.getByRole('alertdialog').or(page.getByRole('dialog', { name: /record this visitor/i }))
        .getByRole('button', { name: 'Record exit' })
        .click();
    }
    await expect(page.getByText(visitor).first()).toBeVisible();
  });
});
