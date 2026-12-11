import { expect, test, type Route } from '@playwright/test';

/**
 * Journey: sign in with MFA (Req 19.1, 20.1). Runs against the real SPA with the
 * backend replaced by route mocks, so it needs neither a server nor a database.
 *
 * The mock mirrors the server contract in `src/lib/auth-api.ts`:
 *   GET  /auth/session -> 401 until login succeeds, then the Session
 *   POST /auth/login   -> MFA_REQUIRED without a code, AUTHENTICATED with the right code
 */
const VALID_CODE = '123456';

const SESSION = {
  user: { id: 'u-1', displayName: 'Asha Admin', email: 'asha@example.com' },
  roles: ['SOCIETY_ADMIN'],
  permissions: [],
  society: { id: 's-1', name: 'Palm Residency' },
  platformAdmin: false,
  mfaEnrollmentRequired: false,
};

function json(route: Route, status: number, body: unknown): Promise<void> {
  return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });
}

test.describe('sign in with MFA', () => {
  test.beforeEach(async ({ page }) => {
    let signedIn = false;

    // Catch-all first (later registrations win): any other API call returns an empty page.
    await page.route('**/api/v1/**', (route) =>
      json(route, 200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }),
    );
    await page.route('**/api/v1/auth/csrf', (route) => route.fulfill({ status: 204 }));
    await page.route('**/api/v1/auth/session', (route) =>
      signedIn ? json(route, 200, SESSION) : json(route, 401, { status: 401, title: 'Unauthorized' }),
    );
    await page.route('**/api/v1/auth/login', async (route) => {
      const body = route.request().postDataJSON() as { mfaCode?: string };
      if (!body.mfaCode) {
        return json(route, 200, { status: 'MFA_REQUIRED' });
      }
      if (body.mfaCode !== VALID_CODE) {
        return json(route, 401, { status: 401, title: 'Unauthorized' });
      }
      signedIn = true;
      return json(route, 200, { status: 'AUTHENTICATED', session: SESSION });
    });
  });

  test('asks for an authentication code, rejects a wrong one, then signs in', async ({ page }) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { name: /sign in/i })).toBeVisible();

    await page.getByLabel('Email').fill('asha@example.com');
    await page.getByLabel('Password').fill('correct horse battery staple');
    await page.getByRole('button', { name: 'Sign in' }).click();

    // Step 2: the code field appears, focused, and the credentials are locked.
    const code = page.getByLabel('Authentication code');
    await expect(code).toBeFocused();

    await code.fill('000000');
    await page.getByRole('button', { name: /verify and sign in/i }).click();
    await expect(page.getByText(/that code was not accepted/i)).toBeVisible();

    await code.fill(VALID_CODE);
    await page.getByRole('button', { name: /verify and sign in/i }).click();

    // Signed in: the sign-in screen is gone and the role-aware navigation renders.
    await expect(page.getByRole('heading', { name: /sign in/i })).toBeHidden();
    await expect(page.getByRole('link', { name: 'Overview' }).first()).toBeVisible();
  });
});
