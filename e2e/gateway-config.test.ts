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

describe('Keycloak', () => {
  // With either setting lost, Keycloak takes the addresses it advertises from the request.
  test('its address is fixed by configuration', () => {
    const withoutComments = (file: string) => readFileSync(file, 'utf8').replace(/(^|\s)#.*$/gm, '$1');
    const compose = withoutComments('infra/docker-compose.yml');
    const service = compose.match(/^ {2}keycloak:\n((?: {3,}.*\n|\s*\n)*)/m)?.[1] ?? '';
    // YAML allows quotes around both the name and the value.
    const settings = [...service.matchAll(/^\s+["']?(KC_HOSTNAME\w*)["']?\s*:\s*(["']?)(.*?)\2\s*$/gm)]
      .map(([, name, , value]) => [name, value]);
    expect(Object.fromEntries(settings)).toEqual({
      KC_HOSTNAME: expect.stringMatching(/^\$\{EXTERNAL_BASE_URL(:\?[^}]*)?\}\/auth$/),
      KC_HOSTNAME_BACKCHANNEL_DYNAMIC: 'false',
    });
    // A separate file could add settings this test does not see.
    expect(service).not.toMatch(/^\s+["']?env_file\b/m);
    // Options of the start command win over the environment.
    for (const file of ['infra/docker-compose.yml', 'infra/.env.example', 'infra/.env.production.example']) {
      expect(withoutComments(file), file).not.toContain('--hostname');
    }
  });
});
