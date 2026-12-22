import {readFileSync} from 'node:fs';
import {describe, expect, test} from 'vitest';

/**
 * Settings of the stack that decide which address the application and Keycloak believe they have. They are
 * checked here in the files, because each covers for the others: with one lost, the running stack can
 * still behave correctly and the browser tests stay green.
 */

interface Statement {
  text: string;
  /** The blocks around the statement, outermost first. */
  blocks: {name: string}[];
}

const nginxConf = readFileSync('infra/nginx/nginx.conf', 'utf8').replace(/(^|\s)#.*$/gm, '$1');

function parseNginx(config: string): Statement[] {
  const statements: Statement[] = [];
  const blocks: {name: string}[] = [];
  // Statements end with `;`, blocks open with `{` and close with `}`; quoted text may contain any of them.
  for (const [, raw, end] of config.matchAll(/((?:"[^"]*"|'[^']*'|[^"';{}])*)([;{}])/g)) {
    const text = raw.trim();
    if (end === '{') {
      blocks.push({name: text});
    } else if (end === '}') {
      blocks.pop();
    } else {
      statements.push({text, blocks: [...blocks]});
    }
  }
  return statements;
}

describe('gateway', () => {
  const statements = parseNginx(nginxConf);
  const names = (statement: Statement) => statement.blocks.map((block) => block.name);

  // nginx inherits `proxy_set_header` only into a location that has none of its own. One such line in a
  // location silently drops every header the server block sets, and nginx does not warn about it.
  test('proxy headers are set only at server level', () => {
    const setting = statements.filter(({text}) => /^proxy_set_header\s/.test(text));
    expect(setting.length).toBeGreaterThan(0);
    for (const statement of setting) {
      expect(names(statement), statement.text).toEqual(['http', 'server']);
    }
    // An included file could set them where this test does not look.
    for (const statement of statements.filter(({text}) => /^include\s/.test(text))) {
      expect(names(statement), statement.text).toEqual(['http']);
    }
  });

  test('every server that passes requests on sends the complete set of headers', () => {
    const servers = new Set(statements.filter(({text}) => /^proxy_pass\s/.test(text)).map(({blocks}) => blocks[1]));
    expect(servers.size).toBeGreaterThan(0);
    for (const server of servers) {
      const headers = statements
        .filter(({text, blocks}) => blocks[1] === server && /^proxy_set_header\s/.test(text))
        .map(({text}) => text.split(/\s+/).slice(1));
      // Compared as a list, because nginx sends a header set twice twice.
      expect(headers.sort()).toEqual(Object.entries({
        'Host': '$external_authority',
        'X-Real-IP': '$remote_addr',
        'X-Forwarded-For': '$remote_addr',
        'X-Forwarded-Host': '$external_authority',
        'X-Forwarded-Port': '$external_port',
        'X-Forwarded-Proto': 'https',
        'Forwarded': '""',
        'X-Forwarded-Prefix': '""',
        'X-Forwarded-Ssl': '""',
        'Upgrade': '$websocket_upgrade',
        'Connection': '$connection_upgrade',
      }).sort());
    }
  });

  test('only a full https address without a path is accepted as EXTERNAL_BASE_URL', () => {
    const pattern = nginxConf.match(/"~\*(\S+)"\s+\$authority;/)?.[1];
    expect(pattern).toBeTruthy();
    // The pattern uses only what PCRE and JavaScript share.
    const authority = (url: string) => new RegExp(pattern!, 'i').exec(url)?.groups?.authority;
    for (const accepted of [
      'mish', 'mish.example.org', 'localhost', 'localhost:8443', '192.168.1.10', '192.168.1.10:8443', '[::1]', '[fd00::1]:8443',
    ]) {
      expect(authority(`https://${accepted}`), accepted).toBe(accepted);
    }
    for (const refused of [
      '', 'mish', 'http://mish', 'https://', 'https://mish/', 'https://mish/app', 'https://mish?x', 'https://mish#x',
      'https://mish:', 'https://mish:abc', 'https://user@mish', 'https://mish:8443:1', 'https://::1', 'https://mish example',
    ]) {
      expect(authority(refused), refused).toBeUndefined();
    }
  });
});

describe('what the gateway serves of Keycloak', () => {
  const statements = parseNginx(nginxConf);
  const keycloakLocation = (statement: Statement) => statement.blocks[2]?.name === 'location /auth/';

  test('nothing gets to Keycloak around the check', () => {
    const passes = statements.filter(({text}) => /^proxy_pass\s/.test(text) && !/^proxy_pass http:\/\/app:8081$/.test(text));
    expect(passes.map(({text}) => text)).toEqual(['proxy_pass http://keycloak:8080/auth/']);
    expect(passes.every(keycloakLocation)).toBe(true);
    const refusals = statements.filter((statement) => keycloakLocation(statement) && /^return\s/.test(statement.text));
    expect(refusals.map(({text, blocks}) => [blocks[3]?.name, text])).toEqual([['if ($keycloak_public = 0)', 'return 404']]);
    // It would send on another path than the one checked.
    expect(statements.filter(({text}) => /^rewrite\s/.test(text))).toEqual([]);
  });

  test('only the configured realm and the files of its pages are public', () => {
    const map = statements.filter(({blocks}) => blocks.at(-1)?.name === 'map "$keycloak_realm $uri" $keycloak_public');
    const rules = map.map(({text}) => text.match(/^(?:"~(\*?)(.*)"|(default))\s+([01])$/)!);
    expect(rules.length).toBeGreaterThan(1);
    expect(rules.filter(Boolean).length, 'every line is understood by this test').toBe(rules.length);
    // The paths below cannot reveal a rule that opens something they do not name.
    expect(rules.filter((rule) => rule[4] === '1').map(([, , pattern]) => pattern)).toEqual([
      '^([^/]+) /auth/realms/\\1(/|$)', '^[^/]+ /auth/resources/[^/]+/(common|login|account)/',
    ]);
    // As nginx does it: the first expression that matches, else the default. The expressions use only what
    // PCRE and JavaScript share.
    const isPublic = (realm: string, uri: string) => {
      const rule = rules.find(([, flag, pattern]) => pattern !== undefined && new RegExp(pattern, flag ? 'i' : '').test(`${realm} ${uri}`));
      return (rule ?? rules.find(([, , , fallback]) => fallback))![4] === '1';
    };
    for (const realm of ['mock-realm', 'mish', 'my realm', 'mish.v2']) {
      for (const path of [`realms/${realm}`, `realms/${realm}/`, `realms/${realm}/protocol/openid-connect/auth`, 'resources/abc12/login/x.css', 'resources/abc12/common/x.js']) {
        expect(isPublic(realm, `/auth/${path}`), `${realm}: ${path}`).toBe(true);
      }
      for (const path of [
        '', 'admin', 'admin/', `admin/${realm}/console/`, 'realms', 'realms/', 'realms/master', 'realms/master/x', `realms/${realm}x`,
        `realms/x${realm}`, `realms/${realm.toUpperCase()}`, 'realms/mishXv2', `realms/master/realms/${realm}`, `x/realms/${realm}`,
        `realms/master /auth/realms/${realm}`, `realms/master/x /auth/realms/${realm} /auth/realms/master/x/y`, `realms/${realm}/..;/master`, `realms/${realm}/%2e%2e/master`, `realms/${realm}\\x`,
        `realms/${realm}\n`, 'resources/abc12/admin/x.js', 'resources/login/x.js',
      ]) {
        expect(isPublic(realm, `/auth/${path}`), `${realm}: ${path}`).toBe(false);
      }
    }
    // Even by mistake in .env.
    for (const realm of ['master', 'Master', '']) {
      for (const path of ['realms/master', 'realms/Master/x', 'realms/', 'realms//x']) {
        expect(isPublic(realm, `/auth/${path}`), `"${realm}": ${path}`).toBe(false);
      }
    }
  });

  test('the realm comes from .env', () => {
    expect(readFileSync('infra/nginx/templates/keycloak-realm.conf.template', 'utf8'))
      .toMatch(/^map "" \$keycloak_realm \{\s+default "\$\{KEYCLOAK_REALM\}";\s+\}\s*$/m);
    expect(serviceSettings('gateway')).toMatch(/^\s+KEYCLOAK_REALM: \$\{KEYCLOAK_REALM\}$/m);
  });
});

/** One service of the compose file without comments. */
function serviceSettings(name: string): string {
  return withoutComments('infra/docker-compose.yml').match(new RegExp(`^ {2}${name}:\\n((?: {3,}.*\\n|\\s*\\n)*)`, 'm'))?.[1] ?? '';
}

function withoutComments(file: string): string {
  return readFileSync(file, 'utf8').replace(/(^|\s)#.*$/gm, '$1');
}

describe('Keycloak', () => {
  // With either setting lost, Keycloak takes the addresses it advertises from the request.
  test('its address is fixed by configuration', () => {
    const service = serviceSettings('keycloak');
    // YAML allows quotes around both the name and the value.
    const settings = [...service.matchAll(/^\s+["']?(KC_HOSTNAME\w*)["']?\s*:\s*(["']?)(.*?)\2\s*$/gm)]
      .map(([, name, , value]) => [name, value]);
    expect(Object.fromEntries(settings)).toEqual({
      KC_HOSTNAME: expect.stringMatching(/^\$\{EXTERNAL_BASE_URL(:\?[^}]*)?\}\/auth$/),
      KC_HOSTNAME_BACKCHANNEL_DYNAMIC: 'false',
      // The one other address, and only for the administration: never the public one or one from outside.
      KC_HOSTNAME_ADMIN: 'http://localhost:${KEYCLOAK_ADMIN_PORT:-8180}/auth',
    });
    // A separate file could add settings this test does not see.
    expect(service).not.toMatch(/^\s+["']?env_file\b/m);
    // Options of the start command win over the environment.
    for (const file of ['infra/docker-compose.yml', 'infra/.env.example', 'infra/.env.production.example']) {
      expect(withoutComments(file), file).not.toContain('--hostname');
    }
  });

  test('its own port is open on the server only', () => {
    const compose = withoutComments('infra/docker-compose.yml');
    // Every published port in the file, whichever service it belongs to.
    const published = [...compose.matchAll(/^ {4}["']?ports["']?\s*:(.*)\n((?: {6,}.*\n|\s*\n)*)/gm)]
      .map(([, inline, list]) => [inline.trim(), ...list.split('\n').map((line) => line.trim())].filter(Boolean));
    expect(published).toEqual([
      ['- "127.0.0.1:${KEYCLOAK_ADMIN_PORT:-8180}:8080"'],
      ['- "${HTTP_PORT:-80}:80"', '- "${HTTPS_PORT:-443}:443"'],
    ]);
    expect(compose).not.toMatch(/\bnetwork_mode\b/);
    expect(serviceSettings('keycloak')).toContain('127.0.0.1:');
  });
});
