// Talks to the APISIX gateway. Every service sits behind it, so this is the only address the app needs.
import { clearToken, getAccessToken, getRefreshToken, isExpired, isJwtShaped, saveTokens } from './auth.js';
import { unsubscribeFromPush } from './features/notifications/push.js';

export const API_URL = (import.meta.env?.VITE_API_URL ?? 'http://localhost:9080').replace(/\/$/, '');

const PUBLIC_AUTH_PATHS = new Set([
  '/users/login',
  '/users/register',
  '/users/refresh',
  '/users/logout',
]);

export class ApiError extends Error {
  // data: the whole error body, for screens that need more than the message (an invite's "reason", say)
  constructor(status, message, fieldErrors = {}, data = null) {
    super(message);
    this.status = status;
    this.fieldErrors = fieldErrors;
    this.data = data;
  }
}

const OFFLINE_MESSAGE = "Can't reach CircleUp. Check that the backend is running, then try again.";

function isPublicAuthPath(path) {
  const pathname = String(path).split('?')[0];
  return PUBLIC_AUTH_PATHS.has(pathname);
}

function hasAuthorizationHeader(headers) {
  return Object.keys(headers).some((key) => key.toLowerCase() === 'authorization');
}

function parseAuthResponse(text) {
  let data;
  try {
    data = JSON.parse(text);
  } catch {
    throw new ApiError(502, 'Unexpected authentication response from server.');
  }

  const accessToken = typeof data?.accessToken === 'string' ? data.accessToken.trim() : '';
  const refreshToken = typeof data?.refreshToken === 'string' ? data.refreshToken.trim() : '';

  if (!isJwtShaped(accessToken)) {
    throw new ApiError(502, 'Authentication response is missing a valid access token.');
  }
  if (!refreshToken) {
    throw new ApiError(502, 'Authentication response is missing a refresh token.');
  }

  return {
    accessToken,
    refreshToken,
    tokenType: typeof data.tokenType === 'string' ? data.tokenType : 'Bearer',
    expiresIn: data.expiresIn,
  };
}

