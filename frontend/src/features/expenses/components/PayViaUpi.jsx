import { useEffect, useState } from 'react';
import { getMemberUpiQr, getMemberUpiQrImage } from '../../media/api.js';
import { describeError } from '../errors.js';
import { formatMoney } from '../format.js';
import { useAuthRedirect } from '../hooks.js';
import { CheckIcon } from './Icons.jsx';

const QR_ERRORS = {
  403: "You can't see this QR code because you're not both in this group any more.",
  404: 'No UPI QR code has been uploaded.',
};

// The debtor's side of a payment: the creditor's own UPI QR (from media-service, looked up by the
// creditor's user ID within this group), what to do, and "Mark as paid". CircleUp never checks the
// UPI payment itself: marking it as paid only asks the creditor to confirm it.
export default function PayViaUpi({ groupId, creditorId, creditorName, amount, busy, onMarkPaid, onClose }) {
  const onAuthError = useAuthRedirect();
  const [qr, setQr] = useState({ status: 'loading', url: null, message: '' });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    let url = null;
    getMemberUpiQr(creditorId, groupId)
      .then(() => getMemberUpiQrImage(creditorId, groupId))
      .then((blob) => {
        if (!active) return;
        url = URL.createObjectURL(blob);
        setQr({ status: 'ready', url, message: '' });
      })
      .catch((err) => {
        if (!active || onAuthError(err)) return;
        if (err.status === 404) setQr({ status: 'missing', url: null, message: '' });
        else setQr({ status: 'error', url: null, message: describeError(err, QR_ERRORS, "We couldn't load the QR code.") });
      });
    return () => {
      active = false;
      if (url) URL.revokeObjectURL(url);
    };
  }, [creditorId, groupId, attempt, onAuthError]);

  function retry() {
    setQr({ status: 'loading', url: null, message: '' });
    setAttempt((n) => n + 1);
  }

  const money = formatMoney(amount);

  return (
    <div className="exp-upi" role="group" aria-label={`Pay ${creditorName} via UPI`}>
      <p className="exp-upi__title">Pay {creditorName} {money} via UPI</p>

      {qr.status === 'ready' ? (
        <div className="exp-upi__frame">
          <img className="exp-upi__qr" src={qr.url} alt={`${creditorName}’s UPI QR code`} />
        </div>
      ) : qr.status === 'loading' ? (
        <p className="exp-muted" role="status">Loading {creditorName}’s QR code…</p>
      ) : qr.status === 'missing' ? (
        <p className="exp-upi__note">
          {creditorName} hasn’t uploaded a UPI QR code yet. Pay them another way, then mark it as paid.
        </p>
      ) : (
        <div className="exp-upi__note" role="alert">
          <p>{qr.message}</p>
          <button type="button" className="button button--small exp-button-outline" onClick={retry}>
            Try again
          </button>
        </div>
      )}

      <ol className="exp-upi__steps">
        <li>Pay {money} to {creditorName} with your UPI app{qr.status === 'ready' ? ' by scanning this code' : ''}.</li>
        <li>Come back and tap <strong>Mark as paid</strong>.</li>
        <li>{creditorName} checks their UPI app and confirms they received it. Until then it isn’t counted.</li>
      </ol>
      <p className="exp-muted">CircleUp doesn’t verify UPI payments: {creditorName} confirms them.</p>

      <div className="exp-actions">
        <button type="button" className="button button--small" onClick={onMarkPaid} disabled={busy}>
          <CheckIcon />
          {busy ? 'Marking as paid…' : 'Mark as paid'}
        </button>
        <button type="button" className="button button--small exp-button-outline" onClick={onClose} disabled={busy}>
          Close
        </button>
      </div>
    </div>
  );
}
