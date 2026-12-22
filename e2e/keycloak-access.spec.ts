import {expect, test} from '@playwright/test';
import {request} from 'node:https';
import {FIXTURE_CHAPTER, loginAsStudent} from './helpers';

/**
 * What of Keycloak the gateway serves: the application's own realm and the files its pages load. The
 * administration has its own address on the server, see docs/deployment.md.
 */

const realm = process.env.E2E_KEYCLOAK_REALM ?? 'mock-realm';

/** Sends the path exactly as written; Playwright and `fetch` would tidy it up first. */
function getRaw(baseURL: string, path: string): Promise<{status: number; location: string; body: string}> {
  const {hostname, port} = new URL(baseURL);
  return new Promise((resolve, reject) => {
    const outgoing = request({hostname, port: port || 443, path, rejectUnauthorized: false, agent: false}, (response) => {
      let body = '';
      response.setEncoding('utf8');
      response.on('data', (chunk) => { body += chunk; });
      response.on('end', () => resolve({status: response.statusCode!, location: response.headers.location ?? '', body}));
    });
    outgoing.on('error', reject);
    outgoing.setTimeout(20_000, () => outgoing.destroy(new Error(`no answer to ${path}`)));
    outgoing.end();
  });
}

const NOT_SERVED: Record<string, string[]> = {
  'the administration': [
    '/auth/admin', '/auth/admin/', '/auth/admin/master/console/', `/auth/admin/${realm}/console/`,
    '/auth/admin/realms', '/auth/admin/realms/master/users', '/auth/admin/serverinfo', '/auth/admin?x=1',
  ],
  'other realms': [
    '/auth/realms/master', '/auth/realms/master/', '/auth/realms/master/.well-known/openid-configuration',
    '/auth/realms/master/protocol/openid-connect/auth?client_id=security-admin-console',
    '/auth/realms/master/protocol/openid-connect/token', '/auth/realms/master/account/',
    '/auth/realms/foreign-realm', '/auth/realms/', '/auth/realms', `/auth/realms/${realm}x`, `/auth/realms/x${realm}`,
  ],
  'the rest of Keycloak': ['/auth/', '/auth/health', '/auth/metrics', '/auth/resources/', '/auth/resources/x/admin/x.js'],
  'other spellings of the same paths': [
    '/auth/ADMIN/', '/auth/Admin/master/console/', '/auth/realms/MASTER', '/AUTH/admin/', '/auth/REALMS/master',
    '/auth/%61dmin/', '/auth/%2561dmin/', '/auth%2Fadmin/', '/auth/realms/%6Daster', '/auth/realms%2Fmaster', '/auth/realms/m%2561ster',
    '//auth/admin/', '/auth//admin/', '/auth///realms//master',
    '/auth/./admin/', '/auth/x/../admin/', '/auth/%2e/admin/', '/auth/x/%2e%2e/admin/', '/x/../auth/admin/',
    `/auth/realms/${realm}/../master`, `/auth/realms/${realm}/%2e%2e/master`, `/auth/realms/${realm}/..%2Fmaster`,
    `/auth/realms/${realm}/%252e%252e/master`, `/auth/realms/${realm}/../../admin/`, '/auth/resources/../admin/',
    '/auth/resources/x/login/../../../admin/',
    '/auth/admin;x=1/', '/auth;x=1/admin/', '/auth/realms/master;x=1', '/auth/realms;x=1/master', '/auth/;/admin/',
    `/auth/realms/${realm};x=1/../master`, `/auth/realms/${realm}/..;/master`, `/auth/realms/${realm}/..;x=1/..;x=1/admin/`,
    `/auth/realms/${realm}/%2e%2e;/master`, `/auth/realms/${realm}/..%3B/master`, '/auth/resources/x/login/..;/..;/..;/admin/',
    '/auth/admin%2F', '/auth/admin%20', '/auth/admin%09', '/auth/realms/master%2F', '/auth/realms/master%20', '/auth/realms/master.',
    '/auth/%5Cadmin/', `/auth/realms/${realm}\\..\\master`, `/auth/realms/${realm}%5C..%5Cmaster`,
    `/auth/realms/${realm}%0A`, `/auth/realms/${realm}%0A/../master`,
  ],
};

