// Calls for media-service, through the gateway route "media-service" (/api/media, /api/media/*).
import { API_URL, ApiError, currentToken, refreshSession, request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);
const id = (value) => encodeURIComponent(value);

const OFFLINE_MESSAGE = "Can't reach CircleUp. Check that the backend is running, then try again.";

// request() sends JSON and reads text, so the multipart upload and image bytes use fetch directly,
// with the same token handling: a fresh token first, then one refresh and retry on 401.
async function sendRaw(path, init = {}) {
  let response = await fetchWithToken(path, init, await currentToken());
  if (response.status === 401) {
    const refreshed = await refreshSession();
    if (refreshed) response = await fetchWithToken(path, init, refreshed.accessToken);
  }
  if (!response.ok) throw await toApiError(response);
  return response;
}

async function fetchWithToken(path, init, token) {
  try {
    return await fetch(`${API_URL}${path}`, {
      ...init,
      // No Content-Type: for FormData the browser adds it, with the multipart boundary
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
  } catch {
    throw new ApiError(0, OFFLINE_MESSAGE);
  }
}

// media-service answers { status, error, message }; the gateway's rate limiter { error_msg }
async function toApiError(response) {
  let data = null;
  try {
    data = JSON.parse(await response.text());
  } catch {
    // not JSON
  }
  const message = data?.message || data?.error_msg || `Request failed (${response.status}).`;
  return new ApiError(response.status, message, {}, data && typeof data === 'object' ? data : null);
}

/** POST /api/media (multipart): file, plus groupId, plus albumId (needs groupId). Returns MediaResponse. */
export async function uploadPhoto({ file, groupId, albumId }) {
  const form = new FormData();
  form.append('file', file);
  if (groupId) form.append('groupId', groupId);
  if (albumId) form.append('albumId', albumId);
  const response = await sendRaw('/api/media', { method: 'POST', body: form });
  return parse(await response.text());
}

/** GET /api/media/{id}/thumbnail: the JPEG thumbnail as a Blob. 404 when the photo has none. */
export async function getThumbnail(mediaId) {
  const response = await sendRaw(`/api/media/${id(mediaId)}/thumbnail`);
  return response.blob();
}

/** GET /api/media/{id}/download: the original photo as a Blob. */
export async function downloadPhoto(mediaId) {
  const response = await sendRaw(`/api/media/${id(mediaId)}/download`);
  return response.blob();
}

/** DELETE /api/media/{id}: the uploader only, and for a group photo only while still a member. */
export async function deletePhoto(token, mediaId) {
  await request(`/api/media/${id(mediaId)}`, { method: 'DELETE', token });
}

/** POST /api/media/albums: { name (1-100 characters), groupId }. Any member. Returns AlbumResponse. */
export async function createAlbum(token, { name, groupId }) {
  return parse(await request('/api/media/albums', { method: 'POST', token, body: { name, groupId } }));
}

/** GET /api/media/albums/group/{groupId}: the circle's albums, newest first. Members only. */
export async function getGroupAlbums(token, groupId) {
  return parse(await request(`/api/media/albums/group/${id(groupId)}`, { token }));
}

/** GET /api/media/albums/{albumId}: { id, name, groupId, createdBy, createdAt }. Members of its circle only. */
export async function getAlbum(token, albumId) {
  return parse(await request(`/api/media/albums/${id(albumId)}`, { token }));
}


/** GET /api/media/groups/{groupId}/photos: your own saved photos in the circle, newest first. Members only. */
export async function getMyGroupPhotos(token, groupId) {
  return parse(await request(`/api/media/groups/${id(groupId)}/photos`, { token }));
}

/** GET /api/media/albums/{albumId}/photos: saved photos in an album. Members only. */
export async function getAlbumPhotos(token, albumId) {
  return parse(await request(`/api/media/albums/${id(albumId)}/photos`, { token }));
}

/** PUT /api/media/{id}/favorite: favorites a photo you can view. Repeating it is safe. */
export async function favoritePhoto(token, mediaId) {
  await request(`/api/media/${id(mediaId)}/favorite`, { method: 'PUT', token });
}

/** DELETE /api/media/{id}/favorite: removes your favorite. Repeating it is safe. */
export async function unfavoritePhoto(token, mediaId) {
  await request(`/api/media/${id(mediaId)}/favorite`, { method: 'DELETE', token });
}

/** GET /api/media/favorites: your favorites you can still view, most recently favorited first. */
export async function getFavorites(token) {
  return parse(await request('/api/media/favorites', { token }));
}

/** DELETE /api/media/albums/{albumId}: its creator only, while still a member. Its photos are kept. */
export async function deleteAlbum(token, albumId) {
  await request(`/api/media/albums/${id(albumId)}`, { method: 'DELETE', token });
}

// ---------- UPI QR: each user's own payment QR (media-service UpiQrController) ----------
// UpiQrResponse is { ownerId, contentType, fileSize, createdAt, updatedAt }; the image itself only
// comes from the /image endpoints, as bytes. 404 means no QR has been uploaded.

/** PUT /api/media/upi-qr (multipart file): uploads your QR, or replaces it. Returns UpiQrResponse. */
export async function uploadUpiQr(file) {
  const form = new FormData();
  form.append('file', file);
  const response = await sendRaw('/api/media/upi-qr', { method: 'PUT', body: form });
  return parse(await response.text());
}

/** GET /api/media/upi-qr: your QR's UpiQrResponse. 404 when you haven't uploaded one. */
export async function getMyUpiQr() {
  const response = await sendRaw('/api/media/upi-qr');
  return parse(await response.text());
}

/** GET /api/media/upi-qr/image: your QR image as a Blob. */
export async function getMyUpiQrImage() {
  const response = await sendRaw('/api/media/upi-qr/image');
  return response.blob();
}

/** DELETE /api/media/upi-qr: removes your QR. 404 when there is none. */
export async function deleteUpiQr() {
  await sendRaw('/api/media/upi-qr', { method: 'DELETE' });
}

/**
 * GET /api/media/upi-qr/users/{ownerId}?groupId=: another member's UpiQrResponse. Both of you must
 * be in groupId (403 otherwise); 404 when they haven't uploaded one.
 */
export async function getMemberUpiQr(ownerId, groupId) {
  const response = await sendRaw(`/api/media/upi-qr/users/${id(ownerId)}?groupId=${id(groupId)}`);
  return parse(await response.text());
}

/** GET /api/media/upi-qr/users/{ownerId}/image?groupId=: their QR image as a Blob, same rules. */
export async function getMemberUpiQrImage(ownerId, groupId) {
  const response = await sendRaw(`/api/media/upi-qr/users/${id(ownerId)}/image?groupId=${id(groupId)}`);
  return response.blob();
}
