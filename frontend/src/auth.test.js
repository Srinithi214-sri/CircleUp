import assert from 'node:assert/strict';
import { beforeEach, describe, it } from 'node:test';

function makeStorage() {
  const map = new Map();
  return {
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
    removeItem: (key) => map.delete(key),
    clear: () => map.clear(),
  };
}

function makeJwt(claims) {
  const encode = (obj) =>
    Buffer.from(JSON.stringify(obj))
      .toString('base64')
      .replace(/=+$/g, '')
      .replace(/\+/g, '-')
      .replace(/\//g, '_');
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(claims)}.signature`;
}

globalThis.localStorage = makeStorage();
globalThis.sessionStorage = makeStorage();

const { ApiError, login, logout, register, request } = await import('./api.js');
const { clearToken, getAccessToken, getRefreshToken, readSession, saveToken, takeDestination } = await import('./auth.js');
const { ACCESS_TOKEN_KEY, REFRESH_TOKEN_KEY } = await import('./tokenStorage.js');

const futureExp = () => Math.floor(Date.now() / 1000) + 900;
const pastExp = () => Math.floor(Date.now() / 1000) - 60;

function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('frontend authentication & token handling', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('parses JSON login response and extracts accessToken and refreshToken', async () => {
    const accessToken = makeJwt({ sub: 'alice@example.com', userId: 'u-1', name: 'Alice', exp: futureExp() });
    const refreshToken = 'opaque-refresh-token-1';
    const seen = [];

    globalThis.fetch = async (url, init) => {
      seen.push({ url, init });
      return jsonResponse({ accessToken, refreshToken, tokenType: 'Bearer', expiresIn: 900 });
    };

    const result = await login('alice@example.com', 'secret');
    assert.equal(result.accessToken, accessToken);
    assert.equal(result.refreshToken, refreshToken);
    assert.equal(result.tokenType, 'Bearer');
    assert.equal(result.expiresIn, 900);
    assert.equal(seen[0].init.headers.Authorization, undefined);
  });

  it('rejects plain-text or malformed login responses instead of storing them', async () => {
    globalThis.fetch = async () => new Response('not-json', { status: 200 });
    await assert.rejects(() => login('alice@example.com', 'secret'), (err) => err instanceof ApiError);

    globalThis.fetch = async () => jsonResponse({ accessToken: 'not-a-jwt', refreshToken: 'r1' });
    await assert.rejects(() => login('alice@example.com', 'secret'), (err) => err instanceof ApiError);

    globalThis.fetch = async () => jsonResponse({
      accessToken: makeJwt({ sub: 'a@b.com', userId: '1', exp: futureExp() }),
    });
    await assert.rejects(() => login('alice@example.com', 'secret'), (err) => err instanceof ApiError);
  });

  it('stores and clears both tokens separately and decodes session claims', () => {
    const accessToken = makeJwt({ sub: 'alice@example.com', userId: 'uuid-123', name: 'Alice', exp: futureExp() });
    saveToken({ accessToken, refreshToken: 'refresh-123' });

    assert.equal(localStorage.getItem(ACCESS_TOKEN_KEY), accessToken);
    assert.equal(localStorage.getItem(REFRESH_TOKEN_KEY), 'refresh-123');
    assert.equal(getAccessToken(), accessToken);
    assert.equal(getRefreshToken(), 'refresh-123');

    const session = readSession();
    assert.deepEqual(session, {
      token: accessToken,
      email: 'alice@example.com',
      userId: 'uuid-123',
      name: 'Alice',
      role: null,
    });

    clearToken();
    assert.equal(getAccessToken(), null);
    assert.equal(getRefreshToken(), null);
    assert.equal(readSession(), null);
  });

  it('keeps session when access token is expired with a refresh token, and clears it otherwise', () => {
    const expiredAccess = makeJwt({ sub: 'a@b.com', userId: '1', exp: pastExp() });
    saveToken({ accessToken: expiredAccess, refreshToken: 'r1' });
    assert.equal(readSession()?.email, 'a@b.com');

    localStorage.removeItem(REFRESH_TOKEN_KEY);
    assert.equal(readSession(), null);
    assert.equal(getAccessToken(), null);
    assert.equal(getRefreshToken(), null);

    localStorage.setItem(ACCESS_TOKEN_KEY, '{"accessToken":"bad"}');
    assert.equal(readSession(), null);
    assert.equal(getAccessToken(), null);
  });

  it('automatically attaches Bearer header on protected requests without overriding explicit headers', async () => {
    const accessToken = makeJwt({ sub: 'a@b.com', userId: '1', exp: futureExp() });
    saveToken({ accessToken, refreshToken: 'r1' });
    const headersSeen = [];

    globalThis.fetch = async (url, init) => {
      headersSeen.push({ url, auth: init.headers.Authorization });
      return jsonResponse({ items: [] });
    };

    await request('/groups?page=0&size=50');
    await request('/notifications');
    await request('/groups', { headers: { Authorization: 'Bearer explicit-token' } });
    await register({ email: 'new@example.com', password: 'password123' });

    assert.equal(headersSeen[0].auth, `Bearer ${accessToken}`);
    assert.equal(headersSeen[1].auth, `Bearer ${accessToken}`);
    assert.equal(headersSeen[2].auth, 'Bearer explicit-token');
    assert.equal(headersSeen[3].auth, undefined);
  });

  it('refreshes once across concurrent 401 responses and retries each request once', async () => {
    const oldAccess = makeJwt({ sub: 'a@b.com', userId: '1', jti: 'old', exp: futureExp() });
    const newAccess = makeJwt({ sub: 'a@b.com', userId: '1', jti: 'new', exp: futureExp() + 60 });
    saveToken({ accessToken: oldAccess, refreshToken: 'old-refresh' });

    let refreshCalls = 0;
    const calls = [];

    globalThis.fetch = async (url, init) => {
      calls.push({ url, auth: init.headers.Authorization });
      if (url.endsWith('/users/refresh')) {
        refreshCalls += 1;
        await new Promise((resolve) => setTimeout(resolve, 15));
        assert.deepEqual(JSON.parse(init.body), { refreshToken: 'old-refresh' });
        return jsonResponse({ accessToken: newAccess, refreshToken: 'new-refresh', tokenType: 'Bearer', expiresIn: 900 });
      }
      if (init.headers.Authorization === `Bearer ${oldAccess}`) {
        return jsonResponse({ detail: 'Expired' }, 401);
      }
      return jsonResponse({ ok: true, path: url });
    };

    const [groupsRes, notifRes] = await Promise.all([
      request('/groups?page=0&size=50'),
      request('/notifications'),
    ]);

    assert.equal(refreshCalls, 1);
    assert.equal(getAccessToken(), newAccess);
    assert.equal(getRefreshToken(), 'new-refresh');
    assert.equal(JSON.parse(groupsRes).ok, true);
    assert.equal(JSON.parse(notifRes).ok, true);
  });

  it('clears tokens and throws 401 when refresh fails', async () => {
    const oldAccess = makeJwt({ sub: 'a@b.com', userId: '1', exp: futureExp() });
    saveToken({ accessToken: oldAccess, refreshToken: 'expired-refresh' });

    let refreshCalls = 0;
    globalThis.fetch = async (url) => {
      if (url.endsWith('/users/refresh')) {
        refreshCalls += 1;
        return jsonResponse({ detail: 'Invalid or expired refresh token' }, 401);
      }
      return jsonResponse({ detail: 'Unauthorized' }, 401);
    };

    await assert.rejects(() => request('/notifications'), (err) => err instanceof ApiError && err.status === 401);
    assert.equal(refreshCalls, 1);
    assert.equal(getAccessToken(), null);
    assert.equal(getRefreshToken(), null);
  });

  it('calls POST /users/logout and clears both local tokens', async () => {
    saveToken({
      accessToken: makeJwt({ sub: 'a@b.com', userId: '1', exp: futureExp() }),
      refreshToken: 'refresh-to-revoke',
    });

    let logoutCall = null;
    globalThis.fetch = async (url, init) => {
      logoutCall = { url, body: JSON.parse(init.body) };
      return new Response(null, { status: 204 });
    };

    await logout();
    assert.ok(logoutCall.url.endsWith('/users/logout'));
    assert.deepEqual(logoutCall.body, { refreshToken: 'refresh-to-revoke' });
    assert.equal(getAccessToken(), null);
    assert.equal(getRefreshToken(), null);
  });

  it('preserves remembered destination and defaults to /dashboard', () => {
    assert.equal(takeDestination(), '/dashboard');
    sessionStorage.setItem('circleup.afterLogin', '/invite/token-123');
    assert.equal(takeDestination(), '/invite/token-123');
    assert.equal(takeDestination(), '/dashboard');
  });
});
