import { useCallback, useState } from 'react';
import { Link, useOutletContext } from 'react-router';
import { lower } from '../../groups/format.js';
import { useLoad } from '../../groups/hooks.js';
import { getFavorites } from '../api.js';
import { ChevronLeftIcon } from '../components/Icons.jsx';
import PhotoCard from '../components/PhotoCard.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';
import { describeMediaError } from '../errors.js';

// /groups/:groupId/media/favorites: your favorites from every circle you're still in, most recently
// favorited first. Photos from other circles show that circle's name.
export default function FavoritesPage() {
  const { session, groupId, base, myId, circleNameFor } = useOutletContext();
  const [notice, setNotice] = useState('');

  const loadFavorites = useCallback(() => getFavorites(session.token), [session.token]);
  const favorites = useLoad(loadFavorites);

  // Cards taken off this page once the server confirmed it: unfavorited or deleted
  const [removed, setRemoved] = useState(() => new Set());
  const takeOff = useCallback((mediaId) => setRemoved((set) => new Set(set).add(mediaId)), []);

  const favoriteChanged = useCallback(
    (mediaId, favorite) => {
      if (favorite) return;
      takeOff(mediaId);
      setNotice('Removed from favorites.');
    },
    [takeOff],
  );

  const photoDeleted = useCallback(
    (mediaId) => {
      takeOff(mediaId);
      setNotice('Photo deleted.');
    },
    [takeOff],
  );

  const photos = (favorites.data ?? []).filter((media) => !removed.has(media.id));

  return (
    <>
      <Link className="button button--small media-outline media-back-link" to={base}>
        <ChevronLeftIcon />
        All photos
      </Link>

      {notice && <p className="banner banner--info media-notice" role="status">{notice}</p>}

      <section className="media-section" aria-labelledby="media-favorites-title">
        <h2 id="media-favorites-title" className="media-label">Favorites</h2>
        <p className="media-note">Your bookmarked photos from your circles. Only you can see your favorites.</p>

        {favorites.error ? (
          <LoadError message={describeMediaError(favorites.error)} onRetry={favorites.reload} />
        ) : !favorites.data ? (
          <Loading>Loading your favorites…</Loading>
        ) : photos.length === 0 ? (
          <Empty action={<Link className="button button--small" to={base}>Go to photos</Link>}>
            Photos you bookmark will appear here.
          </Empty>
        ) : (
          <div className="media-photos">
            {photos.map((media) => (
              <PhotoCard
                key={media.id}
                media={media}
                token={session.token}
                circleName={media.groupId && lower(media.groupId) !== groupId ? circleNameFor(media.groupId) : null}
                canDelete={lower(media.uploadedBy) === myId}
                onDeleted={photoDeleted}
                onFavoriteChange={favoriteChanged}
              />
            ))}
          </div>
        )}
      </section>
    </>
  );
}
