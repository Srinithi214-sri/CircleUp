// Isolated token storage module so api.js and auth.js never form a circular import.
export const ACCESS_TOKEN_KEY = 'circleup.token';
export const REFRESH_TOKEN_KEY = 'circleup.refreshToken';

export function isJwtShaped(value) {
  if (typeof value !== 'string') return false;
  const trimmed = value.trim();
  const parts = trimmed.split('.');
  return parts.length === 3 && parts.every((part) => part.length > 0);
}

export function getAccessToken() {
  return localStorage.getItem(ACCESS_TOKEN_KEY);
}

export function getRefreshToken() {
  return localStorage.getItem(REFRESH_TOKEN_KEY);
}

/** Saves an { accessToken, refreshToken } pair, or separate (accessToken, refreshToken) arguments. */
export function saveTokens(tokenOrPair, refreshToken) {
  if (tokenOrPair && typeof tokenOrPair === 'object') {
    if (tokenOrPair.accessToken) {
      localStorage.setItem(ACCESS_TOKEN_KEY, tokenOrPair.accessToken);
    }
    if (tokenOrPair.refreshToken) {
      localStorage.setItem(REFRESH_TOKEN_KEY, tokenOrPair.refreshToken);
    }
    return;
  }
  if (tokenOrPair) {
    localStorage.setItem(ACCESS_TOKEN_KEY, tokenOrPair);
  }
  if (refreshToken) {
    localStorage.setItem(REFRESH_TOKEN_KEY, refreshToken);
  }
}

export function clearTokens() {
  localStorage.removeItem(ACCESS_TOKEN_KEY);
  localStorage.removeItem(REFRESH_TOKEN_KEY);
}
