// Talks to the APISIX gateway. Every service sits behind it, so this is the only address the app needs.
export const API_URL = (import.meta.env.VITE_API_URL ?? 'http://localhost:9080').replace(/\/$/, '');

export class ApiError extends Error {
  constructor(status, message, fieldErrors = {}) {
    super(message);
    this.status = status;
    this.fieldErrors = fieldErrors;
  }
}

const OFFLINE_MESSAGE = "Can't reach CircleUp. Check that the backend is running, then try again.";

export async function request(path, { method = 'GET', body, token } = {}) {
  const headers = {};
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

  return new ApiError(status, message, fieldErrors);
}

/** POST /users/login: the response body is the JWT itself, as plain text. */
export async function login(email, password) {
  const token = await request('/users/login', { method: 'POST', body: { email, password } });
  return token.trim();
}

/** POST /users/register: creates the account. It returns the user but no token, so log in afterwards. */
export async function register(user) {
  const text = await request('/users/register', { method: 'POST', body: user });
  return text ? JSON.parse(text) : null;
}

/** GET /groups: the groups the logged-in user belongs to. */
export async function getMyGroups(token, { page = 0, size = 20 } = {}) {
  const text = await request(`/groups?page=${page}&size=${size}`, { token });
  return JSON.parse(text);
}
