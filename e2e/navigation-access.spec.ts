import {expect, test} from '@playwright/test';
import {FIXTURE_CHAPTER, FIXTURE_MODEL, FIXTURE_QUIZ, expectBlockedTeacherRoute, loginAsStudent, loginAsTeacher} from './helpers';
import {listingRow, searchListing} from './quiz-helpers';

/**
 * Routes, sign-in and sign-out, documentation by role, the model download endpoint and request ids.
 *
 * Acceptance criteria for zlesak/mish#9 (rules NAV-*, AUTH-*, DOC-*, FILE-* of
 * mish/docs/domain-rules.md). The download checks talk HTTP to the endpoint the 3D viewer uses; there
 * is no screen for them, but the contract is the same for any interface.
 */

test('NAV-004: a detail route without an id forwards to its listing', async ({page}) => {
  await loginAsStudent(page);
  for (const [route, listing] of [
    ['/chapter', /\/chapters$/],
    ['/model', /\/models$/],
    ['/quiz', /\/quizes$/],
    ['/playQuiz', /\/quizes$/],
    ['/quiz-result/neexistuje', /\/quizes$/],
  ] as const) {
    await page.goto(route);
    await expect(page, `${route} should forward`).toHaveURL(listing);
  }
});

test('AUTH-017, AUTH-018: the start page and the accessibility statement are public, the rest asks to sign in', async ({page}) => {
  await page.goto('/accessibility');
  await expect(page).toHaveURL(/\/accessibility$/);
  await expect(page.getByRole('heading', {level: 1})).toBeVisible();

  await page.goto('/');
  await expect(page.getByRole('button', {name: 'Přihlásit se'})).toBeVisible();

  for (const route of ['/chapters', '/models', '/quizes', '/quizes-results', '/documentation']) {
    await page.goto(route);
    await expect(page.getByRole('heading', {name: /sign in to your account/i}), `${route} should ask to sign in`).toBeVisible();
  }
});

test('AUTH-019: only health and sign-out answer without a session; model files do not', async ({playwright, baseURL}) => {
  const anonymous = await playwright.request.newContext({baseURL, ignoreHTTPSErrors: true});
  const health = await anonymous.get('/actuator/health', {maxRedirects: 0});
  expect(health.status()).toBe(200);

  const logout = await anonymous.get('/custom-logout', {maxRedirects: 0});
  expect([401, 403]).not.toContain(logout.status());

  const download = await anonymous.get('/api/model/download/6a6b821c95b2ddc6bb4aa8d1', {maxRedirects: 0});
  expect(download.status()).toBe(302);
  expect(download.headers()['location']).toContain('/oauth2/authorization/');
  await anonymous.dispose();
});

test('a forged Host header does not steer the addresses Keycloak advertises', async ({playwright, baseURL}) => {
  // Whoever controls these addresses receives the authorization code and the client secret. This checks
  // the stack as a whole: the gateway replaces the forged headers, so Keycloak never sees them. That
  // Keycloak would not follow them either is up to KC_HOSTNAME and KC_HOSTNAME_BACKCHANNEL_DYNAMIC in
  // infra/docker-compose.yml, which gateway-config.test.ts guards.
  const anonymous = await playwright.request.newContext({baseURL, ignoreHTTPSErrors: true});
  const response = await anonymous.get('/auth/realms/mock-realm/.well-known/openid-configuration', {
    headers: {Host: 'evil.example', 'X-Forwarded-Host': 'evil.example'},
  });
  expect(response.status()).toBe(200);
  const discovery = await response.json();
  const keycloak = new URL('/auth/', baseURL).href;
  for (const key of ['issuer', 'authorization_endpoint', 'token_endpoint', 'jwks_uri', 'userinfo_endpoint']) {
    expect(discovery[key].slice(0, keycloak.length), key).toBe(keycloak);
  }
  await anonymous.dispose();
});

