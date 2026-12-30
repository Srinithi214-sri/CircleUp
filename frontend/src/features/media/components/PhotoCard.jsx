import { useEffect, useState } from 'react';
import { useAuthRedirect } from '../../groups/hooks.js';
import { deletePhoto, downloadPhoto, favoritePhoto, getThumbnail, unfavoritePhoto } from '../api.js';
import { describeMediaError } from '../errors.js';
import { formatDateTime, formatSize } from '../format.js';
import { BookmarkIcon, DownloadIcon, ImageIcon, TrashIcon } from './Icons.jsx';

function saveBlob(blob, fileName) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName || 'photo';
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

// media: a MediaResponse from an upload. Shown on the current user's own colours: they uploaded it.
// circleName: shown in the details, for a photo from another circle (Favorites).
// onFavoriteChange(mediaId, favorite): optional, called once the server has saved a change.
export default function PhotoCard({ media, token, albumName, circleName, canDelete, onDeleted, onFavoriteChange }) {
  const onAuthError = useAuthRedirect();
  const [thumbnail, setThumbnail] = useState({ url: null, failed: false });
  const [downloading, setDownloading] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState('');
  const [favorite, setFavorite] = useState(Boolean(media.favorite));
  const [savingFavorite, setSavingFavorite] = useState(false);

  // Follow the server's value when the list is reloaded with a different one
  const [favoriteFromServer, setFavoriteFromServer] = useState(media.favorite);
  if (favoriteFromServer !== media.favorite) {
    setFavoriteFromServer(media.favorite);
    setFavorite(Boolean(media.favorite));
  }

  useEffect(() => {
    if (!media.hasThumbnail) return undefined;
    let active = true;
    let url = null;
    getThumbnail(media.id)
      .then((blob) => {
        if (!active) return;
        url = URL.createObjectURL(blob);
        setThumbnail({ url, failed: false });
      })
      .catch((err) => {
        if (active && !onAuthError(err)) setThumbnail({ url: null, failed: true });
      });
    return () => {
      active = false;
      if (url) URL.revokeObjectURL(url);
    };
  }, [media.id, media.hasThumbnail, onAuthError]);

  async function download() {
    if (downloading) return;
    setDownloading(true);
    setError('');
    try {
      // The gateway doesn't expose Content-Disposition to the page, so the name comes from MediaResponse
      saveBlob(await downloadPhoto(media.id), media.fileName);
    } catch (err) {
      if (!onAuthError(err)) setError(describeMediaError(err, 'download'));
    } finally {
      setDownloading(false);
    }
  }

  // Shown at once; put back if the server doesn't save it
  async function toggleFavorite(event) {
    event.preventDefault();
    event.stopPropagation(); // never the card's own action
    if (savingFavorite) return;
    const next = !favorite;
    setFavorite(next);
    setSavingFavorite(true);
    setError('');
    try {
      await (next ? favoritePhoto : unfavoritePhoto)(token, media.id);
      setSavingFavorite(false);
      onFavoriteChange?.(media.id, next);
    } catch (err) {
      setFavorite(!next);
      setSavingFavorite(false);
      if (!onAuthError(err)) setError(describeMediaError(err, 'favorite'));
    }
  }

  async function remove() {
    if (deleting) return;
    setDeleting(true);
    setError('');
    try {
      await deletePhoto(token, media.id);
      onDeleted(media.id);
    } catch (err) {
      if (onAuthError(err)) return;
      if (err.status === 404) {
        onDeleted(media.id);
        return;
      }
      setError(describeMediaError(err, 'deletePhoto'));
      setDeleting(false);
      setConfirming(false);
    }
  }

  const previewText = !media.hasThumbnail
    ? 'No preview for this photo'
    : thumbnail.failed
      ? 'Preview unavailable'
      : 'Loading preview…';

  return (
    <article className="media-card media-card--mine media-photo">
      <div className="media-thumb">
        {thumbnail.url ? (
          <img src={thumbnail.url} alt={`Preview of ${media.fileName}`} />
        ) : (
          <div className="media-thumb__empty" role={media.hasThumbnail && !thumbnail.failed ? 'status' : undefined}>
            <ImageIcon />
            <span>{previewText}</span>
          </div>
        )}
        <button
          type="button"
          className={`media-favorite${favorite ? ' media-favorite--on' : ''}`}
          onClick={toggleFavorite}
          aria-pressed={favorite}
          aria-busy={savingFavorite}
          aria-label={favorite ? `Remove ${media.fileName} from favorites` : `Add ${media.fileName} to favorites`}
          title={favorite ? 'Remove from favorites' : 'Add to favorites'}
        >
          <BookmarkIcon filled={favorite} />
        </button>
      </div>

      <div className="media-photo__body">
        <p className="media-photo__name">{media.fileName}</p>
        <p className="media-photo__meta">
          {formatSize(media.fileSize)} · {formatDateTime(media.createdAt)}
          {albumName ? ` · ${albumName}` : ''}
          {circleName ? ` · ${circleName}` : ''}
        </p>

        {error && <p className="banner banner--error" role="alert">{error}</p>}

        {confirming ? (
          <div className="media-confirm" role="group" aria-label="Delete this photo?">
            <p>Delete this photo for everyone in the circle?</p>
            <div className="media-form__actions">
              <button type="button" className="button button--small media-button--danger" onClick={remove} disabled={deleting}>
                {deleting ? 'Deleting…' : 'Delete photo'}
              </button>
              <button type="button" className="button button--ghost" onClick={() => setConfirming(false)} disabled={deleting}>
                Keep photo
              </button>
            </div>
          </div>
        ) : (
          <div className="media-form__actions">
            <button type="button" className="button button--ghost" onClick={download} disabled={downloading}>
              <DownloadIcon />
              {downloading ? 'Downloading…' : 'Download photo'}
            </button>
            {canDelete && (
              <button type="button" className="button button--ghost" onClick={() => setConfirming(true)}>
                <TrashIcon />
                Delete photo
              </button>
            )}
          </div>
        )}
      </div>
    </article>
  );
}
