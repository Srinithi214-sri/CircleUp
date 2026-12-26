import { useState } from 'react';
import Field from '../../../components/Field.jsx';
import { useAuthRedirect } from '../../groups/hooks.js';
import { createAlbum } from '../api.js';
import { describeMediaError } from '../errors.js';
import { MAX_ALBUM_NAME } from '../format.js';

function checkName(name) {
  if (!name) return 'Enter a name for the album.';
  if (name.length > MAX_ALBUM_NAME) return `Use ${MAX_ALBUM_NAME} characters or fewer.`;
  return '';
}

export default function CreateAlbum({ groupId, token, inputRef, onCreated }) {
  const onAuthError = useAuthRedirect();
  const [name, setName] = useState('');
  const [nameError, setNameError] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  async function submit(event) {
    event.preventDefault();
    if (busy) return;
    const trimmed = name.trim();
    const problem = checkName(trimmed);
    setNameError(problem);
    setError('');
    if (problem) return;

    setBusy(true);
    try {
      const album = await createAlbum(token, { name: trimmed, groupId });
      setName('');
      onCreated(album);
    } catch (err) {
      if (onAuthError(err)) return;
      const fieldError = err.fieldErrors?.name;
      if (fieldError) setNameError(String(fieldError));
      else if (err.status === 400) setNameError(describeMediaError(err, 'createAlbum'));
      else setError(describeMediaError(err, 'createAlbum'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="media-card media-form" onSubmit={submit} noValidate>
      <Field
        ref={inputRef}
        id="media-album-name"
        label="Album name"
        value={name}
        onChange={(e) => setName(e.target.value)}
        maxLength={MAX_ALBUM_NAME}
        autoComplete="off"
        disabled={busy}
        error={nameError}
        hint={`Up to ${MAX_ALBUM_NAME} characters. Everyone in the circle can add photos to it.`}
      />
      {error && <p className="banner banner--error" role="alert">{error}</p>}
      <div className="media-form__actions">
        <button type="submit" className="button button--small" disabled={busy}>
          {busy ? 'Creating…' : 'Create album'}
        </button>
      </div>
    </form>
  );
}