// Every way a request can claim another address. The gateway replaces or drops all of them
// (infra/nginx/nginx.conf), so what it redirects to depends on EXTERNAL_BASE_URL alone.
const FORGED_ADDRESSES: Record<string, Record<string, string>> = {
  'no forged header': {},
  'Host': {Host: 'evil.example'},
  'Forwarded': {Forwarded: 'host=evil.example;proto=http'},
  'X-Forwarded-Host, -Port and -Proto': {
    'X-Forwarded-Host': 'evil.example', 'X-Forwarded-Port': '444', 'X-Forwarded-Proto': 'http',
  },
  'X-Forwarded-Prefix': {'X-Forwarded-Prefix': '/evil'},
};

// One path per location in the gateway, because nginx drops the shared headers from any location that
// sets one of its own; /auth has no trailing slash, so there it is nginx itself that redirects.
for (const [path, target] of [
  ['/chapters', '/oauth2/authorization/'],
  ['/VAADIN/push', '/oauth2/authorization/'],
  ['/auth', '/auth/'],
] as const) {
  test(`a forged address does not steer the redirect from ${path}`, async ({playwright, baseURL}) => {
    const anonymous = await playwright.request.newContext({baseURL, ignoreHTTPSErrors: true});
    const expected = new URL(target, baseURL).href;
    for (const [name, headers] of Object.entries(FORGED_ADDRESSES)) {
      const response = await anonymous.get(path, {headers, maxRedirects: 0});
      expect([301, 302], name).toContain(response.status());
      // A relative Location is resolved the way a browser does it, against the address it asked for.
      const location = new URL(response.headers()['location'], new URL(path, baseURL)).href;
      expect.soft(location.slice(0, expected.length), name).toBe(expected);
    }
    await anonymous.dispose();
  });
}

test('a forged address does not steer the redirect from plain HTTP', async ({playwright, baseURL}) => {
  // The HTTP port cannot be told from the HTTPS one unless both are the standard ones.
  const httpURL = process.env.E2E_HTTP_URL ?? (new URL(baseURL!).port ? undefined : baseURL!.replace(/^https:/, 'http:'));
  test.skip(!httpURL, 'custom HTTPS port: set E2E_HTTP_URL to the address of the HTTP port');
  const anonymous = await playwright.request.newContext({baseURL: httpURL});
  for (const [name, headers] of Object.entries(FORGED_ADDRESSES)) {
    const response = await anonymous.get('/chapters?a=1', {headers, maxRedirects: 0});
    expect(response.status(), name).toBe(301);
    expect.soft(response.headers()['location'], name).toBe(new URL('/chapters?a=1', baseURL).href);
  }
  await anonymous.dispose();
});

test('AUTH-020: signing out ends the application session and hands over to Keycloak sign-out', async ({page}) => {
  await loginAsStudent(page);
  const logoutRedirect = page.waitForRequest((request) => request.url().includes('/protocol/openid-connect/logout'));
  await page.getByRole('menuitem').first().click();
  await page.getByRole('menuitem', {name: 'Odhlásit se'}).click();
  const logoutUrl = new URL((await logoutRedirect).url());
  expect(logoutUrl.searchParams.get('id_token_hint')).toBeTruthy();
  expect(logoutUrl.searchParams.get('post_logout_redirect_uri')).toBeTruthy();

  // The application's own session is gone: the next protected page starts a new sign-in. Whether
  // Keycloak then asks for the password depends on Keycloak accepting the post-logout redirect, which
  // is realm configuration (on the 8443 QA stack it does not, see zlesak/mish#9 report), so it is not
  // asserted here.
  const signIn = page.waitForRequest((request) => request.url().includes('/oauth2/authorization/'));
  await page.goto('/chapters');
  await signIn;
});

