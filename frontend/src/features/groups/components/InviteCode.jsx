import { useCallback, useEffect, useState } from 'react';
import Field from '../../../components/Field.jsx';
import { cancelInvite, createInvite, getInvites, renewInviteCode } from '../api.js';
import { CIRCLE_GONE, describeError, NOT_ALLOWED } from '../errors.js';
import { useAction, useLoad } from '../hooks.js';
import { ConfirmDialog } from './CircleDialogs.jsx';
import Dialog from './Dialog.jsx';

/** The link that joins a circle: opening it while logged in joins straight away (see pages/JoinPage). */
export const joinLink = (code) => `${window.location.origin}/join/${encodeURIComponent(code)}`;

// The same checks group-service makes, so most mistakes are caught before sending
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PHONE = /^\+[1-9]\d{7,14}$/;
const cleanPhone = (value) => value.replace(/[\s\-().]/g, '');

const shortDate = (iso) => new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short' });

// What WhatsApp or Messages opens with, ready to send
const inviteMessage = (inviter, circleName, link) =>
  `${inviter} invited you to join ${circleName} on CircleUp. The link works once and expires in 7 days: ${link}`;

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

const createErrors = { 403: NOT_ALLOWED, 404: CIRCLE_GONE };

// Email: group-service sends the link itself, so the inviter never sees it. Only that address's account can use it.
function EmailInvite({ token, circle, onInvited }) {
  const action = useAction();
  const [email, setEmail] = useState('');
  const [error, setError] = useState('');
  const [sentTo, setSentTo] = useState('');

  async function submit(event) {
    event.preventDefault();
    const clean = email.trim();
    if (!EMAIL.test(clean)) {
      setError('Enter an email address, like priya@gmail.com.');
      return;
    }
    setError('');
    setSentTo('');
    let invite;
    if (await action.run(async () => { invite = await createInvite(token, circle.groupId, { email: clean }); })) {
      setEmail('');
      setSentTo(invite.recipient);
      onInvited();
    }
  }

  const fieldError = error || action.error?.fieldErrors?.email || (action.error?.status === 400 ? action.error.message : '');
  return (
    <form className="dialog__form" onSubmit={submit} noValidate>
      <Field
        id="invite-email"
        label="Email address"
        type="email"
        value={email}
        onChange={(e) => { setEmail(e.target.value); setSentTo(''); }}
        placeholder="priya@gmail.com"
        maxLength={254}
        autoComplete="off"
        spellCheck={false}
        autoFocus
        hint="They join by logging in with this address."
        error={fieldError}
      />
      {action.error && !fieldError && (
        <p className="banner banner--error" role="alert">{describeError(action.error, createErrors)}</p>
      )}
      <p className="sr-only" role="status">{sentTo ? `Invite sent to ${sentTo}` : ''}</p>
      {sentTo && <p className="banner banner--info" aria-hidden="true">Invite sent to {sentTo}.</p>}
      <div className="dialog__actions">
        <button type="submit" className="button button--small" disabled={action.busy}>
          {action.busy ? 'Sending…' : 'Send invite'}
        </button>
      </div>
    </form>
  );
}

// Phone: group-service makes the link, and the inviter sends it from their own WhatsApp or Messages.
// Whoever opens it first joins, so it should only go to that number.
function PhoneInvite({ token, circle, inviterName, onInvited }) {
  const action = useAction();
  const { copied, copy } = useCopy();
  const [phone, setPhone] = useState('');
  const [error, setError] = useState('');
  const [invite, setInvite] = useState(null);

  async function submit(event) {
    event.preventDefault();
    const clean = cleanPhone(phone);
    if (!PHONE.test(clean)) {
      setError(clean.startsWith('+')
        ? 'That doesn’t look like a full phone number. Check the digits.'
        : 'Start with + and the country code, like +91 98765 43210.');
      return;
    }
    setError('');
    let created;
    if (await action.run(async () => { created = await createInvite(token, circle.groupId, { phone: clean }); })) {
      setInvite(created);
      onInvited();
    }
  }

  if (invite) {
    const message = encodeURIComponent(inviteMessage(inviterName, circle.groupName, invite.link));
    return (
      <div className="invite-ready">
        <p className="invite-ready__title">Link ready for {invite.recipient}</p>
        <p className="invite-ready__text">Send it from your phone. It works once, so send it only to them.</p>
        <div className="dialog__actions dialog__actions--start">
          <a className="pill-button" href={`https://wa.me/${invite.recipient.slice(1)}?text=${message}`} target="_blank" rel="noopener noreferrer">
            Send on WhatsApp
          </a>
          <a className="pill-button pill-button--outline" href={`sms:${invite.recipient}?&body=${message}`}>
            Send as text
          </a>
          <button type="button" className="pill-button pill-button--outline" onClick={() => copy('link', invite.link)}>
            {copied === 'link' ? 'Link copied' : 'Copy link'}
          </button>
        </div>
        <span className="sr-only" role="status">
          {copied === 'link' ? 'Invite link copied' : copied === 'failed' ? 'Couldn’t copy the link.' : ''}
        </span>
        <button type="button" className="text-button" onClick={() => { setInvite(null); setPhone(''); }}>
          Invite another number
        </button>
      </div>
    );
  }

  return (
    <form className="dialog__form" onSubmit={submit} noValidate>
      <Field
        id="invite-phone"
        label="Phone number"
        type="tel"
        value={phone}
        onChange={(e) => setPhone(e.target.value)}
        placeholder="+91 98765 43210"
        maxLength={30}
        autoComplete="off"
        autoFocus
        hint="With the country code. You’ll send the link from your own WhatsApp or Messages."
        error={error || (action.error?.status === 400 ? action.error.message : '')}
      />
      {action.error && action.error.status !== 400 && (
        <p className="banner banner--error" role="alert">{describeError(action.error, createErrors)}</p>
      )}
      <div className="dialog__actions">
        <button type="submit" className="button button--small" disabled={action.busy}>
          {action.busy ? 'Making link…' : 'Make invite link'}
        </button>
      </div>
    </form>
  );
}

