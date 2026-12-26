import { useState } from 'react';
import { ApiError } from '../../api.js';
import { CIRCLE_GONE, describeError } from '../groups/errors.js';
import { useAction } from '../groups/hooks.js';
import { createPin } from './api.js';
import { getPosition, positionMessage } from './helpers.js';

const errorText = (error) =>
  error instanceof ApiError ? describeError(error, { 403: CIRCLE_GONE }) : positionMessage(error);

// pins: the circle's state from useGroupPins
export default function LocationPins({ groupId, token, pins }) {
  const action = useAction();
  const [shared, setShared] = useState(false);

  async function sharePin() {
    if (action.busy) return;
    setShared(false);
    const ok = await action.run(async () => {
      const position = await getPosition();
      await createPin(token, { groupId, ...position });
    });
    if (ok) {
      setShared(true);
      pins.reload();
    }
  }

  const count = pins.pins.length;
  const status = pins.loading && count === 0
    ? 'Loading pins…'
    : count === 0
      ? 'No pins in the last 24 hours.'
      : `${count} ${count === 1 ? 'pin' : 'pins'} on the map.`;

  return (
    <div className="location-pins">
      <div className="location-pins__row">
        <button type="button" className="pill-button pill-button--outline" onClick={sharePin} disabled={action.busy}>
          {action.busy ? 'Finding you…' : 'Share a pin'}
        </button>
        <span className="location-pins__status" role="status">{status}</span>
      </div>
      <p className="field__hint">
        A pin marks where you are right now. It stays in that spot as you move, and disappears after 24 hours.
      </p>

      {shared && !action.error && (
        <p className="banner banner--info location-pins__notice" role="status">Pin shared with the circle.</p>
      )}
      {action.error && (
        <p className="banner banner--error location-pins__notice" role="alert">{errorText(action.error)}</p>
      )}
      {pins.error && (
        <div className="banner banner--error location-pins__notice location-pins__error" role="alert">
          <p>Couldn’t load pins: {describeError(pins.error, { 403: CIRCLE_GONE })}</p>
          <button type="button" className="button button--small" onClick={pins.reload}>Try again</button>
        </div>
      )}
    </div>
  );
}