test('DOC-003: documentation lists what the role may do', async ({browser}) => {
  const student = await (await browser.newContext({ignoreHTTPSErrors: true})).newPage();
  await loginAsStudent(student);
  await student.goto('/documentation');
  await student.getByRole('button', {name: 'Kvízy'}).click();
  await expect(student.getByRole('button', {name: 'Vykonat kvíz'})).toBeVisible();
  await expect(student.getByRole('button', {name: 'Vytvořit kvíz'})).toHaveCount(0);
  await expect(student.getByRole('button', {name: 'Smazat kvíz'})).toHaveCount(0);
  await student.context().close();

  const teacher = await (await browser.newContext({ignoreHTTPSErrors: true})).newPage();
  await loginAsTeacher(teacher);
  await teacher.goto('/documentation');
  await teacher.getByRole('button', {name: 'Kvízy'}).click();
  await expect(teacher.getByRole('button', {name: 'Vykonat kvíz'})).toBeVisible();
  await expect(teacher.getByRole('button', {name: 'Vytvořit kvíz'})).toBeVisible();
  await expect(teacher.getByRole('button', {name: 'Smazat kvíz'})).toBeVisible();
  await teacher.context().close();
});

test('FILE-008, FILE-014, FILE-015: the download endpoint refuses odd ids and reports missing files', async ({page}) => {
  await loginAsStudent(page);
  // Characters outside A–Z a–z 0–9 _ - are refused before the store is asked (FILE-014).
  expect((await page.request.get('/api/model/download/abc$def', {maxRedirects: 0})).status()).toBe(400);
  expect((await page.request.get('/api/model/download/..%2F..%2Fetc%2Fpasswd', {maxRedirects: 0})).status()).toBe(400);
  // A well-formed id with nothing behind it, and an id that is not an ObjectId at all (FILE-015, FILE-008).
  expect((await page.request.get('/api/model/download/6a6b821c95b2ddc6bb4aa8d1', {maxRedirects: 0})).status()).toBe(404);
  expect((await page.request.get('/api/model/download/abc', {maxRedirects: 0})).status()).toBe(404);
});

test('FILE-018, FILE-020: the viewer loads model files from /api/model/download/{id} as named attachments', async ({page}) => {
  await loginAsStudent(page);
  const download = page.waitForResponse((response) => /\/api\/model\/download\/[A-Za-z0-9_-]+$/.test(new URL(response.url()).pathname));
  await page.goto('/models');
  await listingRow(page.getByRole('main'), FIXTURE_MODEL).getByRole('button', {name: 'Otevřít'}).click();
  const response = await download;
  expect(response.status()).toBe(200);
  const disposition = response.headers()['content-disposition'] ?? '';
  expect(disposition).toMatch(/^attachment;/);
  expect(disposition).toMatch(/filename\*?=/);
});

test('AUTH-008, AUTH-016: a student cannot open the editor of existing content', async ({page}) => {
  await loginAsStudent(page);
  for (const [listing, name, editor] of [
    ['/chapters', FIXTURE_CHAPTER, '/createChapter'],
    ['/models', FIXTURE_MODEL, '/createModel'],
    ['/quizes', FIXTURE_QUIZ, '/createQuiz'],
  ] as const) {
    await page.goto(listing);
    // The model listing cannot be searched (SRC-010); the fixture model is on its first page.
    if (listing !== '/models') {
      await searchListing(page, name);
    }
    await listingRow(page.getByRole('main'), name).getByRole('button', {name: 'Otevřít'}).click();
    await page.waitForURL(/\/(chapter|model|quiz)\/[^/]+$/);
    const id = new URL(page.url()).pathname.split('/').pop();
    await page.goto(`${editor}/${id}`);
    await expectBlockedTeacherRoute(page);
  }
});

test('AUD-006: a well-formed X-Request-Id is echoed back, anything else is replaced', async ({playwright, baseURL}) => {
  const anonymous = await playwright.request.newContext({baseURL, ignoreHTTPSErrors: true});
  const echoed = await anonymous.get('/actuator/health', {headers: {'X-Request-Id': 'e2e-akceptace.1_2'}});
  expect(echoed.headers()['x-request-id']).toBe('e2e-akceptace.1_2');

  for (const bad of ['a b', 'x'.repeat(65)]) {
    const replaced = await anonymous.get('/actuator/health', {headers: {'X-Request-Id': bad}});
    const id = replaced.headers()['x-request-id'];
    expect(id, `"${bad.slice(0, 10)}…" should be replaced`).toBeTruthy();
    expect(id).not.toBe(bad);
  }
  await anonymous.dispose();
});