// Invites nobody has used yet. Cancelling one makes its link stop working.
function OpenInvites({ token, circle, invites }) {
  const action = useAction();
  const [cancelling, setCancelling] = useState(null);

  async function cancel(invite) {
    setCancelling(invite.inviteId);
    if (await action.run(() => cancelInvite(token, circle.groupId, invite.inviteId))) invites.reload();
    setCancelling(null);
  }

  const list = invites.data ?? [];
  if (invites.error) return <p className="banner banner--error" role="alert">{describeError(invites.error, createErrors)}</p>;
  if (!list.length) return null;

  return (
    <section className="invite-list" aria-label="Invites waiting to be used">
      <h3 className="invite-list__title">Waiting to join · {list.length}</h3>
      {action.error && (
        <p className="banner banner--error" role="alert">{describeError(action.error, { ...createErrors, 404: 'That invite was already used or cancelled.' })}</p>
      )}
      <ul className="invite-list__items">
        {list.map((invite) => (
          <li key={invite.inviteId} className="invite-list__row">
            <span className="invite-list__text">
              <span className="invite-list__who">{invite.recipient}</span>
              <span className={`invite-list__meta${invite.expired ? ' invite-list__meta--expired' : ''}`}>
                {invite.channel === 'EMAIL' ? 'Email' : 'Phone'} ·{' '}
                {invite.expired ? 'Expired' : `Expires ${shortDate(invite.expiresAt)}`}
              </span>
            </span>
            <button
              type="button"
              className="text-button"
              disabled={cancelling === invite.inviteId}
              aria-label={`Cancel the invite to ${invite.recipient}`}
              onClick={() => cancel(invite)}
            >
              {cancelling === invite.inviteId ? 'Cancelling…' : 'Cancel'}
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}

// The circle's shared code, for when a personal link doesn't suit: anyone who has it can join.
function SharedCode({ code, onRenew }) {
  const { copied, copy } = useCopy();
  return (
    <details className="invite-share">
      <summary className="invite-share__summary">Or share the circle’s code</summary>
      <div className="dialog__form invite-share__body">
        <p className="dialog__text">Anyone with the code or its link can join, as many times as it’s shared.</p>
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
        <p className="invite-share__note">
          Shared it with the wrong people? A new code stops the old one from working.{' '}
          <button type="button" className="text-button" onClick={onRenew}>Make a new code</button>
        </p>
      </div>
    </details>
  );
}

// The sidebar's "Invite" button opens this. Members see who to ask, since only the owner and admins
// may invite (group-service answers 403 to anyone else).
export function InviteDialog({ open, onClose, token, circle, code, canSee, ownerName, inviterName, onRenewed }) {
  const [method, setMethod] = useState('email');
  const [confirmRenew, setConfirmRenew] = useState(false);
  const renew = useAction();

  const loadInvites = useCallback(
    () => (open && canSee ? getInvites(token, circle.groupId) : Promise.resolve(null)),
    [open, canSee, token, circle.groupId],
  );
  const invites = useLoad(loadInvites);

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
        description={canSee ? 'Each invite is a personal link that works once and lasts 7 days.' : undefined}
      >
        {canSee ? (
          <div className="dialog__form">
            <div className="invite-method" role="group" aria-label="Invite by">
              {[['email', 'Email'], ['phone', 'Phone']].map(([value, label]) => (
                <button
                  key={value}
                  type="button"
                  className="invite-method__option"
                  aria-pressed={method === value}
                  onClick={() => setMethod(value)}
                >
                  {label}
                </button>
              ))}
            </div>
            {method === 'email' ? (
              <EmailInvite token={token} circle={circle} onInvited={invites.reload} />
            ) : (
              <PhoneInvite token={token} circle={circle} inviterName={inviterName} onInvited={invites.reload} />
            )}
            <OpenInvites token={token} circle={circle} invites={invites} />
            <SharedCode code={code} onRenew={() => { renew.clearError(); setConfirmRenew(true); }} />
          </div>
        ) : (
          <p className="dialog__text">
            Only the owner and admins can invite people. Ask {ownerName || 'the owner'} to invite the people you want to add.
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
        <p>The current code and its link stop working straight away. People who already joined stay in the circle, and personal invites still work.</p>
      </ConfirmDialog>
    </>
  );
}
