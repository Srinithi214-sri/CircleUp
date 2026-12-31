import { useEffect, useRef, useState } from 'react';
import { deleteUpiQr, getMyUpiQr, getMyUpiQrImage, uploadUpiQr } from '../../media/api.js';
import { describeError } from '../errors.js';
import { formatDateTime } from '../format.js';
import { useAuthRedirect } from '../hooks.js';

const ACCEPTED = ['image/jpeg', 'image/png', 'image/webp', 'image/gif'];
const MAX_BYTES = 10 * 1024 * 1024;

const UPLOAD_ERRORS = {
  400: 'That file isn’t a JPEG, PNG, WebP or GIF image, or it’s empty. Choose another image.',
  409: 'Your QR code was changed somewhere else just now. Try again.',
  413: 'That image is larger than 10 MB. Choose a smaller one.',
};

// Your own UPI QR code, kept on your account by media-service (not on any expense): members of your
// groups who owe you see it when they settle up. Shown on the Add expense screen, but it's managed
// here on its own; adding an expense never uploads anything.
export default function UpiQrManager() {
  const onAuthError = useAuthRedirect();
  const input = useRef(null);
  const shownUrl = useRef(null); // the object URL on screen; revoked only once it's replaced
  const [qr, setQr] = useState({ status: 'loading', info: null, url: null, message: '' });
  const [attempt, setAttempt] = useState(0);
  const [busy, setBusy] = useState(null); // 'upload' | 'delete'
  const [askingToDelete, setAskingToDelete] = useState(false);
  const [notice, setNotice] = useState('');
  const [error, setError] = useState('');

  const show = (next) => {
    if (shownUrl.current && shownUrl.current !== next.url) URL.revokeObjectURL(shownUrl.current);
    shownUrl.current = next.url;
    setQr(next);
  };

  // GET /api/media/upi-qr says whether there is one (404: none); the image comes separately as bytes.
  // While a new image loads, the previous one stays on screen.
  useEffect(() => {
    let active = true;
    getMyUpiQr()
      .then((info) => getMyUpiQrImage().then((blob) => ({ info, blob })))
      .then(({ info, blob }) => {
        if (active) show({ status: 'ready', info, url: URL.createObjectURL(blob), message: '' });
      })
      .catch((err) => {
        if (!active || onAuthError(err)) return;
        if (err.status === 404) show({ status: 'none', info: null, url: null, message: '' });
        else show({ status: 'error', info: null, url: null, message: describeError(err, {}, "We couldn't load your UPI QR code.") });
      });
    return () => {
      active = false;
    };
  }, [attempt, onAuthError]);

  useEffect(() => () => {
    if (shownUrl.current) URL.revokeObjectURL(shownUrl.current);
  }, []);

  const reload = () => {
    setQr((current) => ({ ...current, status: current.url ? current.status : 'loading', message: '' }));
    setAttempt((n) => n + 1);
  };

  async function upload(event) {
    const file = event.target.files?.[0];
    event.target.value = ''; // choosing the same file again still triggers a change
    if (!file || busy) return;
    setNotice('');
    setError('');
    if (!ACCEPTED.includes(file.type)) {
      setError(UPLOAD_ERRORS[400]);
      return;
    }
    if (file.size > MAX_BYTES) {
      setError(UPLOAD_ERRORS[413]);
      return;
    }
    const replacing = qr.status === 'ready';
    setBusy('upload');
    try {
      await uploadUpiQr(file);
      setNotice(replacing ? 'Your UPI QR code was replaced.' : 'Your UPI QR code was uploaded.');
      reload();
    } catch (err) {
      if (!onAuthError(err)) setError(describeError(err, UPLOAD_ERRORS, "Your QR code couldn't be uploaded. Try again."));
    } finally {
      setBusy(null);
    }
  }

  async function remove() {
    if (busy) return;
    setBusy('delete');
    setNotice('');
    setError('');
    try {
      await deleteUpiQr();
      setNotice('Your UPI QR code was removed.');
    } catch (err) {
      if (onAuthError(err)) return;
      if (err.status !== 404) {
        setError(describeError(err, { 409: UPLOAD_ERRORS[409] }, "Your QR code couldn't be removed. Try again."));
        setBusy(null);
        setAskingToDelete(false);
        return;
      }
      // 404: it was already gone
    }
    setBusy(null);
    setAskingToDelete(false);
    show({ status: 'none', info: null, url: null, message: '' });
  }

  const chooseFile = () => input.current?.click();

  return (
    <section className="exp-section exp-card exp-upi-manage" aria-labelledby="upi-qr-heading">
      <h3 id="upi-qr-heading" className="exp-label">Your UPI QR code</h3>
      <p className="exp-muted">
        Members of your groups who owe you see this code when they settle up with you. It belongs to your
        account, not to this expense, and adding an expense never uploads it.
      </p>

      {notice && (
        <p className="banner banner--info" role="status">
          {notice}
        </p>
      )}
      {error && (
        <p className="banner banner--error" role="alert">
          {error}
        </p>
      )}

      <input
        ref={input}
        type="file"
        accept={ACCEPTED.join(',')}
        className="exp-visually-hidden"
        tabIndex={-1}
        aria-hidden="true"
        onChange={upload}
      />

      {qr.status === 'loading' ? (
        <p className="exp-muted" role="status">Loading your UPI QR code…</p>
      ) : qr.status === 'error' ? (
        <div role="alert">
          <p className="exp-muted">{qr.message}</p>
          <button type="button" className="button button--small exp-button-outline" onClick={reload}>
            Try again
          </button>
        </div>
      ) : qr.status === 'none' ? (
        <>
          <p className="exp-upi__note">You haven’t uploaded a UPI QR code yet.</p>
          <div className="exp-actions">
            <button type="button" className="button button--small" onClick={chooseFile} disabled={busy !== null}>
              {busy === 'upload' ? 'Uploading…' : 'Upload QR code'}
            </button>
          </div>
        </>
      ) : (
        <>
          <div className="exp-upi__frame">
            <img className="exp-upi__qr" src={qr.url} alt="Your UPI QR code" />
          </div>
          {qr.info?.updatedAt && (
            <p className="exp-muted">Uploaded · last changed {formatDateTime(qr.info.updatedAt)}</p>
          )}
          {askingToDelete ? (
            <div className="exp-confirm exp-confirm--inline" role="group" aria-label="Remove your UPI QR code?">
              <p>Remove your UPI QR code? People who owe you won’t see a code to pay you until you upload one again.</p>
              <div className="exp-actions">
                <button type="button" className="button button--small exp-button-danger" onClick={remove} disabled={busy !== null}>
                  {busy === 'delete' ? 'Removing…' : 'Remove QR code'}
                </button>
                <button
                  type="button"
                  className="button button--small exp-button-outline"
                  onClick={() => setAskingToDelete(false)}
                  disabled={busy !== null}
                >
                  Keep it
                </button>
              </div>
            </div>
          ) : (
            <div className="exp-actions">
              <button type="button" className="button button--small exp-button-outline" onClick={chooseFile} disabled={busy !== null}>
                {busy === 'upload' ? 'Uploading…' : 'Replace QR code'}
              </button>
              <button
                type="button"
                className="button button--small exp-button-outline"
                onClick={() => setAskingToDelete(true)}
                disabled={busy !== null}
              >
                Remove
              </button>
            </div>
          )}
        </>
      )}
    </section>
  );
}
