import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useOutletContext } from 'react-router';
import { lower } from '../../groups/format.js';
import { useLoad } from '../../groups/hooks.js';
import { getGroupAlbums } from '../api.js';
import CreateAlbum from '../components/CreateAlbum.jsx';
import PhotoCard from '../components/PhotoCard.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';
import UploadPhoto, { PHOTO_INPUT_ID } from '../components/UploadPhoto.jsx';
import { describeMediaError } from '../errors.js';
import { formatAlbumDate } from '../format.js';

export const UPLOADS_NOTE =
  'CircleUp can’t list earlier photos yet, so only the photos you upload during this visit are shown here.';

// /groups/:groupId/media
export default function GroupMediaPage() {
  const { session, groupId, base, myId, nameFor, uploads, addUpload, removeUpload } = useOutletContext();
  const location = useLocation();
  const navigate = useNavigate();
  const [notice, setNotice] = useState(location.state?.notice ?? '');
  const albumNameInput = useRef(null);

  // A notice handed over by another screen ("Album deleted") is shown once, not again after a reload
  useEffect(() => {
    if (location.state?.notice) navigate(location.pathname, { replace: true, state: null });
  }, [location, navigate]);

  const loadAlbums = useCallback(() => getGroupAlbums(session.token, groupId), [session.token, groupId]);
  const albums = useLoad(loadAlbums);
  const albumNames = useMemo(() => new Map((albums.data ?? []).map((a) => [a.id, a.name])), [albums.data]);

  const albumCreated = useCallback(() => {
    setNotice('Album created.');
    albums.reload();
  }, [albums]);

  const photoDeleted = useCallback(
    (mediaId) => {
      removeUpload(mediaId);
      setNotice('Photo deleted.');
    },
    [removeUpload],
  );

  return (
    <>
      {notice && <p className="banner banner--info media-notice" role="status">{notice}</p>}

      <section className="media-section" aria-labelledby="media-upload-title">
        <h2 id="media-upload-title" className="media-label">Upload a photo</h2>
        <UploadPhoto groupId={groupId} albums={albums.data ?? []} onUploaded={addUpload} />
      </section>

      <section className="media-section" aria-labelledby="media-albums-title">
        <h2 id="media-albums-title" className="media-label">Shared albums</h2>
        <CreateAlbum groupId={groupId} token={session.token} inputRef={albumNameInput} onCreated={albumCreated} />

        {albums.error ? (
          <LoadError message={describeMediaError(albums.error, 'loadAlbums')} onRetry={albums.reload} />
        ) : !albums.data ? (
          <Loading>Loading albums…</Loading>
        ) : albums.data.length === 0 ? (
          <Empty
            action={
              <button type="button" className="button button--small" onClick={() => albumNameInput.current?.focus()}>
                Create album
              </button>
            }
          >
            The circle’s shared albums will appear here.
          </Empty>
        ) : (
          <ul className="media-albums">
            {albums.data.map((album) => {
              const mine = lower(album.createdBy) === myId;
              return (
                <li key={album.id}>
                  <Link className={`media-card media-album${mine ? ' media-card--mine' : ''}`} to={`${base}/albums/${album.id}`}>
                    <span className="media-album__name">{album.name}</span>
                    <span className="media-album__meta">
                      Created by {nameFor(album.createdBy)} · {formatAlbumDate(album.createdAt)}
                    </span>
                  </Link>
                </li>
              );
            })}
          </ul>
        )}
      </section>

      <section className="media-section" aria-labelledby="media-uploads-title">
        <h2 id="media-uploads-title" className="media-label">Your uploads</h2>
        <p className="media-note">{UPLOADS_NOTE}</p>
        {uploads.length === 0 ? (
          <Empty
            action={
              <button
                type="button"
                className="button button--small"
                onClick={() => document.getElementById(PHOTO_INPUT_ID)?.focus()}
              >
                Upload photo
              </button>
            }
          >
            Photos you upload will appear here.
          </Empty>
        ) : (
          <div className="media-photos">
            {uploads.map(({ media, albumId }) => (
              <PhotoCard
                key={media.id}
                media={media}
                token={session.token}
                albumName={albumId ? albumNames.get(albumId) : null}
                canDelete={lower(media.uploadedBy) === myId}
                onDeleted={photoDeleted}
              />
            ))}
          </div>
        )}
      </section>
    </>
  );
}
