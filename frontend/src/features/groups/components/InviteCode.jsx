import { useCallback, useState } from 'react';
import Field from '../../../components/Field.jsx';
import { COUNTRIES, countryOf, DEFAULT_COUNTRY, PHONE_ERROR, toPhoneNumberIn } from '../../../phone.js';
import { cancelInvite, createInvite, getInvites } from '../api.js';
import { CIRCLE_GONE, describeError, NOT_ALLOWED } from '../errors.js';
import { useAction, useLoad } from '../hooks.js';
import Dialog from './Dialog.jsx';

// The same check group-service makes, so most mistakes are caught before sending
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

const shortDate = (iso) => new Date(iso).toLocaleDateString(undefined, { day: 'numeric', month: 'short' });

// What WhatsApp or Messages opens with, ready to send
const inviteMessage = (inviter, circleName, link) =>
  `${inviter} invited you to join ${circleName} on CircleUp. The link works once and expires in 7 days: ${link}`;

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

// The country code in front of the phone number. Closed it shows only "IN +91"; the real <select> lies
// invisibly on top, so the list, typing to search and screen readers work as the browser does them.
function CountryPicker({ value, onChange }) {
  return (
    <span className="country-picker">
      <span className="country-picker__shown" aria-hidden="true">
        {value} {countryOf(value).code}
        <svg className="country-picker__arrow" viewBox="0 0 12 8" width="10" height="7" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <path d="M1.5 1.5 6 6l4.5-4.5" />
        </svg>
      </span>
      <select className="country-picker__select" aria-label="Country code" value={value} onChange={(e) => onChange(e.target.value)}>
        {COUNTRIES.map(({ iso, name, code }) => (
          <option key={iso} value={iso}>{name} ({code})</option>
        ))}
      </select>
    </span>
  );
}

// Phone: the inviter sends the link from their own WhatsApp or Messages. Whoever opens it first joins,
// so it should only go to that number.
// The invite is only made when they press one of the three buttons. Typing a number, or looking at this
// tab and leaving again, creates nothing, so "Waiting to join" never lists someone who wasn't invited.
function PhoneInvite({ token, circle, inviterName, onInvited, cancelledId }) {
  const action = useAction();
  const [country, setCountry] = useState(DEFAULT_COUNTRY);
  const [phone, setPhone] = useState('');
  const [error, setError] = useState('');
  const [invite, setInvite] = useState(null);
  const [done, setDone] = useState('');
  const [linkToCopy, setLinkToCopy] = useState('');

  function edit(change) {
    change();
    setError('');
    setDone('');
    setLinkToCopy('');
    action.clearError();
  }

  async function send(how) {
    const recipient = toPhoneNumberIn(country, phone);
    if (!recipient) {
      setError(country === 'IN' && !phone.trim().startsWith('+')
        ? PHONE_ERROR
        : 'That doesn’t look like a full phone number. Check the country and the digits.');
      return;
    }
    setError('');
    setDone('');
    setLinkToCopy('');

    // Browsers only allow a new tab straight after a click, so it is opened before waiting for the link
    const tab = how === 'whatsapp' ? window.open('', '_blank') : null;
    if (tab) tab.opener = null;

    // A second button for the same number reuses the link: making a new one would stop the first from working
    let current = invite?.recipient === recipient && invite.inviteId !== cancelledId ? invite : null;
    if (!current) {
      const made = await action.run(async () => {
        current = await createInvite(token, circle.groupId, { phone: recipient });
      });
      if (!made) {
        tab?.close();
        return;
      }
      setInvite(current);
      onInvited();
    }

    const message = encodeURIComponent(inviteMessage(inviterName, circle.groupName, current.link));
    if (how === 'whatsapp') {
      (tab ?? window).location.href = `https://wa.me/${recipient.slice(1)}?text=${message}`;
      setDone(`WhatsApp opened for ${recipient}. Press send there.`);
    } else if (how === 'text') {
      window.location.href = `sms:${recipient}?&body=${message}`;
      setDone(`Messages opened for ${recipient}. Press send there.`);
    } else {
      try {
        await navigator.clipboard.writeText(current.link);
        setDone(`Link copied. It works once, so send it only to ${recipient}.`);
      } catch {
        setDone('Couldn’t copy the link. Select it and copy it yourself:');
        setLinkToCopy(current.link);
      }
    }
  }

  return (
    <form className="dialog__form" onSubmit={(e) => { e.preventDefault(); send('whatsapp'); }} noValidate>
      <Field
        id="invite-phone"
        label="Phone number"
        type="tel"
        value={phone}
        onChange={(e) => edit(() => setPhone(e.target.value))}
        placeholder={country === 'IN' ? '98765 43210' : 'Phone number'}
        maxLength={30}
        autoComplete="off"
        autoFocus
        hint="You’ll send the link from your own WhatsApp or Messages."
        error={error || (action.error?.status === 400 ? action.error.message : '')}
      >
        {(input) => (
          <div className="phone-field">
            <CountryPicker value={country} onChange={(iso) => edit(() => setCountry(iso))} />
            {input}
          </div>
        )}
      </Field>
      {action.error && action.error.status !== 400 && (
        <p className="banner banner--error" role="alert">{describeError(action.error, createErrors)}</p>
      )}
      <p className="sr-only" role="status">{done}</p>
      {done && (
        <div className="banner banner--info">
          <span aria-hidden="true">{done}</span>
          {linkToCopy && <span className="invite-link">{linkToCopy}</span>}
        </div>
      )}
      <div className="dialog__actions dialog__actions--start">
        <button type="submit" className="pill-button" disabled={action.busy}>Send on WhatsApp</button>
        <button type="button" className="pill-button pill-button--outline" disabled={action.busy} onClick={() => send('text')}>
          Send as text
        </button>
        <button type="button" className="pill-button pill-button--outline" disabled={action.busy} onClick={() => send('copy')}>
          Copy link
        </button>
      </div>
    </form>
  );
}

// Invites nobody has used yet. Cancelling one makes its link stop working.
function OpenInvites({ token, circle, invites, onCancelled }) {
  const action = useAction();
  const [cancelling, setCancelling] = useState(null);

  async function cancel(invite) {
    setCancelling(invite.inviteId);
    if (await action.run(() => cancelInvite(token, circle.groupId, invite.inviteId))) {
      onCancelled(invite.inviteId);
      invites.reload();
    }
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

// The sidebar's "Invite" button opens this. Members see who to ask, since only the owner and admins
// may invite (group-service answers 403 to anyone else).
export function InviteDialog({ open, onClose, token, circle, canSee, ownerName, inviterName }) {
  const [method, setMethod] = useState('email');
  const [cancelledId, setCancelledId] = useState(null);

  const loadInvites = useCallback(
    () => (open && canSee ? getInvites(token, circle.groupId) : Promise.resolve(null)),
    [open, canSee, token, circle.groupId],
  );
  const invites = useLoad(loadInvites);

  return (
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
            <PhoneInvite
              token={token}
              circle={circle}
              inviterName={inviterName}
              onInvited={invites.reload}
              cancelledId={cancelledId}
            />
          )}
          <OpenInvites token={token} circle={circle} invites={invites} onCancelled={setCancelledId} />
        </div>
      ) : (
        <p className="dialog__text">
          Only the owner and admins can invite people. Ask {ownerName || 'the owner'} to invite the people you want to add.
        </p>
      )}
    </Dialog>
  );
}