async function send(path, { method = 'GET', body, token, headers: extraHeaders } = {}) {
  const headers = { ...extraHeaders };
  if (body !== undefined && !Object.keys(headers).some((k) => k.toLowerCase() === 'content-type')) {
    headers['Content-Type'] = 'application/json';
  }

  const isPublic = isPublicAuthPath(path);
  if (!hasAuthorizationHeader(headers) && !isPublic) {
    const authToken = token || getAccessToken();
    if (authToken) headers.Authorization = `Bearer ${authToken}`;
  } else if (!hasAuthorizationHeader(headers) && token) {
    headers.Authorization = `Bearer ${token}`;
  }

  let response;
  try {
    response = await fetch(`${API_URL}${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    // fetch only throws when no response came back at all: server down, or CORS blocked it.
    throw new ApiError(0, OFFLINE_MESSAGE);
  }

  const text = await response.text();
  if (response.ok) return text;

  throw toApiError(response.status, text);
}

// Spring answers with problem details ({ detail, errors }); the gateway's rate limiter answers
// with { error_msg }. Anything else gets a message based on the status code.
function toApiError(status, text) {
  let data = null;
  try {
    data = JSON.parse(text);
  } catch {
    // not JSON
  }

  const fieldErrors = data && typeof data.errors === 'object' && data.errors !== null ? data.errors : {};
  const message =
    data?.detail ||
    data?.message ||
    data?.error_msg ||
    (status === 401 ? 'Your session has ended. Log in again.' :
     status === 429 ? 'Too many attempts. Wait a minute, then try again.' :
     status >= 500 ? 'Something went wrong on our side. Try again in a moment.' :
     `Request failed (${status}).`);

  return new ApiError(status, message, fieldErrors, data && typeof data === 'object' ? data : null);
}

/**
 * Sends a request. Public auth routes bypass Bearer headers. Protected routes automatically attach
 * the saved access token (without overwriting an explicit Authorization header) and, if the gateway
 * answers 401, refresh once across tabs/requests and retry once.
 */
export async function request(path, options = {}) {
  const isPublic = isPublicAuthPath(path);
  if (isPublic) return send(path, options);

  const explicitAuth = hasAuthorizationHeader(options.headers ?? {});
  if (explicitAuth) return send(path, options);

  const usedToken = options.token || getAccessToken();
  try {
    return await send(path, usedToken ? { ...options, token: usedToken } : options);
  } catch (error) {
    if (error.status !== 401 || !getRefreshToken()) throw error;
    const nextToken = await refreshTokens(usedToken);
    if (!nextToken) throw error;
    return send(path, { ...options, token: nextToken });
  }
}

/** An access token that still works, refreshed first if it has run out. */
export async function currentToken() {
  const token = getAccessToken();
  return token && !isExpired(token) ? token : refreshTokens(token);
}

/** Single-flight POST /users/refresh helper returning token pair or null. */
export async function refreshSession() {
  try {
    await refreshTokens(getAccessToken());
    const accessToken = getAccessToken();
    const refreshToken = getRefreshToken();
    return accessToken && refreshToken ? { accessToken, refreshToken } : null;
  } catch {
    return null;
  }
}

// A refresh token works only once, so two refreshes must never run together:
// "refreshing" covers requests in this tab, the browser lock covers other tabs.
let refreshing = null;

function refreshTokens(oldToken) {
  refreshing ??= oneTabAtATime(() => refreshNow(oldToken)).finally(() => {
    refreshing = null;
  });
  return refreshing;
}

function oneTabAtATime(run) {
  return typeof navigator !== 'undefined' && navigator.locks
    ? navigator.locks.request('circleup.refresh', run)
    : run();
}

async function refreshNow(oldToken) {
  // Another tab may have refreshed while we waited for the lock
  const saved = getAccessToken();
  if (saved && saved !== oldToken && !isExpired(saved)) return saved;

  const refreshToken = getRefreshToken();
  if (!refreshToken) {
    clearToken();
    throw new ApiError(401, 'Your session has ended. Log in again.');
  }

  let tokens;
  try {
    tokens = parseAuthResponse(await send('/users/refresh', { method: 'POST', body: { refreshToken } }));
  } catch (error) {
    if (error.status === 401 && (await otherTabRefreshed(refreshToken))) return getAccessToken();
    clearToken();
    throw error;
  }
  // Logged out while the answer was on its way: don't log back in
  if (getRefreshToken() !== refreshToken) throw new ApiError(401, 'Your session has ended. Log in again.');
  saveTokens(tokens);
  return tokens.accessToken;
}

// What one tab saves in localStorage reaches the others a moment later. So a refused refresh token may
// just mean another tab used it first: give that tab's new tokens up to a second to show up here.
async function otherTabRefreshed(usedToken) {
  for (let i = 0; i < 10; i++) {
    const saved = getRefreshToken();
    if (saved !== usedToken) return saved !== null; // null: logged out in the other tab
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  return false;
}

/** POST /users/login: returns validated { accessToken, refreshToken, tokenType, expiresIn }. */
export async function login(email, password) {
  const text = await request('/users/login', { method: 'POST', body: { email, password } });
  return parseAuthResponse(text);
}

/** Logs out here straight away, and tells the server to cancel the refresh token. */
export async function logout() {
  const refreshToken = getRefreshToken();
  clearToken();
  // No pop-ups for the next person who uses this browser. The server notices by itself and forgets it.
  // Not awaited: the browser's push server may be slow, and the refresh token must be cancelled anyway.
  unsubscribeFromPush().catch(() => {});
  if (!refreshToken) return;
  try {
    await send('/users/logout', { method: 'POST', body: { refreshToken } });
  } catch {
    // Offline: this browser is logged out anyway, and the refresh token expires by itself
  }
}

/** POST /users/register: creates the account. It returns the user but no token, so log in afterwards. */
export async function register(user) {
  const text = await request('/users/register', { method: 'POST', body: user });
  return text ? JSON.parse(text) : null;
}
