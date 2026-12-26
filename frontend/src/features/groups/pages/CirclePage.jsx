import { useCallback, useMemo, useState } from 'react';
import { Link, useNavigate, useOutletContext, useParams } from 'react-router';
import { getGroupExpenses } from '../../expenses/api.js';
import LocationMap from '../../locations/LocationMap.jsx';
import LocationPins from '../../locations/LocationPins.jsx';
import LocationSharing from '../../locations/LocationSharing.jsx';
import { useGroupLocations } from '../../locations/useGroupLocations.js';
import { useGroupPins } from '../../locations/useGroupPins.js';
import { getCircle, getInviteCode } from '../api.js';
import { EditCircleDialog } from '../components/CircleDialogs.jsx';
import { ChevronLeftIcon, PeopleIcon } from '../components/Icons.jsx';
import { InviteDialog, InvitePill } from '../components/InviteCode.jsx';
import MembersPanel from '../components/MembersPanel.jsx';
import Thread from '../components/Thread.jsx';
import { CIRCLE_GONE, describeError } from '../errors.js';
import { lower, memberCount, yourRoleText } from '../format.js';
import { useLoad } from '../hooks.js';

// How many recent expenses the thread shows; the rest are one click away on the expenses screen
const RECENT_EXPENSES = 30;

// /groups/:groupId. A new copy for every circle (see the key below), so nothing from the previous
// circle (an open panel, a half-typed form) carries over when you switch.
export default function CircleRoute() {
  const { groupId } = useParams();
  return <CirclePage key={groupId} groupId={groupId} />;
}

