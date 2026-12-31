import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useOutletContext } from 'react-router';
import Avatar from '../groups/components/Avatar.jsx';
import {
  CallIncomingIcon,
  CallMissedIcon,
  CallOutgoingIcon,
  ChevronLeftIcon,
  PhoneIcon,
  SearchIcon,
} from '../groups/components/Icons.jsx';
import { describeError } from '../groups/errors.js';
import { lower } from '../groups/format.js';
import { getActiveCalls, getCallHistory } from './api.js';
import {
  filterCalls,
  formatCallFullTime,
  formatCallTime,
  formatDuration,
  formatEndedReason,
  partitionCalls,
} from './historyUtils.js';
import './calls.css';

const PAGE_SIZE = 20;

const DIRECTION_LABELS = {
  OUTGOING: 'Outgoing',
  INCOMING: 'Incoming',
  MISSED: 'Missed',
};

function DirectionIcon({ direction }) {
  if (direction === 'OUTGOING') {
    return <CallOutgoingIcon className="calls-status-icon calls-status-icon--outgoing" />;
  }
  if (direction === 'MISSED') {
    return <CallMissedIcon className="calls-status-icon calls-status-icon--missed" />;
  }
  return <CallIncomingIcon className="calls-status-icon calls-status-icon--incoming" />;
}

