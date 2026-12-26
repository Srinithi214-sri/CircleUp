export const MAX_PHOTO_BYTES = 10 * 1024 * 1024;
export const MAX_ALBUM_NAME = 100;
export const PHOTO_TYPES = 'image/jpeg,image/png,image/gif,image/webp';

export function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });
const dateOnly = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });

// MediaResponse.createdAt is an instant (with Z)
export const formatDateTime = (value) => dateTime.format(new Date(value));

// AlbumResponse.createdAt has no time zone, so only its calendar date is shown
export function formatAlbumDate(value) {
  const [year, month, day] = String(value).slice(0, 10).split('-').map(Number);
  return year ? dateOnly.format(new Date(year, month - 1, day)) : '';
}

// The same first-bytes check as media-service, for early feedback; the server still decides
const SIGNATURES = [
  [0xff, 0xd8, 0xff], // JPEG
  [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], // PNG
  [0x47, 0x49, 0x46, 0x38, 0x37, 0x61], // GIF87a
  [0x47, 0x49, 0x46, 0x38, 0x39, 0x61], // GIF89a
];
const startsWith = (bytes, prefix, offset = 0) => prefix.every((b, i) => bytes[offset + i] === b);

function isSupportedImage(bytes) {
  if (SIGNATURES.some((signature) => startsWith(bytes, signature))) return true;
  // WebP: "RIFF", 4 size bytes, "WEBP"
  return startsWith(bytes, [0x52, 0x49, 0x46, 0x46]) && startsWith(bytes, [0x57, 0x45, 0x42, 0x50], 8);
}

/** '' when the file looks uploadable, otherwise what to fix. */
export async function checkPhoto(file) {
  if (!file) return 'Choose a photo to upload.';
  if (file.size === 0) return 'That file is empty. Choose another photo.';
  if (file.size > MAX_PHOTO_BYTES) return `That photo is ${formatSize(file.size)}. Choose one of 10 MB or less.`;
  try {
    const header = new Uint8Array(await file.slice(0, 12).arrayBuffer());
    return isSupportedImage(header) ? '' : 'That file isn’t a JPEG, PNG, GIF or WebP image. Choose another photo.';
  } catch {
    return 'That file couldn’t be read. Choose another photo.';
  }
}