function CirclePage({ groupId }) {
  const navigate = useNavigate();
  const { session, myId, reloadCircles, inviteOpen, closeInvite, subscribeGroup, liveStatus } = useOutletContext();
  const [membersOpen, setMembersOpen] = useState(false);
  const [editOpen, setEditOpen] = useState(false);
  const base = `/groups/${groupId}`;

  const loadCircle = useCallback(() => getCircle(session.token, groupId), [session.token, groupId]);
  const circle = useLoad(loadCircle);

  const me = circle.data?.members.find((m) => lower(m.userId) === myId);
  const myRole = me?.role ?? 'MEMBER';
  const canSeeCode = myRole === 'OWNER' || myRole === 'ADMIN';

  // Only the owner and admins may see the code; for anyone else this asks for nothing
  const loadCode = useCallback(
    () => (canSeeCode ? getInviteCode(session.token, groupId) : Promise.resolve(null)),
    [canSeeCode, session.token, groupId],
  );
  const code = useLoad(loadCode);

  const loadExpenses = useCallback(
    () => getGroupExpenses(session.token, groupId, { page: 0, size: RECENT_EXPENSES }),
    [session.token, groupId],
  );
  const expenses = useLoad(loadExpenses);

  const live = useGroupLocations(groupId, session.token, subscribeGroup, liveStatus);
  const members = circle.data?.members;
  const memberNames = useMemo(() => new Map(members?.map((m) => [lower(m.userId), m.name])), [members]);
  const mapLocations = useMemo(
    () =>
      live.locations.map(({ userId, latitude, longitude }) => ({
        userId,
        name: memberNames.get(lower(userId)) ?? 'Member',
        latitude,
        longitude,
      })),
    [live.locations, memberNames],
  );
  const pins = useGroupPins(groupId, session.token);
  const mapPins = useMemo(
    () => pins.pins.map((pin) => ({ ...pin, name: memberNames.get(lower(pin.userId)) ?? 'Member' })),
    [pins.pins, memberNames],
  );
  const myLiveLocation = live.locations.find((l) => lower(l.userId) === myId);

  const changed = useCallback(() => {
    circle.reload();
    code.reload();
    reloadCircles(); // member counts and your role show in the sidebar too
  }, [circle, code, reloadCircles]);

  const left = useCallback(() => {
    setMembersOpen(false);
    reloadCircles();
    navigate('/dashboard', { replace: true });
  }, [reloadCircles, navigate]);

  const backLink = (
    <Link className="circle__back" to="/dashboard">
      <ChevronLeftIcon />
      Your circles
    </Link>
  );

  if (circle.error) {
    return (
      <main className="circle">
        {backLink}
        <div className="circle__state" role="alert">
          <p>{describeError(circle.error, { 400: CIRCLE_GONE, 403: CIRCLE_GONE, 404: CIRCLE_GONE })}</p>
          <button type="button" className="button button--small" onClick={circle.reload}>Try again</button>
        </div>
      </main>
    );
  }

  if (!circle.data) {
    return (
      <main className="circle">
        {backLink}
        <p className="circle__state" role="status">Opening the circle…</p>
      </main>
    );
  }

  const data = circle.data;
  const owner = data.members.find((m) => m.role === 'OWNER');

  return (
    <main className="circle">
      <header className="circle__header">
        {backLink}
        <div className="circle__heading">
          <h1 className="circle__title">{data.groupName}</h1>
          <p className="circle__subtitle">
            {memberCount(data.memberCount)} · {yourRoleText(myRole)}
          </p>
        </div>
        <div className="circle__header-actions">
          {canSeeCode && code.data?.inviteCode && <InvitePill code={code.data.inviteCode} />}
          <button type="button" className="pill-button pill-button--outline" onClick={() => setMembersOpen(true)}>
            <PeopleIcon />
            Members
          </button>
        </div>
      </header>

      <section className="circle-locations" aria-labelledby="circle-locations-title">
        <div className="circle-locations__header">
          <h2 id="circle-locations-title" className="circle-locations__title">Live locations</h2>
          {liveStatus === 'offline' && <span className="circle-locations__status">Reconnecting…</span>}
        </div>
        <LocationSharing groupId={groupId} token={session.token} myLiveLocation={myLiveLocation} />
        <LocationPins groupId={groupId} token={session.token} pins={pins} />
        {live.error && (
          <div className="banner banner--error circle-locations__error" role="alert">
            <p>{describeError(live.error, { 403: CIRCLE_GONE })}</p>
            <button type="button" className="button button--small" onClick={live.refresh}>Try again</button>
          </div>
        )}
        <LocationMap
          locations={mapLocations}
          pins={mapPins}
          emptyText={live.loading && mapLocations.length === 0 ? 'Loading locations…' : undefined}
        />
      </section>

      <Thread circle={data} expenses={expenses} myId={myId} base={base} />

      {/* The design's composer: actions, not a text box. Chat will have its own screen. */}
      <footer className="composer">
        <span className="composer__label">Add to this circle</span>
        <button type="button" className="composer__button composer__button--filled" disabled aria-describedby="composer-soon">
          Plan an event
          <span className="soon-tag soon-tag--light">Soon</span>
        </button>
        <Link className="composer__button" to={`${base}/expenses/new`}>Add an expense</Link>
        <Link className="composer__button" to={`${base}/expenses/settle`}>Settle up</Link>
        <span id="composer-soon" className="sr-only">Events are coming soon.</span>
      </footer>

      <MembersPanel
        open={membersOpen}
        onClose={() => setMembersOpen(false)}
        token={session.token}
        circle={data}
        myId={myId}
        myRole={myRole}
        onEdit={() => setEditOpen(true)}
        onChanged={changed}
        onLeft={left}
      />
      <EditCircleDialog
        open={editOpen}
        onClose={() => setEditOpen(false)}
        token={session.token}
        circle={data}
        onSaved={() => {
          setEditOpen(false);
          changed();
        }}
      />
      <InviteDialog
        open={inviteOpen}
        onClose={closeInvite}
        token={session.token}
        circle={data}
        code={code.data?.inviteCode}
        canSee={canSeeCode}
        ownerName={owner?.name}
        onRenewed={code.reload}
      />
    </main>
  );
}
