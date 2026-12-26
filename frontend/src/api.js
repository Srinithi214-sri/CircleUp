import { clearToken, getAccessToken, getRefreshToken, isExpired, saveTokens } from './auth.js';

// Talks to the APISIX gateway. Every service sits behind it, so this is the only address the app needs.
export const API_URL = (import.meta.env.VITE_API_URL ?? 'http://localhost:9080').replace(/\/$/, '');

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

async function send(path, { method = 'GET', body, token, headers: extraHeaders } = {}) {
  const headers = { ...extraHeaders };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;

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
 * Sends a request. When it needs a login (a token was passed), it uses the newest saved access token,
 * and if the gateway still answers 401 it refreshes once and tries again.
 */
export async function request(path, options = {}) {
  if (!options.token) return send(path, options);

  const token = await currentToken();
  try {
    return await send(path, { ...options, token });
  } catch (error) {
    if (error.status !== 401) throw error;
    return send(path, { ...options, token: await refreshTokens(token) });
  }
}

/** An access token that still works, refreshed first if it has run out. */
export async function currentToken() {
  const token = getAccessToken();
  return token && !isExpired(token) ? token : refreshTokens(token);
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
  return navigator.locks ? navigator.locks.request('circleup.refresh', run) : run();
}

async function refreshNow(oldToken) {
  // Another tab may have refreshed while we waited for the lock
  const saved = getAccessToken();
  if (saved && saved !== oldToken && !isExpired(saved)) return saved;

  const refreshToken = getRefreshToken();
  if (!refreshToken) throw new ApiError(401, 'Your session has ended. Log in again.');

  let tokens;
  try {
    tokens = JSON.parse(await send('/users/refresh', { method: 'POST', body: { refreshToken } }));
  } catch (error) {
    if (error.status === 401 && (await otherTabRefreshed(refreshToken))) return getAccessToken();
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

/** POST /users/login: returns { accessToken, refreshToken, tokenType, expiresIn }. */
export async function login(email, password) {
  return JSON.parse(await request('/users/login', { method: 'POST', body: { email, password } }));
}

/** Logs out here straight away, and tells the server to cancel the refresh token. */
export async function logout() {
  const refreshToken = getRefreshToken();
  clearToken();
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
