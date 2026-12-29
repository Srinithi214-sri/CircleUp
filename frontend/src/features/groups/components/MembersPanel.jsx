import { useState } from 'react';
import { changeRole, deleteCircle, handOver, removeMember } from '../api.js';
import { CIRCLE_GONE, describeError, NOT_ALLOWED } from '../errors.js';
import { formatLongDate, lower, ROLE_LABELS } from '../format.js';
import { useAction } from '../hooks.js';
import Avatar from './Avatar.jsx';
import { ConfirmDialog } from './CircleDialogs.jsx';
import Dialog from './Dialog.jsx';

// Who may do what — strictly mirrors group-service authorization (server enforces 403/409):
//   owner   promote/demote admins, hand over ownership, remove members or admins, edit/delete circle; cannot leave
//   admin   edit the circle, renew invite code, remove normal members (not admins or owner)
//   member  leave
function actionsFor(myRole, member, isMe) {
  if (isMe) return myRole === 'OWNER' ? [] : ['leave'];
  if (myRole === 'OWNER') return [member.role === 'ADMIN' ? 'removeAdmin' : 'makeAdmin', 'handOver', 'remove'];
  if (myRole === 'ADMIN' && member.role === 'MEMBER') return ['remove'];
  return [];
}

const ACTION_LABELS = {
  makeAdmin: 'Make Admin',
  removeAdmin: 'Remove Admin',
  handOver: 'Make Owner',
  remove: 'Remove',
  leave: 'Leave',
};

export default function MembersPanel({ open, onClose, token, circle, myId, myRole, onEdit, onChanged, onLeft, notifications }) {
  const [confirm, setConfirm] = useState(null); // { type, member }
  const roleAction = useAction();
  const muteAction = useAction();
  const muted = notifications.isMuted(circle.groupId);
  const confirmAction = useAction();

  async function changeMemberRole(member, role) {
    if (await roleAction.run(() => changeRole(token, circle.groupId, member.userId, role))) {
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
      else if (type === 'removeAdmin') await changeRole(token, circle.groupId, member.userId, 'MEMBER');
      else await removeMember(token, circle.groupId, member.userId); // remove member/admin or leave
    });
    if (!ok) return;
    setConfirm(null);
    if (type === 'leave' || type === 'delete') onLeft(type);
    else onChanged({ rolesChanged: type === 'handOver' || type === 'removeAdmin' });
  }

  const member = confirm?.member;
  const name = member?.name || 'this member';
  const confirmText = {
    remove: {
      title: `Remove ${name} from this group?`,
      body: <p>They will lose access to this group and its chat. Historical messages and expenses are preserved.</p>,
      label: 'Remove Member',
      busy: 'Removing…',
      danger: true,
    },
    removeAdmin: {
      title: `Remove Admin role from ${name}?`,
      body: <p>{name} will stay in the group as a regular member and lose admin permissions.</p>,
      label: 'Remove Admin',
      busy: 'Updating…',
      danger: false,
    },
    handOver: {
      title: `Make ${name} the owner?`,
      body: <p>They’ll be able to delete the circle and change everyone’s role. You’ll become a member.</p>,
      label: 'Make Owner',
      busy: 'Handing over…',
    },
    leave: {
      title: `Leave ${circle.groupName}?`,
      body: <p>You’ll stop seeing this circle. To come back, you’ll need its invite code again.</p>,
      label: 'Leave Circle',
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
      label: 'Delete Circle',
      busy: 'Deleting…',
      danger: true,
    },
  }[confirm?.type ?? 'remove'];

  const canEdit = myRole === 'OWNER' || myRole === 'ADMIN';

  return (
    <>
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
                  <span className={`role-chip role-chip--${lower(m.role)}`}>{ROLE_LABELS[m.role] ?? m.role}</span>
                </div>
                {actions.length > 0 && (
                  <div className="members__actions">
                    {actions.map((action) =>
                      action === 'makeAdmin' ? (
                        <button
                          key={action}
                          type="button"
                          className="pill-button pill-button--outline"
                          disabled={roleAction.busy}
                          onClick={() => changeMemberRole(m, 'ADMIN')}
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
                  <p className="members__hint">You own this circle. To leave it, transfer ownership first.</p>
                )}
              </li>
            );
          })}
        </ul>

        {notifications.preferences && (
          <section className="members__settings" aria-labelledby="circle-notifications">
            <h3 id="circle-notifications" className="members__settings-title">Notifications</h3>
            <button
              type="button"
              className="pill-button pill-button--outline"
              disabled={muteAction.busy}
              onClick={() => muteAction.run(() => notifications.setMuted(circle.groupId, !muted))}
            >
              {muted ? 'Unmute this circle' : 'Mute this circle'}
            </button>
            {muteAction.error && (
              <p className="banner banner--error" role="alert">{describeError(muteAction.error)}</p>
            )}
          </section>
        )}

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
