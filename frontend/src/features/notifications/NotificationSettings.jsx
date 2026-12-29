import { useEffect, useState } from 'react';
import { describeError } from '../groups/errors.js';
import { lower } from '../groups/format.js';
import { useAction } from '../groups/hooks.js';
import { deletePushSubscription, getPushKey, savePushSubscription } from './api.js';
import { pushState, subscribeToPush, unsubscribeFromPush } from './push.js';

const TYPES = [
  ['CHAT', 'Chat messages'],
  ['EVENT', 'Events'],
  ['EXPENSE', 'Expenses'],
  ['PAYMENT', 'Payments'],
  ['GROUP', 'Circle changes'],
];

const POP_UP_TEXT = {
  on: 'On. They arrive even when CircleUp is closed, as long as your browser is running.',
  off: 'See new notifications even when CircleUp is closed.',
  denied: 'Blocked. Allow notifications for this site in your browser’s settings to turn them on.',
  unsupported: 'This browser can’t show them.',
  unavailable: 'They aren’t set up on this CircleUp server.',
};

// Inside the bell's panel: what to be notified about, muted circles, and pop-ups in this browser
export default function NotificationSettings({ token, notifications, circles }) {
  const { preferences, setTypeEnabled, setMuted } = notifications;
  const action = useAction();
  const [popUps, setPopUps] = useState(null); // a key of POP_UP_TEXT, or null while checking
  const [publicKey, setPublicKey] = useState(null);
  const [turningOn, setTurningOn] = useState(false); // the first time, the browser can take ten seconds or more
  const items = circles?.items ?? [];

  // The key is fetched now, not on the click: some browsers only ask for permission right after a click
  useEffect(() => {
    let current = true;
    Promise.all([pushState(), getPushKey(token)]).then(
      ([state, key]) => {
        if (!current) return;
        setPublicKey(key);
        setPopUps(key || state === 'unsupported' ? state : 'unavailable');
      },
      () => current && setPopUps('unavailable'),
    );
    return () => {
      current = false;
    };
  }, [token]);

  const turnOn = async () => {
    setTurningOn(true);
    try {
      const subscription = await subscribeToPush(publicKey);
      if (subscription) await savePushSubscription(token, subscription);
      setPopUps(await pushState());
    } finally {
      setTurningOn(false);
    }
  };

  const turnOff = async () => {
    const endpoint = await unsubscribeFromPush();
    setPopUps('off');
    if (endpoint) await deletePushSubscription(token, endpoint);
  };

  if (!preferences) return <p className="notes__state" role="status">Loading your settings…</p>;

  return (
    <div className="note-settings">
      {action.error && <p className="banner banner--error" role="alert">{describeError(action.error)}</p>}

      <fieldset className="note-settings__group" disabled={action.busy}>
        <legend className="members__settings-title">Notify me about</legend>
        {TYPES.map(([type, label]) => (
          <label key={type} className="note-settings__row">
            {label}
            <input
              type="checkbox"
              checked={!preferences.disabledTypes.includes(type)}
              onChange={(e) => {
                const enabled = e.target.checked;
                action.run(() => setTypeEnabled(type, enabled));
              }}
            />
          </label>
        ))}
      </fieldset>

      {items.length > 0 && (
        <fieldset className="note-settings__group" disabled={action.busy}>
          <legend className="members__settings-title">Mute circles</legend>
          <p className="note-settings__hint">
            A muted circle’s notifications stay in the list, but don’t add to the bell’s number or pop up. Calls still ring.
          </p>
          {items.map((c) => (
            <label key={c.groupId} className="note-settings__row">
              {c.groupName}
              <input
                type="checkbox"
                checked={notifications.isMuted(lower(c.groupId))}
                onChange={(e) => {
                  const muted = e.target.checked;
                  action.run(() => setMuted(c.groupId, muted));
                }}
              />
            </label>
          ))}
        </fieldset>
      )}

      {popUps && (
        <section className="note-settings__group" aria-labelledby="pop-ups">
          <h3 id="pop-ups" className="members__settings-title">Pop-ups in this browser</h3>
          {(popUps === 'on' || popUps === 'off') && (
            <button
              type="button"
              className="pill-button pill-button--outline"
              disabled={action.busy}
              onClick={() => action.run(popUps === 'on' ? turnOff : turnOn)}
            >
              {turningOn ? 'Turning on…' : popUps === 'on' ? 'Turn off pop-ups' : 'Turn on pop-ups'}
            </button>
          )}
          <p className="note-settings__hint">{POP_UP_TEXT[popUps]}</p>
        </section>
      )}
    </div>
  );
}