for (const [what, paths] of Object.entries(NOT_SERVED)) {
  test(`the gateway does not serve ${what}`, async ({baseURL}) => {
    for (const path of paths) {
      const {status, location, body} = await getRaw(baseURL!, path);
      // Either nginx's own refusal, or a path that is not Keycloak's at all and leads to the application,
      // which asks to sign in. A 404 alone would not do: Keycloak answers unknown paths with it too.
      const refused = [400, 404].includes(status) && body.includes('<center>nginx</center>');
      const application = status === 302 && location.includes('/oauth2/authorization/');
      expect.soft(refused || application, `${path} answered ${status} ${location}`).toBe(true);
    }
  });
}

test('the gateway serves what sign-in and the account pages need', async ({page, baseURL}) => {
  for (const path of [
    '', '/.well-known/openid-configuration', '/protocol/openid-connect/certs', '/protocol/openid-connect/login-status-iframe.html',
  ]) {
    const response = await page.request.get(`/auth/realms/${realm}${path}`);
    expect(response.status(), path).toBe(200);
  }
  // The endpoint itself answers: 401 is Keycloak refusing an unknown client.
  const token = await page.request.post(`/auth/realms/${realm}/protocol/openid-connect/token`, {
    form: {grant_type: 'authorization_code', client_id: 'neexistuje', code: 'x'},
  });
  expect(token.status()).toBe(401);

  const failed: string[] = [];
  let files = 0;
  page.on('response', (response) => {
    const {pathname} = new URL(response.url());
    if (pathname.startsWith('/auth/resources/')) {
      files++;
    }
    if (pathname.startsWith('/auth/') && response.status() >= 400) {
      failed.push(`${response.status()} ${pathname}`);
    }
  });
  await page.goto('/chapters');
  await expect(page.getByRole('heading', {name: /sign in to your account/i})).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(files, 'files of the sign-in page').toBeGreaterThan(0);
  await loginAsStudent(page);
  await page.goto('/chapters');
  await expect(page.getByText(FIXTURE_CHAPTER).first()).toBeVisible();

  expect(failed).toEqual([]);

  // Only that the account page and its files are served. What it shows needs a client scope the test realm
  // lacks, and the application does not link to it.
  files = 0;
  await page.goto(`/auth/realms/${realm}/account/`);
  await page.waitForLoadState('networkidle');
  expect(files, 'files of the account page').toBeGreaterThan(0);
  expect(failed.filter((entry) => entry.includes('/auth/resources/'))).toEqual([]);
  expect(new URL(page.url()).origin).toBe(new URL(baseURL!).origin);
});

test('the administration opens on its own address on the server', async ({page, baseURL}) => {
  const address = process.env.E2E_KEYCLOAK_ADMIN_URL;
  test.skip(!address, 'set E2E_KEYCLOAK_ADMIN_URL, and run infra/keycloak/admin-console.sh on the stack first');
  const visited = new Set<string>();
  page.on('request', (outgoing) => visited.add(new URL(outgoing.url()).origin));

  await page.goto(`${address}/auth/admin/`);
  await page.getByRole('textbox', {name: 'Username or email'}).fill(process.env.E2E_KEYCLOAK_ADMIN_USERNAME ?? 'admin');
  await page.getByRole('textbox', {name: 'Password'}).fill(process.env.E2E_KEYCLOAK_ADMIN_PASSWORD ?? 'local-dev-only-admin');
  await page.getByRole('button', {name: 'Sign In'}).click();
  await page.getByRole('link', {name: 'Manage realms'}).click();
  await page.getByRole('link', {name: realm, exact: true}).click();
  await page.getByRole('link', {name: 'Users', exact: true}).click();
  await expect(page.getByRole('link', {name: 'alice'})).toBeVisible();
  // Signing in must not depend on the public address, which does not serve this realm.
  expect([...visited]).toEqual([new URL(address!).origin]);

  // The public address stays what it was, even when asked here.
  const discovery = await (await page.request.get(`${address}/auth/realms/${realm}/.well-known/openid-configuration`)).json();
  expect(discovery.issuer).toBe(new URL(`/auth/realms/${realm}`, baseURL).href);
});
