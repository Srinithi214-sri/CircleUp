
import { useCallback, useState } from 'react';
import { Link, useNavigate, useOutletContext, useParams } from 'react-router';
import { lower } from '../../groups/format.js';
import { useAction, useLoad } from '../../groups/hooks.js';
import { deleteAlbum, getAlbum, getAlbumPhotos } from '../api.js';
import { ChevronLeftIcon } from '../components/Icons.jsx';
import PhotoCard from '../components/PhotoCard.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';
import UploadPhoto, { PHOTO_INPUT_ID } from '../components/UploadPhoto.jsx';
import { describeMediaError } from '../errors.js';
import { formatAlbumDate } from '../format.js';
import { UPLOADS_NOTE } from './GroupMediaPage.jsx';

// /groups/:groupId/media/albums/:albumId
export default function AlbumPage() {
  const { albumId } = useParams();

  const {
    session,
    groupId,
    base,
    myId,
    nameFor,
    addUpload,
  } = useOutletContext();

  const navigate = useNavigate();

  const [confirming, setConfirming] = useState(false);
  const [notice, setNotice] = useState('');

  const removal = useAction();

  // Load album details
  const loadAlbum = useCallback(
    () => getAlbum(session.token, albumId),
    [session.token, albumId],
  );

  const album = useLoad(loadAlbum);

  // Load saved photos from the backend
  const loadPhotos = useCallback(
    () => getAlbumPhotos(session.token, albumId),
    [session.token, albumId],
  );

  const albumPhotos = useLoad(loadPhotos);

  // Reload photos after a successful deletion
  const photoDeleted = useCallback(
    (mediaId) => {
      setNotice('Photo deleted.');
      albumPhotos.reload();
    },
    [albumPhotos.reload],
  );

  // Reload saved photos after a successful upload
  const photoUploaded = useCallback(
    (...args) => {
      addUpload(...args);
      albumPhotos.reload();
    },
    [addUpload, albumPhotos.reload],
  );

  const backLink = (
    <Link
      className="button button--small media-outline media-back-link"
      to={base}
    >
      <ChevronLeftIcon />
      All albums
    </Link>
  );

  if (album.error) {
    return (
      <>
        {backLink}
        <LoadError
          message={describeMediaError(album.error, 'loadAlbum')}
          onRetry={album.reload}
        />
      </>
    );
  }

  if (!album.data) {
    return (
      <>
        {backLink}
        <Loading>Loading the album…</Loading>
      </>
    );
  }

  const data = album.data;

  if (lower(data.groupId) !== groupId) {
    return (
      <>
        {backLink}
        <Empty
          action={
            <Link
              className="button button--small"
              to={`/groups/${data.groupId}/media/albums/${data.id}`}
            >
              Open album
            </Link>
          }
        >
          This album belongs to another circle.
        </Empty>
      </>
    );
  }

  const mine = lower(data.createdBy) === myId;

  // These are persisted MediaResponse objects from the backend
  const photos = albumPhotos.data || [];

  async function remove() {
    const ok = await removal.run(async () => {
      try {
        await deleteAlbum(session.token, data.id);
      } catch (err) {
        if (err.status !== 404) throw err;
      }
    });

    if (ok) {
      navigate(base, { state: { notice: 'Album deleted.' } });
    }
  }

  return (
    <>
      {backLink}

      <div className="media__heading">
        <h2 className="media-album-title">{data.name}</h2>

        <p className="media__subtitle">
          Shared album · created by {nameFor(data.createdBy)} on{' '}
          {formatAlbumDate(data.createdAt)}
        </p>
      </div>

      {notice && (
        <p className="banner banner--info media-notice" role="status">
          {notice}
        </p>
      )}

      <section
        className="media-section"
        aria-labelledby="media-album-upload-title"
      >
        <h3
          id="media-album-upload-title"
          className="media-label"
        >
          Add a photo to this album
        </h3>

        <UploadPhoto
          groupId={groupId}
          albumId={data.id}
          onUploaded={photoUploaded}
        />
      </section>

      <section
        className="media-section"
        aria-labelledby="media-album-photos-title"
      >
        <h3
          id="media-album-photos-title"
          className="media-label"
        >
          Your uploads to this album
        </h3>

        <p className="media-note">{UPLOADS_NOTE}</p>

        {albumPhotos.error ? (
          <LoadError
            message={describeMediaError(albumPhotos.error, 'loadAlbum')}
            onRetry={albumPhotos.reload}
          />
        ) : albumPhotos.loading && !albumPhotos.data ? (
          <Loading>Loading photos…</Loading>
        ) : photos.length === 0 ? (
          <Empty
            action={
              <button
                type="button"
                className="button button--small"
                onClick={() =>
                  document.getElementById(PHOTO_INPUT_ID)?.focus()
                }
              >
                Upload photo
              </button>
            }
          >
            Photos you add to this album will appear here.
          </Empty>
        ) : (
          <div className="media-photos">
            {photos.map((media) => (
              <PhotoCard
                key={media.id}
                media={media}
                token={session.token}
                canDelete={lower(media.uploadedBy) === myId}
                onDeleted={photoDeleted}
              />
            ))}
          </div>
        )}
      </section>

      {mine && (
        <section
          className="media-section"
          aria-labelledby="media-album-delete-title"
        >
          <h3
            id="media-album-delete-title"
            className="media-label"
          >
            Delete album
          </h3>

          {removal.error && (
            <p className="banner banner--error" role="alert">
              {describeMediaError(removal.error, 'deleteAlbum')}
            </p>
          )}

          {confirming ? (
            <div className="media-card media-confirm">
              <p>
                Delete “{data.name}”? Its photos are kept and stay in the
                circle.
              </p>

              <div className="media-form__actions">
                <button
                  type="button"
                  className="button button--small media-button--danger"
                  onClick={remove}
                  disabled={removal.busy}
                >
                  {removal.busy ? 'Deleting…' : 'Delete album'}
                </button>

                <button
                  type="button"
                  className="button button--small media-outline"
                  onClick={() => setConfirming(false)}
                  disabled={removal.busy}
                >
                  Keep album
                </button>
              </div>
            </div>
          ) : (
            <div className="media-form__actions">
              <button
                type="button"
                className="button button--small media-outline"
                onClick={() => setConfirming(true)}
              >
                Delete album
              </button>
            </div>
          )}
        </section>
      )}
    </>
  );
}
