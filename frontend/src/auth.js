// Keeps the login token in localStorage and reads the user's details out of it.
// The token is a JWT signed by authentication-service: sub = email, plus userId, name, role and exp.
// Here we only *read* it; the gateway is what checks the signature on every request.

const KEY = 'circleup.token';

export function saveToken(token) {
  localStorage.setItem(KEY, token);
}

export function clearToken() {
  localStorage.removeItem(KEY);
}

function decodePayload(token) {
  const part = token.split('.')[1];
  if (!part) return null;
  const base64 = part.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(part.length / 4) * 4, '=');
  const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  return JSON.parse(new TextDecoder().decode(bytes));
}

/** The current session, or null when there's no token or it has expired. */
export function readSession() {
  const token = localStorage.getItem(KEY);
  if (!token) return null;

  try {
    const claims = decodePayload(token);
    if (!claims || (claims.exp && claims.exp * 1000 <= Date.now())) {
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
