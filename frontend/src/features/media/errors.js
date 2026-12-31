// Friendly words for media-service's answers, per action. Its own messages can contain ids, so
// they're never shown as they are.
const NOT_MEMBER = 'You’re not a member of this circle any more.';
const onlyOwner = (ownerText) => (error) => (/^Only/.test(error.message) ? ownerText : NOT_MEMBER);

const COMMON = {
  413: 'That photo is larger than 10 MB. Choose a smaller one.',
  429: 'Too many requests. Wait a minute, then try again.',
  502: 'Photo storage isn’t available right now. Try again in a moment.',
  503: 'We couldn’t check that you’re in this circle. Try again in a moment.',
};

const BY_ACTION = {
  upload: {
    400: (error) =>
      /album/i.test(error.message)
        ? 'That album isn’t part of this circle. Choose another album, or none.'
        : 'That file isn’t a JPEG, PNG, GIF or WebP image, or it’s empty. Choose another photo.',
    403: NOT_MEMBER,
    404: 'That album doesn’t exist any more. Choose another album, or none.',
  },
  thumbnail: { 403: 'You don’t have access to this photo any more.', 404: 'This photo has no preview.' },
  download: { 403: 'You don’t have access to this photo any more.', 404: 'This photo doesn’t exist any more.' },
  deletePhoto: {
    403: onlyOwner('Only the person who uploaded a photo can delete it.'),
    404: 'This photo has already been deleted.',
  },
  createAlbum: { 400: 'Enter an album name of 1 to 100 characters.', 403: NOT_MEMBER },
  loadAlbums: { 403: NOT_MEMBER },

  loadPhotos: { 403: NOT_MEMBER },
  // Adding and removing; removing only fails for reasons in COMMON
  favorite: { 403: 'You don’t have access to this photo any more.', 404: 'This photo doesn’t exist any more.' },


  loadAlbum: {
    400: 'This album doesn’t exist. Check the link.',
    403: 'You can’t open this album because you’re not a member of its circle.',
    404: 'This album doesn’t exist any more. It may have been deleted.',
  },
  deleteAlbum: {
    403: onlyOwner('Only the person who created an album can delete it.'),
    404: 'This album has already been deleted.',
  },
};

export function describeMediaError(error, action) {
  if (!error) return '';
  const message = BY_ACTION[action]?.[error.status] ?? COMMON[error.status];
  if (typeof message === 'function') return message(error);
  if (message) return message;
  if (error.status === 0) return error.message; // offline
  return 'Something went wrong. Try again in a moment.';
}
