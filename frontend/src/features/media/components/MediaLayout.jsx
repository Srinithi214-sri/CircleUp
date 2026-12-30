import { useCallback, useMemo, useState } from 'react';
import { Link, NavLink, Outlet, useNavigate, useParams } from 'react-router';
import { readSession } from '../../../auth.js';
import Wordmark from '../../../components/Wordmark.jsx';
import { getCircle, getMyCircles } from '../../groups/api.js';
import { CIRCLE_GONE, describeError } from '../../groups/errors.js';
import { lower } from '../../groups/format.js';
import { useLoad } from '../../groups/hooks.js';
import { BookmarkIcon, ChevronLeftIcon } from './Icons.jsx';
import { LoadError, Loading } from './States.jsx';

// The frame of the media screens: app bar, circle name and picker. It also keeps the photos uploaded
// during this visit, because media-service has no way to list a circle's photos.
export default function MediaLayout() {
  const { groupId } = useParams();
  const navigate = useNavigate();
  const [session] = useState(readSession);
  const base = `/groups/${groupId}/media`;

  const loadCircle = useCallback(() => getCircle(session.token, groupId), [session.token, groupId]);
  const circle = useLoad(loadCircle);
  const loadCircles = useCallback(() => getMyCircles(session.token), [session.token]);
  const circles = useLoad(loadCircles);

  const [uploads, setUploads] = useState([]); // [{ media, albumId }], newest first
  const addUpload = useCallback((media, albumId) => setUploads((list) => [{ media, albumId }, ...list]), []);
  const removeUpload = useCallback(
    (mediaId) => setUploads((list) => list.filter((upload) => upload.media.id !== mediaId)),
    [],
  );

  const circleNames = useMemo(
    () => new Map((circles.data?.items ?? []).map((c) => [lower(c.groupId), c.groupName])),
    [circles.data],
  );

  const context = useMemo(() => {
    if (!circle.data) return null;
    const myId = lower(session.userId);
    const names = new Map(circle.data.members.map((m) => [lower(m.userId), m.name || 'A member']));
    return {
      session,
      groupId: lower(groupId),
      base,
      myId,
      nameFor: (userId) => (lower(userId) === myId ? 'You' : (names.get(lower(userId)) ?? 'Former member')),
      circleNameFor: (circleId) => circleNames.get(lower(circleId)) ?? null,
      uploads,
      addUpload,
      removeUpload,
    };
  }, [circle.data, session, groupId, base, uploads, addUpload, removeUpload, circleNames]);

  const myCircles = circles.data?.items ?? [];

  return (
    <div className="media">
      <header className="dash__bar">
        <Wordmark className="wordmark--light" />
        <Link className="button button--ghost media-back" to={`/groups/${groupId}`}>
          <ChevronLeftIcon />
          Back to circle
        </Link>
      </header>

      <main className="media__main">
        {circle.error ? (
          <LoadError
            message={describeError(circle.error, { 400: CIRCLE_GONE, 403: CIRCLE_GONE, 404: CIRCLE_GONE })}
            onRetry={circle.reload}
          />
        ) : !context ? (
          <Loading>Loading the circle…</Loading>
        ) : (
          <>
            <div className="media__top">
              <div className="media__heading">
                <h1 className="media__title">{circle.data.groupName}</h1>
                <p className="media__subtitle">Photos and shared albums</p>
              </div>
              <NavLink className="button button--small media-outline media-favorites-link" to={`${base}/favorites`}>
                <BookmarkIcon />
                Favorites
              </NavLink>
              {myCircles.length > 1 && (
                <div className="field media-picker">
                  <label className="field__label" htmlFor="media-circle">Circle</label>
                  <select
                    id="media-circle"
                    className="field__input"
                    value={lower(groupId)}
                    onChange={(e) => navigate(`/groups/${e.target.value}/media`)}
                  >
                    {myCircles.map((c) => (
                      <option key={c.groupId} value={lower(c.groupId)}>{c.groupName}</option>
                    ))}
                  </select>
                </div>
              )}
            </div>

            <Outlet context={context} />
          </>
        )}
      </main>
    </div>
  );
}
