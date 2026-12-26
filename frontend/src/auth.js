// Keeps the login token in localStorage and reads the user's details out of it.
// The token is a JWT signed by authentication-service: sub = email, plus userId, name, role and exp.
// Here we only *read* it; the gateway is what checks the signature on every request.

const ACCESS_KEY = 'circleup.token';
const REFRESH_KEY = 'circleup.refreshToken';

export function saveTokens({ accessToken, refreshToken }) {
  localStorage.setItem(ACCESS_KEY, accessToken);
  localStorage.setItem(REFRESH_KEY, refreshToken);
}

export function clearToken() {
  localStorage.removeItem(ACCESS_KEY);
  localStorage.removeItem(REFRESH_KEY);
}

export const getAccessToken = () => localStorage.getItem(ACCESS_KEY);
export const getRefreshToken = () => localStorage.getItem(REFRESH_KEY);

/** true when the token has run out, or will within 30 seconds. */
export function isExpired(token) {
  try {
    return decodePayload(token).exp * 1000 <= Date.now() + 30_000;
  } catch {
    return true;
  }
}

// Where to go after logging in, when a logged-out person opened a link such as /join/K7QM3XPA9R.
// sessionStorage, not router state, so it survives switching between the login and register forms.
const AFTER_LOGIN_KEY = 'circleup.afterLogin';

export function rememberDestination(path) {
  sessionStorage.setItem(AFTER_LOGIN_KEY, path);
}

/** The remembered page (and forgets it), or /dashboard. */
export function takeDestination() {
  const path = sessionStorage.getItem(AFTER_LOGIN_KEY);
  sessionStorage.removeItem(AFTER_LOGIN_KEY);
  // Only paths inside this app, never a full address someone could have planted
  return path && path.startsWith('/') && !path.startsWith('//') ? path : '/dashboard';
}

function decodePayload(token) {
  const part = token.split('.')[1];
  if (!part) return null;
  const base64 = part.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(part.length / 4) * 4, '=');
  const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  return JSON.parse(new TextDecoder().decode(bytes));
}

/** The current session, or null when there's no token, or it has expired and can't be refreshed. */
export function readSession() {
  const token = getAccessToken();
  if (!token) return null;

  try {
    const claims = decodePayload(token);
    if (!claims || (isExpired(token) && !getRefreshToken())) {
      clearToken();
      return null;
    }
    return {
      token,
      email: claims.sub,
      userId: claims.userId,
      name: claims.name || claims.sub,
    };
  } catch {
    clearToken();
    return null;
  }
}
