import { useState } from 'react';
import { cancelPayment, confirmPayment } from '../api.js';
import { describeError } from '../errors.js';
import { formatMoney } from '../format.js';
import { useAuthRedirect } from '../hooks.js';
import { announceSettled, isSettled, SETTLEMENT_ERRORS } from '../settlements.js';
import { CheckIcon } from './Icons.jsx';

// The receiver's two answers to a CLAIMED payment: Received (-> SETTLED) or Cancel (-> CANCELLED).
// Nothing changes on screen until expense-service has accepted the answer; onChanged(updated, kind)
// then lets the page refresh. Show it only to the receiver of a CLAIMED payment; expense-service
// refuses anyone else anyway.
//
// payerName / payeeName: real names (never "You"), for the chat message once it's settled.
// payerLabel: how the payer is called on this screen.
export default function ConfirmPaymentActions({ payment, token, groupId, payerName, payeeName, payerLabel, onChanged }) {
  const onAuthError = useAuthRedirect();
  const [busy, setBusy] = useState(null); // 'confirm' | 'cancel' while waiting for the answer
  const [askingToCancel, setAskingToCancel] = useState(false);
  const [error, setError] = useState('');

  async function answer(kind) {
    if (busy) return;
    setBusy(kind);
    setError('');
    try {
      const updated = kind === 'confirm'
        ? await confirmPayment(token, payment.settlementId)
        : await cancelPayment(token, payment.settlementId);
      if (kind === 'confirm' && isSettled(updated.status)) {
        await announceSettled(groupId, updated, payerName, payeeName);
      }
      onChanged(updated, kind);
    } catch (err) {
      if (onAuthError(err)) return;
      setError(describeError(err, SETTLEMENT_ERRORS[kind]));
      setAskingToCancel(false);
    } finally {
      setBusy(null);
    }
  }

  const amount = formatMoney(payment.amount);

  return (
    <div className="exp-claim">
      {error && (
        <p className="banner banner--error" role="alert">
          {error}
        </p>
      )}

      {askingToCancel ? (
        <div className="exp-confirm exp-confirm--inline" role="group" aria-label="Cancel this payment?">
          <p>
            Didn’t receive {amount} from {payerLabel}? Cancelling records in CircleUp that you didn’t
            confirm this payment, and asks {payerLabel} to check it and try again. It doesn’t reverse or
            refund any UPI transfer.
          </p>
          <div className="exp-actions">
            <button
              type="button"
              className="button button--small exp-button-danger"
              onClick={() => answer('cancel')}
              disabled={busy !== null}
            >
              {busy === 'cancel' ? 'Cancelling…' : 'Cancel payment'}
            </button>
            <button
              type="button"
              className="button button--small exp-button-outline"
              onClick={() => setAskingToCancel(false)}
              disabled={busy !== null}
            >
              Keep waiting
            </button>
          </div>
        </div>
      ) : (
        <>
          <p className="exp-muted">Check your UPI app. It only counts in the balances once you confirm it.</p>
          <div className="exp-actions">
            <button type="button" className="button button--small" onClick={() => answer('confirm')} disabled={busy !== null}>
              <CheckIcon />
              {busy === 'confirm' ? 'Confirming…' : 'Received'}
            </button>
            <button
              type="button"
              className="button button--small exp-button-outline"
              onClick={() => setAskingToCancel(true)}
              disabled={busy !== null}
            >
              Cancel
            </button>
          </div>
        </>
      )}
    </div>
  );
}
