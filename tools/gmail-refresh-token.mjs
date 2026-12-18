#!/usr/bin/env node
// One-time helper: obtains a Gmail API refresh token for Lendex (scope gmail.send only).
//
//   GMAIL_CLIENT_ID=... GMAIL_CLIENT_SECRET=... node tools/gmail-refresh-token.mjs [--out FILE]
//
// Needs Node 18+, no dependencies. The client id and secret are read from the environment only.
// Only the refresh token is written to FILE (default ./gmail-refresh-token.txt, mode 0600);
// the terminal shows just "saved to FILE" and the first 4 characters of the token.
// GMAIL_AUTH_URL, GMAIL_TOKEN_URL, GMAIL_TIMEOUT_MS and GMAIL_NO_OPEN=1 exist for tests.

import { createServer } from 'node:http';
import { createHash, randomBytes } from 'node:crypto';
import { chmodSync, writeFileSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { resolve } from 'node:path';

const SCOPE = 'https://www.googleapis.com/auth/gmail.send';

function fail(message, code = 1) {
  console.error(`error: ${message}`);
  process.exit(code);
}

function parseOut(argv) {
  let out = './gmail-refresh-token.txt';
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--out') {
      if (!argv[i + 1]) fail('--out needs a file name', 2);
      out = argv[++i];
    } else if (argv[i].startsWith('--out=')) {
      out = argv[i].slice('--out='.length);
    } else {
      fail(`unknown argument: ${argv[i]} (only --out FILE is supported; secrets come from the environment)`, 2);
    }
  }
  return resolve(out);
}

const b64url = (buf) => buf.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

function openBrowser(url) {
  if (process.env.GMAIL_NO_OPEN === '1') return;
  const [cmd, args] = process.platform === 'darwin' ? ['open', [url]]
    : process.platform === 'win32' ? ['cmd', ['/c', 'start', '', url.replace(/&/g, '^&')]]
    : ['xdg-open', [url]];
  try {
    const child = spawn(cmd, args, { stdio: 'ignore', detached: true });
    child.on('error', () => {});
    child.unref();
  } catch { /* the URL is printed anyway */ }
}

const page = (title, body) => `<!doctype html><meta charset="utf-8"><title>${title}</title>
<body style="font-family:sans-serif;max-width:32rem;margin:4rem auto"><h1>${title}</h1><p>${body}</p></body>`;

const clientId = process.env.GMAIL_CLIENT_ID;
const clientSecret = process.env.GMAIL_CLIENT_SECRET;
if (!clientId || !clientSecret) fail('set GMAIL_CLIENT_ID and GMAIL_CLIENT_SECRET in the environment first', 2);
const outFile = parseOut(process.argv.slice(2));
const authUrlBase = process.env.GMAIL_AUTH_URL || 'https://accounts.google.com/o/oauth2/v2/auth';
const tokenUrl = process.env.GMAIL_TOKEN_URL || 'https://oauth2.googleapis.com/token';
const timeoutMs = Number(process.env.GMAIL_TIMEOUT_MS) || 5 * 60 * 1000;

const state = b64url(randomBytes(24));
const verifier = b64url(randomBytes(48));
const challenge = b64url(createHash('sha256').update(verifier).digest());

let server;
let timer;
let finished = false;

function finish(code, message) {
  if (finished) return;
  finished = true;
  clearTimeout(timer);
  if (message) (code === 0 ? console.log : console.error)(message);
  // Give the browser page time to be delivered, then stop listening and let the process end.
  server.close(() => process.exit(code));
  server.closeAllConnections?.();
  setTimeout(() => process.exit(code), 1000).unref();
}

async function exchange(code, redirectUri) {
  const res = await fetch(tokenUrl, {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded', accept: 'application/json' },
    body: new URLSearchParams({
      client_id: clientId,
      client_secret: clientSecret,
      code,
      code_verifier: verifier,
      redirect_uri: redirectUri,
      grant_type: 'authorization_code',
    }),
  });
  let json = {};
  try { json = await res.json(); } catch { /* not JSON */ }
  if (!res.ok) throw new Error(`token endpoint answered HTTP ${res.status}${typeof json.error === 'string' ? ` (${json.error})` : ''}`);
  if (typeof json.refresh_token !== 'string' || !json.refresh_token) {
    throw new Error('Google returned no refresh_token. Remove Lendex from https://myaccount.google.com/permissions and run this again.');
  }
  return json.refresh_token;
}

server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://127.0.0.1');
  if (req.method !== 'GET' || url.pathname !== '/') {
    res.writeHead(404).end();
    return;
  }
  const reply = (status, title, body) => {
    res.writeHead(status, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' }).end(page(title, body));
  };
  if (url.searchParams.get('state') !== state) {
    reply(400, 'Request rejected', 'The state value does not match this run. Nothing was saved.');
    return;
  }
  const denied = url.searchParams.get('error');
  if (denied) {
    reply(400, 'Not authorised', 'Google reported an error. You can close this tab.');
    finish(1, `error: authorisation failed (${denied.replace(/[^\w.-]/g, '').slice(0, 40)})`);
    return;
  }
  const code = url.searchParams.get('code');
  if (!code) {
    reply(400, 'Request rejected', 'No code in the request. Nothing was saved.');
    return;
  }
  try {
    const redirectUri = `http://127.0.0.1:${server.address().port}/`;
    const refreshToken = await exchange(code, redirectUri);
    writeFileSync(outFile, `${refreshToken}\n`, { mode: 0o600 });
    chmodSync(outFile, 0o600);
    reply(200, 'You can close this tab', 'The refresh token was saved on your computer. Go back to the terminal.');
    finish(0, `saved to ${outFile}\nrefresh token: ${refreshToken.slice(0, 4)}...`);
  } catch (e) {
    reply(500, 'Failed', 'The token exchange failed. See the terminal.');
    finish(1, `error: ${e.message}`);
  }
});

server.listen(0, '127.0.0.1', () => {
  const redirectUri = `http://127.0.0.1:${server.address().port}/`;
  const authUrl = new URL(authUrlBase);
  authUrl.search = new URLSearchParams({
    client_id: clientId,
    redirect_uri: redirectUri,
    response_type: 'code',
    scope: SCOPE,
    access_type: 'offline',
    prompt: 'consent',
    state,
    code_challenge: challenge,
    code_challenge_method: 'S256',
  }).toString();
  console.log('Open this URL in your browser and approve access (opening it for you):');
  console.log(authUrl.toString());
  openBrowser(authUrl.toString());
  timer = setTimeout(() => finish(1, `error: timed out after ${Math.round(timeoutMs / 1000)} s without a callback`), timeoutMs);
});
