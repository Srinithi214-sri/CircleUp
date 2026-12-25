import { useState } from 'react';
import { changeRole, deleteCircle, handOver, removeMember } from '../api.js';
import { CIRCLE_GONE, describeError, NOT_ALLOWED } from '../errors.js';
import { formatLongDate, lower, ROLE_LABELS } from '../format.js';
import { useAction } from '../hooks.js';
import Avatar from './Avatar.jsx';
import { ConfirmDialog } from './CircleDialogs.jsx';
import Dialog from './Dialog.jsx';
import { MoreIcon } from './Icons.jsx';

// Who may do what, the same rules group-service enforces (it refuses anything else with 403):
//   owner   change roles, hand the circle over, remove anyone, delete the circle; can't leave
//   admin   edit the circle, renew the code, remove members (not other admins)
//   member  leave
function actionsFor(myRole, member, isMe) {
  if (isMe) return myRole === 'OWNER' ? [] : ['leave'];
  if (myRole === 'OWNER') return [member.role === 'ADMIN' ? 'makeMember' : 'makeAdmin', 'handOver', 'remove'];
  if (myRole === 'ADMIN' && member.role === 'MEMBER') return ['remove'];
  return [];
}

const ACTION_LABELS = {
  makeAdmin: 'Make admin',
  makeMember: 'Make member',
  handOver: 'Make owner',
  remove: 'Remove from circle',
  leave: 'Leave circle',
};

export default function MembersPanel({ open, onClose, token, circle, myId, myRole, onEdit, onChanged, onLeft }) {
  const [expanded, setExpanded] = useState(null);
  const [confirm, setConfirm] = useState(null); // { type, member }
  const roleAction = useAction();
  const confirmAction = useAction();

  async function changeMemberRole(member, role) {
    if (await roleAction.run(() => changeRole(token, circle.groupId, member.userId, role))) {
      setExpanded(null);
      onChanged();
    }
  }

  function ask(type, member) {
    confirmAction.clearError();
    setConfirm({ type, member });
  }

  async function confirmed() {
    const { type, member } = confirm;
    const ok = await confirmAction.run(async () => {
      if (type === 'handOver') await handOver(token, circle.groupId, member.userId);
      else if (type === 'delete') await deleteCircle(token, circle.groupId);
      else await removeMember(token, circle.groupId, member.userId); // remove, or leave (your own id)
    });
    if (!ok) return;
    setConfirm(null);
    setExpanded(null);
    if (type === 'leave' || type === 'delete') onLeft(type);
    else onChanged({ rolesChanged: type === 'handOver' });
  }

  const member = confirm?.member;
  const name = member?.name || 'this member';
  const confirmText = {
    remove: {
      title: `Remove ${name}?`,
      body: <p>They’ll stop seeing this circle. They can come back only with a new invite code.</p>,
      label: 'Remove',
      busy: 'Removing…',
      danger: true,
    },
    handOver: {
      title: `Make ${name} the owner?`,
      body: <p>They’ll be able to delete the circle and change everyone’s role. You’ll become a member, so only they can make you an admin again.</p>,
      label: 'Make owner',
      busy: 'Handing over…',
    },
    leave: {
      title: `Leave ${circle.groupName}?`,
      body: <p>You’ll stop seeing this circle. To come back, you’ll need its invite code again.</p>,
      label: 'Leave circle',
      busy: 'Leaving…',
      danger: true,
    },
    delete: {
      title: `Delete ${circle.groupName}?`,
      body: (
        <p>
          The circle is removed for all {circle.memberCount} members, with its notifications. This can’t be undone.
        </p>
      ),
      label: 'Delete circle',
      busy: 'Deleting…',
      danger: true,
    },
  }[confirm?.type ?? 'remove'];

  const canEdit = myRole === 'OWNER' || myRole === 'ADMIN';

  return (
    <>
      {/* The confirmation opens on top of this panel: browsers stack modal dialogs, newest in front */}
      <Dialog open={open} onClose={onClose} title={`Members · ${circle.memberCount}`} variant="sheet">
        {roleAction.error && (
          <p className="banner banner--error" role="alert">
            {describeError(roleAction.error, { 403: NOT_ALLOWED, 404: CIRCLE_GONE })}
          </p>
        )}

        <ul className="members">
          {circle.members.map((m) => {
            const isMe = lower(m.userId) === myId;
            const actions = actionsFor(myRole, m, isMe);
            const rowOpen = expanded === m.userId;
            const actionsId = `member-actions-${m.userId}`;
            return (
              <li key={m.userId} className="members__row">
                <div className="members__main">
                  <Avatar name={m.name || 'A member'} you={isMe} size="small" />
                  <div className="members__text">
                    <p className="members__name">
                      {m.name || 'A member'}
                      {isMe && <span className="members__you"> (you)</span>}
                    </p>
                    <p className="members__meta">Joined {formatLongDate(new Date(m.joinedAt))}</p>
                  </div>
                  {m.role !== 'MEMBER' && <span className={`role-chip role-chip--${lower(m.role)}`}>{ROLE_LABELS[m.role]}</span>}
                  {actions.length > 0 && (
                    <button
                      type="button"
                      className="icon-button"
                      aria-label={`Options for ${isMe ? 'you' : m.name || 'this member'}`}
                      aria-expanded={rowOpen}
                      aria-controls={actionsId}
                      onClick={() => setExpanded(rowOpen ? null : m.userId)}
                    >
                      <MoreIcon />
                    </button>
                  )}
                </div>
                {rowOpen && (
                  <div id={actionsId} className="members__actions">
                    {actions.map((action) =>
                      action === 'makeAdmin' || action === 'makeMember' ? (
                        <button
                          key={action}
                          type="button"
                          className="pill-button pill-button--outline"
                          disabled={roleAction.busy}
                          onClick={() => changeMemberRole(m, action === 'makeAdmin' ? 'ADMIN' : 'MEMBER')}
                        >
                          {ACTION_LABELS[action]}
                        </button>
                      ) : (
                        <button
                          key={action}
                          type="button"
                          className={`pill-button pill-button--outline${action === 'remove' || action === 'leave' ? ' pill-button--danger' : ''}`}
                          onClick={() => ask(action, m)}
                        >
                          {ACTION_LABELS[action]}
                        </button>
                      ),
                    )}
                  </div>
                )}
                {isMe && myRole === 'OWNER' && (
                  <p className="members__hint">You own this circle. To leave it, make someone else the owner first.</p>
                )}
              </li>
            );
          })}
        </ul>

        {canEdit && (
          <section className="members__settings" aria-labelledby="circle-settings">
            <h3 id="circle-settings" className="members__settings-title">Circle settings</h3>
            <button type="button" className="pill-button pill-button--outline" onClick={onEdit}>Edit name and description</button>
            {myRole === 'OWNER' && (
              <button type="button" className="pill-button pill-button--outline pill-button--danger" onClick={() => ask('delete', null)}>
                Delete circle
              </button>
            )}
          </section>
        )}
      </Dialog>

      <ConfirmDialog
        open={Boolean(confirm)}
        onClose={() => setConfirm(null)}
        title={confirmText.title}
        confirmLabel={confirmText.label}
        busyLabel={confirmText.busy}
        danger={confirmText.danger}
        onConfirm={confirmed}
        action={confirmAction}
        errorMessage={describeError(confirmAction.error, {
          403: NOT_ALLOWED,
          404: CIRCLE_GONE,
          409: 'That isn’t possible right now. Reload the circle to see who’s in it.',
        })}
      >
        {confirmText.body}
      </ConfirmDialog>
    </>
  );
}
