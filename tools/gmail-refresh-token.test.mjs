// Run with: node --test tools/
// Everything stays on 127.0.0.1: a stub token endpoint on port 8281, the helper's own random loopback port.
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createHash } from 'node:crypto';
import { spawn } from 'node:child_process';
import { mkdtempSync, existsSync, readFileSync, statSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const SCRIPT = join(dirname(fileURLToPath(import.meta.url)), 'gmail-refresh-token.mjs');
const STUB_PORT = 8281;
const FAKE_REFRESH = 'fake-refresh-token-abcdef-0123456789';

let stub;
let tokenCalls;
let tokenAnswer; // { status, body }
let dir;

before(async () => {
  dir = mkdtempSync(join(tmpdir(), 'gmail-helper-'));
  stub = createServer((req, res) => {
    let data = '';
    req.on('data', (c) => { data += c; });
    req.on('end', () => {
      tokenCalls.push({ method: req.method, url: req.url, type: req.headers['content-type'], form: new URLSearchParams(data) });
      res.writeHead(tokenAnswer.status, { 'content-type': 'application/json' }).end(JSON.stringify(tokenAnswer.body));
    });
  });
  await new Promise((ok) => stub.listen(STUB_PORT, '127.0.0.1', ok));
});

after(async () => {
  await new Promise((ok) => stub.close(ok));
  stub.closeAllConnections?.();
  rmSync(dir, { recursive: true, force: true });
});

beforeEach(() => {
  tokenCalls = [];
  tokenAnswer = { status: 200, body: { access_token: 'fake-access', refresh_token: FAKE_REFRESH, expires_in: 3599 } };
});

function run({ env = {}, args = [] } = {}) {
  const child = spawn(process.execPath, [SCRIPT, ...args], {
    env: {
      PATH: process.env.PATH,
      GMAIL_CLIENT_ID: 'fake-client-id',
      GMAIL_CLIENT_SECRET: 'fake-client-secret',
      GMAIL_AUTH_URL: 'http://127.0.0.1:8281/auth',
      GMAIL_TOKEN_URL: `http://127.0.0.1:${STUB_PORT}/token`,
      GMAIL_NO_OPEN: '1',
      ...env,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let stdout = '';
  let stderr = '';
  let gotUrl;
  const urlReady = new Promise((ok) => { gotUrl = ok; });
  child.stdout.on('data', (c) => {
    stdout += c;
    const m = stdout.match(/^(https?:\/\/\S+)$/m);
    if (m) gotUrl(new URL(m[1]));
  });
  child.stderr.on('data', (c) => { stderr += c; });
  const done = new Promise((ok) => child.on('close', (code) => ok({ code, stdout, stderr })));
  return { child, urlReady, done };
}

const sha256url = (s) => createHash('sha256').update(s).digest('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

function callback(authUrl, params) {
  const redirect = new URL(authUrl.searchParams.get('redirect_uri'));
  for (const [k, v] of Object.entries(params)) redirect.searchParams.set(k, v);
  return fetch(redirect);
}

test('authorisation URL has the required parameters and a loopback redirect', async () => {
  const outFile = join(dir, 'a.txt');
  const r = run({ args: ['--out', outFile] });
  const u = await r.urlReady;
  const p = u.searchParams;
  assert.equal(u.origin + u.pathname, 'http://127.0.0.1:8281/auth');
  assert.equal(p.get('response_type'), 'code');
  assert.equal(p.get('scope'), 'https://www.googleapis.com/auth/gmail.send');
  assert.equal(p.get('access_type'), 'offline');
  assert.equal(p.get('prompt'), 'consent');
  assert.equal(p.get('client_id'), 'fake-client-id');
  assert.equal(p.get('code_challenge_method'), 'S256');
  assert.ok(p.get('state').length >= 20);
  assert.match(p.get('redirect_uri'), /^http:\/\/127\.0\.0\.1:\d+\/$/);
  assert.ok(!u.toString().includes('fake-client-secret'));
  r.child.kill();
  await r.done;
});

test('success: PKCE verifier matches the challenge, file has mode 600, token never printed in full', async () => {
  const outFile = join(dir, 'ok.txt');
  const r = run({ args: ['--out', outFile] });
  const u = await r.urlReady;
  const res = await callback(u, { state: u.searchParams.get('state'), code: 'fake-auth-code' });
  assert.equal(res.status, 200);
  assert.match(await res.text(), /You can close this tab/);
  const { code, stdout, stderr } = await r.done;
  assert.equal(code, 0);

  assert.equal(tokenCalls.length, 1);
  const c = tokenCalls[0];
  assert.equal(c.method, 'POST');
  assert.match(c.type, /^application\/x-www-form-urlencoded/);
  assert.equal(c.form.get('grant_type'), 'authorization_code');
  assert.equal(c.form.get('code'), 'fake-auth-code');
  assert.equal(c.form.get('client_id'), 'fake-client-id');
  assert.equal(c.form.get('client_secret'), 'fake-client-secret');
  assert.equal(c.form.get('redirect_uri'), u.searchParams.get('redirect_uri'));
  assert.equal(sha256url(c.form.get('code_verifier')), u.searchParams.get('code_challenge'));

  assert.equal(readFileSync(outFile, 'utf8'), `${FAKE_REFRESH}\n`);
  assert.equal(statSync(outFile).mode & 0o777, 0o600);
  assert.match(stdout, new RegExp(`saved to ${outFile.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`));
  assert.ok(stdout.includes('fake...'));
  for (const text of [stdout, stderr]) {
    assert.ok(!text.includes(FAKE_REFRESH));
    assert.ok(!text.includes('fake-client-secret'));
    assert.ok(!text.includes('fake-access'));
  }
});

test('an existing file with loose permissions is tightened to 600', async () => {
  const outFile = join(dir, 'loose.txt');
  const { writeFileSync } = await import('node:fs');
  writeFileSync(outFile, 'old', { mode: 0o644 });
  const r = run({ args: ['--out', outFile] });
  const u = await r.urlReady;
  await callback(u, { state: u.searchParams.get('state'), code: 'c' });
  assert.equal((await r.done).code, 0);
  assert.equal(statSync(outFile).mode & 0o777, 0o600);
});

test('state mismatch is rejected: no token call, no file; the right state still works afterwards', async () => {
  const outFile = join(dir, 'state.txt');
  const r = run({ args: ['--out', outFile] });
  const u = await r.urlReady;
  const bad = await callback(u, { state: 'wrong-state', code: 'fake-auth-code' });
  assert.equal(bad.status, 400);
  assert.equal(tokenCalls.length, 0);
  assert.ok(!existsSync(outFile));
  const none = await callback(u, { code: 'fake-auth-code' });
  assert.equal(none.status, 400);
  assert.equal(tokenCalls.length, 0);
  const good = await callback(u, { state: u.searchParams.get('state'), code: 'fake-auth-code' });
  assert.equal(good.status, 200);
  assert.equal((await r.done).code, 0);
  assert.ok(existsSync(outFile));
});

test('missing refresh_token fails and writes nothing', async () => {
  tokenAnswer = { status: 200, body: { access_token: 'fake-access', expires_in: 3599 } };
  const outFile = join(dir, 'norefresh.txt');
  const r = run({ args: ['--out', outFile] });
  const u = await r.urlReady;
  await callback(u, { state: u.searchParams.get('state'), code: 'fake-auth-code' });
  const { code, stderr } = await r.done;
  assert.equal(code, 1);
  assert.match(stderr, /no refresh_token/);
  assert.ok(!existsSync(outFile));
});

test('token endpoint error fails without echoing secrets', async () => {
  tokenAnswer = { status: 400, body: { error: 'invalid_grant', error_description: 'Bad code' } };
  const outFile = join(dir, 'err.txt');
  const r = run({ args: ['--out', outFile] });
  const u = await r.urlReady;
  await callback(u, { state: u.searchParams.get('state'), code: 'fake-auth-code' });
  const { code, stdout, stderr } = await r.done;
  assert.equal(code, 1);
  assert.match(stderr, /HTTP 400 \(invalid_grant\)/);
  assert.ok(!(stdout + stderr).includes('fake-client-secret'));
  assert.ok(!existsSync(outFile));
});

test('an error from Google on the callback fails', async () => {
  const r = run({ args: ['--out', join(dir, 'denied.txt')] });
  const u = await r.urlReady;
  await callback(u, { state: u.searchParams.get('state'), error: 'access_denied' });
  const { code, stderr } = await r.done;
  assert.equal(code, 1);
  assert.match(stderr, /access_denied/);
  assert.equal(tokenCalls.length, 0);
});

test('times out and shuts down when no callback arrives', async () => {
  const r = run({ env: { GMAIL_TIMEOUT_MS: '400' }, args: ['--out', join(dir, 'timeout.txt')] });
  await r.urlReady;
  const { code, stderr } = await r.done;
  assert.equal(code, 1);
  assert.match(stderr, /timed out/);
});

test('refuses to start without the client id or secret, and rejects secrets given as arguments', async () => {
  const noId = await run({ env: { GMAIL_CLIENT_ID: '' } }).done;
  assert.equal(noId.code, 2);
  assert.match(noId.stderr, /GMAIL_CLIENT_ID/);
  const noSecret = await run({ env: { GMAIL_CLIENT_SECRET: '' } }).done;
  assert.equal(noSecret.code, 2);
  const arg = await run({ args: ['--client-secret', 'x'] }).done;
  assert.equal(arg.code, 2);
  assert.ok(!arg.stderr.includes('fake-client-secret'));
});