export default function CallHistoryPage() {
  const navigate = useNavigate();
  const { session, circles, subscribeGroup, liveStatus } = useOutletContext() || {};
  const myId = lower(session?.userId);

  const [historyItems, setHistoryItems] = useState([]);
  const [activeCalls, setActiveCalls] = useState([]);
  const [pageInfo, setPageInfo] = useState({ page: 0, hasMore: false });
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState('');
  const [query, setQuery] = useState('');
  const [selectedCallId, setSelectedCallId] = useState(null);

  const groupItems = circles?.items ?? [];
  const groupNames = useMemo(
    () => new Map(groupItems.map((g) => [lower(g.groupId), g.groupName])),
    [groupItems],
  );
  const groupIdsKey = useMemo(
    () => groupItems.map((g) => lower(g.groupId)).sort().join(','),
    [groupItems],
  );

  const loadAll = useCallback(async () => {
    setError('');
    setLoading(true);
    try {
      const [hist, active] = await Promise.all([
        getCallHistory({ page: 0, size: PAGE_SIZE }),
        getActiveCalls().catch(() => []),
      ]);
      setHistoryItems(hist?.items ?? []);
      setActiveCalls(Array.isArray(active) ? active : []);
      setPageInfo({ page: hist?.page ?? 0, hasMore: Boolean(hist?.hasMore) });
    } catch (err) {
      setError(describeError(err, { 401: 'Please sign in again to view call history.' }));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  // Keep Ongoing & Recent fresh when any of the user's circles starts or ends a call.
  useEffect(() => {
    if (!subscribeGroup || !groupIdsKey) return undefined;
    const ids = groupIdsKey.split(',').filter(Boolean);
    const unsubs = ids.map((gid) =>
      subscribeGroup(gid, (event) => {
        if (event?.type === 'CALL_STARTED' || event?.type === 'CALL_ENDED') {
          getActiveCalls().then((list) => setActiveCalls(Array.isArray(list) ? list : [])).catch(() => {});
          getCallHistory({ page: 0, size: PAGE_SIZE })
            .then((hist) => {
              setHistoryItems(hist?.items ?? []);
              setPageInfo({ page: hist?.page ?? 0, hasMore: Boolean(hist?.hasMore) });
            })
            .catch(() => {});
        }
      }),
    );
    return () => unsubs.forEach((fn) => fn?.());
  }, [subscribeGroup, groupIdsKey]);

  const prevLiveRef = useRef(liveStatus);
  useEffect(() => {
    if (prevLiveRef.current !== 'live' && liveStatus === 'live') {
      getActiveCalls().then((list) => setActiveCalls(Array.isArray(list) ? list : [])).catch(() => {});
    }
    prevLiveRef.current = liveStatus;
  }, [liveStatus]);

  const handleLoadMore = useCallback(async () => {
    if (loadingMore || !pageInfo.hasMore) return;
    setLoadingMore(true);
    try {
      const nextPage = pageInfo.page + 1;
      const hist = await getCallHistory({ page: nextPage, size: PAGE_SIZE });
      setHistoryItems((prev) => [...prev, ...(hist?.items ?? [])]);
      setPageInfo({ page: hist?.page ?? nextPage, hasMore: Boolean(hist?.hasMore) });
    } catch (err) {
      setError(describeError(err));
    } finally {
      setLoadingMore(false);
    }
  }, [loadingMore, pageInfo]);

  const { ongoing, recent } = useMemo(
    () => partitionCalls(historyItems, activeCalls),
    [historyItems, activeCalls],
  );
  const filteredOngoing = useMemo(() => filterCalls(ongoing, query, groupNames), [ongoing, query, groupNames]);
  const filteredRecent = useMemo(() => filterCalls(recent, query, groupNames), [recent, query, groupNames]);

  const selectedCall = useMemo(() => {
    if (!selectedCallId) return null;
    const key = lower(selectedCallId);
    return [...ongoing, ...recent].find((c) => lower(c.callId) === key) ?? null;
  }, [selectedCallId, ongoing, recent]);

  const joinCall = useCallback((callId, e) => {
    e?.stopPropagation();
    if (callId) navigate(`/calls/${callId}`);
  }, [navigate]);

  const callLabel = (call) => call.eventTitle || groupNames.get(lower(call.groupId)) || 'Event call';

  const renderRow = (call, isOngoing) => {
    const selected = lower(selectedCallId) === lower(call.callId);
    const label = callLabel(call);
    const groupName = groupNames.get(lower(call.groupId));
    const isMissed = !isOngoing && call.direction === 'MISSED';
    const metaText = isOngoing
      ? `${call.joinedCount ?? 0} in call · Live`
      : `${DIRECTION_LABELS[call.direction] ?? call.direction}${call.durationSeconds != null ? ` · ${formatDuration(call.durationSeconds)}` : ''}`;

    return (
      <li key={call.callId}>
        <div
          role="button"
          tabIndex={0}
          className={`call-row${selected ? ' is-selected' : ''}`}
          aria-pressed={selected}
          onClick={() => setSelectedCallId(call.callId)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault();
              setSelectedCallId(call.callId);
            }
          }}
        >
          <Avatar name={label} />
          <div className="call-row__body">
            <span className="call-row__title">{label}</span>
            <span className={`call-row__meta${isMissed ? ' call-row__meta--missed' : ''}${isOngoing ? ' call-row__meta--live' : ''}`}>
              <DirectionIcon direction={call.direction} />
              <span>{metaText}{groupName && call.eventTitle ? ` · ${groupName}` : ''}</span>
            </span>
          </div>
          <div className="call-row__right">
            <span className="call-row__time">{formatCallTime(call.startedAt)}</span>
            {isOngoing && (
              <button
                type="button"
                className="calls-join-btn"
                onClick={(e) => joinCall(call.callId, e)}
              >
                <span className="chat-live-dot" aria-hidden="true" />
                Join
              </button>
            )}
          </div>
        </div>
      </li>
    );
  };

  return (
    <main className={`calls-page${selectedCall ? ' calls-page--selected' : ''}`}>
      <section className="calls-list-col" aria-label="Call history">
        <header className="calls-header">
          <Link className="calls-back-mobile" to="/dashboard">
            <ChevronLeftIcon />
            Circles
          </Link>
          <h1 className="calls-title">Calls</h1>
        </header>

        <div className="calls-search">
          <label className="sr-only" htmlFor="calls-search-input">Search calls</label>
          <SearchIcon className="calls-search__icon" />
          <input
            id="calls-search-input"
            type="search"
            className="calls-search__input"
            placeholder="Search calls"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>

        {loading ? (
          <div className="calls-state" role="status">
            <p className="calls-state__title">Loading calls…</p>
            <p>Fetching your ongoing and recent event calls.</p>
          </div>
        ) : error ? (
          <div className="calls-state" role="alert">
            <p className="calls-state__title">Couldn’t load calls</p>
            <p>{error}</p>
            <button type="button" className="button button--small" onClick={loadAll}>Try again</button>
          </div>
        ) : filteredOngoing.length === 0 && filteredRecent.length === 0 ? (
          <div className="calls-state">
            <PhoneIcon />
            <p className="calls-state__title">
              {query.trim() ? `No calls match “${query.trim()}”` : 'No calls yet'}
            </p>
            <p>
              {query.trim()
                ? 'Try searching by event title, circle name, or host.'
                : 'Event calls you host or are invited to will appear here.'}
            </p>
          </div>
        ) : (
          <>
            {filteredOngoing.length > 0 && (
              <section className="calls-section" aria-label="Ongoing calls">
                <h2 className="calls-section__label">Ongoing</h2>
                <ul className="calls-rows">
                  {filteredOngoing.map((call) => renderRow(call, true))}
                </ul>
              </section>
            )}

            {filteredRecent.length > 0 && (
              <section className="calls-section" aria-label="Recent calls">
                <h2 className="calls-section__label">Recent</h2>
                <ul className="calls-rows">
                  {filteredRecent.map((call) => renderRow(call, false))}
                </ul>
              </section>
            )}

            {pageInfo.hasMore && !query.trim() && (
              <button
                type="button"
                className="calls-more-btn"
                disabled={loadingMore}
                onClick={handleLoadMore}
              >
                {loadingMore ? 'Loading…' : 'Load more'}
              </button>
            )}
          </>
        )}
      </section>

      <section className="calls-detail-col" aria-label="Call details">
        {!selectedCall ? (
          <div className="calls-detail-empty">
            <span className="calls-detail-empty__icon">
              <PhoneIcon width={24} height={24} />
            </span>
            <h2 className="calls-detail-empty__title">Select a call</h2>
            <p>Choose an ongoing or recent call to see timing, host, and participant details.</p>
          </div>
        ) : (
          <article className="calls-detail-card">
            <button
              type="button"
              className="calls-back-mobile"
              onClick={() => setSelectedCallId(null)}
            >
              <ChevronLeftIcon />
              Back to calls
            </button>

            <div className="calls-detail__hero">
              <Avatar name={callLabel(selectedCall)} size="large" />
              <div className="calls-detail__heading">
                <h2 className="calls-detail__title">{callLabel(selectedCall)}</h2>
                <p className="calls-detail__group">
                  {groupNames.get(lower(selectedCall.groupId)) ? (
                    <Link to={`/groups/${selectedCall.groupId}`}>
                      {groupNames.get(lower(selectedCall.groupId))}
                    </Link>
                  ) : 'Circle'}
                  {' · Hosted by '}
                  <strong>{selectedCall.hostName || 'Member'}</strong>
                </p>
              </div>
              <span
                className={`calls-pill${selectedCall.status === 'ACTIVE' ? ' calls-pill--live' : ''}${selectedCall.direction === 'MISSED' && selectedCall.status !== 'ACTIVE' ? ' calls-pill--missed' : ''}`}
              >
                {selectedCall.status === 'ACTIVE' ? 'Ongoing' : (DIRECTION_LABELS[selectedCall.direction] ?? selectedCall.direction)}
              </span>
            </div>

            <div className="calls-detail__actions">
              {selectedCall.status === 'ACTIVE' && (
                <button
                  type="button"
                  className="calls-join-btn calls-join-btn--lg"
                  onClick={() => joinCall(selectedCall.callId)}
                >
                  <span className="chat-live-dot" aria-hidden="true" />
                  Join call
                </button>
              )}
              <Link className="pill-button pill-button--outline" to={`/groups/${selectedCall.groupId}`}>
                Open circle
              </Link>
            </div>

            <div className="calls-detail__grid">
              <div className="calls-detail__stat">
                <span className="calls-detail__stat-label">Started</span>
                <span className="calls-detail__stat-value">{formatCallFullTime(selectedCall.startedAt) || '—'}</span>
              </div>
              <div className="calls-detail__stat">
                <span className="calls-detail__stat-label">
                  {selectedCall.status === 'ACTIVE' ? 'Status' : 'Duration'}
                </span>
                <span className="calls-detail__stat-value">
                  {selectedCall.status === 'ACTIVE'
                    ? `${selectedCall.joinedCount ?? 0} active now`
                    : (formatDuration(selectedCall.durationSeconds) || '—')}
                </span>
              </div>
              {selectedCall.endedReason && (
                <div className="calls-detail__stat">
                  <span className="calls-detail__stat-label">Ended</span>
                  <span className="calls-detail__stat-value">{formatEndedReason(selectedCall.endedReason)}</span>
                </div>
              )}
              <div className="calls-detail__stat">
                <span className="calls-detail__stat-label">Participants</span>
                <span className="calls-detail__stat-value">{selectedCall.joinedCount ?? 0} joined</span>
              </div>
            </div>

            {Array.isArray(selectedCall.participants) && selectedCall.participants.length > 0 && (
              <div className="calls-participants">
                <h3 className="calls-participants__title">Invitees & participants</h3>
                <ul className="calls-participants__list">
                  {selectedCall.participants.map((p) => {
                    const isHost = lower(p.userId) === lower(selectedCall.hostUserId);
                    const isYou = lower(p.userId) === myId;
                    const display = isYou
                      ? (session?.name ? `${session.name} (You)` : 'You')
                      : isHost
                        ? (selectedCall.hostName || 'Host')
                        : 'Circle member';
                    const statusClass = p.status === 'MISSED'
                      ? 'calls-participant__status--missed'
                      : (p.status === 'JOINED' ? 'calls-participant__status--joined' : '');
                    return (
                      <li key={p.userId} className="calls-participant">
                        <Avatar name={display} />
                        <span className="calls-participant__name">
                          {display}{isHost ? ' · Host' : ''}
                        </span>
                        <span className={`calls-participant__status ${statusClass}`}>
                          {p.status}
                        </span>
                      </li>
                    );
                  })}
                </ul>
              </div>
            )}
          </article>
        )}
      </section>
    </main>
  );
}
