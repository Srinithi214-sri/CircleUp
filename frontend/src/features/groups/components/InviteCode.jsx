import { useEffect, useState } from 'react';
import { renewInviteCode } from '../api.js';
import { CIRCLE_GONE, describeError, NOT_ALLOWED } from '../errors.js';
import { useAction } from '../hooks.js';
import { ConfirmDialog } from './CircleDialogs.jsx';
import Dialog from './Dialog.jsx';

/** The link that joins a circle: opening it while logged in joins straight away (see pages/JoinPage). */
export const joinLink = (code) => `${window.location.origin}/join/${encodeURIComponent(code)}`;

// Copies text and says so for two seconds. The status is announced to screen readers too.
function useCopy() {
  const [copied, setCopied] = useState('');
  useEffect(() => {
    if (!copied) return undefined;
    const timer = setTimeout(() => setCopied(''), 2000);
    return () => clearTimeout(timer);
  }, [copied]);

  async function copy(what, text) {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(what);
    } catch {
      setCopied('failed');
    }
  }
  return { copied, copy };
}

// The pill in the circle's header (concept A): "Invite code K7QM3XPA9R [Copy link]". Owner and admins only.
export function InvitePill({ code }) {
  const { copied, copy } = useCopy();
  return (
    <span className="invite-pill">
      Invite code <strong className="invite-pill__code">{code}</strong>
      <button type="button" className="invite-pill__button" onClick={() => copy('link', joinLink(code))}>
        {copied === 'link' ? 'Copied' : 'Copy link'}
      </button>
      <span className="sr-only" role="status">
        {copied === 'link' ? 'Invite link copied' : copied === 'failed' ? 'Couldn’t copy. Select the code and copy it yourself.' : ''}
      </span>
    </span>
  );
}

// The sidebar's "Invite" button opens this. Members see who to ask, since only the owner and admins
// may see the code (group-service answers 403 to anyone else).
export function InviteDialog({ open, onClose, token, circle, code, canSee, ownerName, onRenewed }) {
  const { copied, copy } = useCopy();
  const [confirmRenew, setConfirmRenew] = useState(false);
  const renew = useAction();

  async function renewCode() {
    if (await renew.run(() => renewInviteCode(token, circle.groupId))) {
      setConfirmRenew(false);
      onRenewed();
    }
  }

  return (
    <>
      <Dialog
        open={open}
        onClose={onClose}
        title={`Invite people to ${circle.groupName}`}
        description={canSee ? 'Send them the link, or the code to type in “Join with a code”.' : undefined}
      >
        {canSee ? (
          <div className="dialog__form">
            <p className="invite-code" aria-label={`Invite code ${code ?? ''}`}>{code ?? '…'}</p>
            <div className="dialog__actions dialog__actions--start">
              <button type="button" className="button button--small" disabled={!code} onClick={() => copy('link', joinLink(code))}>
                {copied === 'link' ? 'Link copied' : 'Copy link'}
              </button>
              <button type="button" className="pill-button pill-button--outline" disabled={!code} onClick={() => copy('code', code)}>
                {copied === 'code' ? 'Code copied' : 'Copy code'}
              </button>
            </div>
            <span className="sr-only" role="status">
              {copied === 'failed' ? 'Couldn’t copy. Select the code and copy it yourself.' : copied ? `${copied === 'link' ? 'Link' : 'Code'} copied` : ''}
            </span>
            <div className="dialog__aside">
              <p>Shared it with the wrong people? A new code stops the old one from working.</p>
              <button type="button" className="text-button" onClick={() => { renew.clearError(); setConfirmRenew(true); }}>
                Make a new code
              </button>
            </div>
          </div>
        ) : (
          <p className="dialog__text">
            Only the owner and admins can see this circle’s invite code. Ask {ownerName || 'the owner'} to send it to the people you want to add.
          </p>
        )}
      </Dialog>

      <ConfirmDialog
        open={confirmRenew}
        onClose={() => setConfirmRenew(false)}
        title="Make a new invite code?"
        confirmLabel="Make new code"
        busyLabel="Making…"
        onConfirm={renewCode}
        action={renew}
        errorMessage={describeError(renew.error, { 403: NOT_ALLOWED, 404: CIRCLE_GONE })}
      >
        <p>The current code and link stop working straight away. People who already joined stay in the circle.</p>
      </ConfirmDialog>
    </>
  );
}
