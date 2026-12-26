// Talks to the APISIX gateway. Every service sits behind it, so this is the only address the app needs.
import {
  clearTokens,
  getAccessToken,
  getRefreshToken,
  isJwtShaped,
  saveTokens,
} from './tokenStorage.js';

export const API_URL = (import.meta.env?.VITE_API_URL ?? 'http://localhost:9080').replace(/\/$/, '');

const PUBLIC_AUTH_PATHS = new Set([
  '/users/login',
  '/users/register',
  '/users/refresh',
  '/users/logout',
]);

export class ApiError extends Error {
  constructor(status, message, fieldErrors = {}) {
    super(message);
    this.status = status;
    this.fieldErrors = fieldErrors;
  }
}

const OFFLINE_MESSAGE = "Can't reach CircleUp. Check that the backend is running, then try again.";

let refreshPromise = null;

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

/** Single-flight POST /users/refresh so concurrent 401s share one rotation call. */
export function refreshSession() {
  if (refreshPromise) return refreshPromise;

  const refreshToken = getRefreshToken();
  if (!refreshToken) {
    clearTokens();
    return Promise.resolve(null);
  }

  refreshPromise = (async () => {
    try {
      const response = await fetch(`${API_URL}/users/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken }),
      });
      if (!response.ok) {
        clearTokens();
        return null;
      }
      const tokens = parseAuthResponse(await response.text());
      saveTokens(tokens);
      return tokens;
    } catch {
      clearTokens();
      return null;
    } finally {
      refreshPromise = null;
    }
  })();

  return refreshPromise;
}

export async function request(
  path,
  { method = 'GET', body, token, headers: extraHeaders, _retried = false } = {},
) {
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

  if (response.status === 401 && !isPublic && !_retried && getRefreshToken()) {
    const refreshed = await refreshSession();
    if (refreshed?.accessToken) {
      const retryHeaders = { ...extraHeaders };
      for (const key of Object.keys(retryHeaders)) {
        if (key.toLowerCase() === 'authorization') delete retryHeaders[key];
      }
      return request(path, {
        method,
        body,
        token: refreshed.accessToken,
        headers: retryHeaders,
        _retried: true,
      });
    }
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

  return new ApiError(status, message, fieldErrors);
}

/** POST /users/login: returns { accessToken, refreshToken, tokenType, expiresIn }. */
export async function login(email, password) {
  const text = await request('/users/login', { method: 'POST', body: { email, password } });
  return parseAuthResponse(text);
}

/** POST /users/logout: revokes the stored refresh token and clears both local tokens. */
export async function logout() {
  const refreshToken = getRefreshToken();
  clearTokens();
  if (!refreshToken) return;
  try {
    await fetch(`${API_URL}/users/logout`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    });
  } catch {
    // Local tokens are already cleared; ignore network errors during sign-out.
  }
}

/** POST /users/register: creates the account. It returns the user but no token, so log in afterwards. */
export async function register(user) {
  const text = await request('/users/register', { method: 'POST', body: user });
  return text ? JSON.parse(text) : null;
}
