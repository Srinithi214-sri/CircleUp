import { useRef, useState } from 'react';
import Field from '../../../components/Field.jsx';
import { useAuthRedirect } from '../../groups/hooks.js';
import { uploadPhoto } from '../api.js';
import { describeMediaError } from '../errors.js';
import { checkPhoto, formatSize, PHOTO_TYPES } from '../format.js';

export const PHOTO_INPUT_ID = 'media-photo-file';

// albums: the list to choose from, or leave out and pass albumId to upload into that album
export default function UploadPhoto({ groupId, albums, albumId: fixedAlbumId, onUploaded }) {
  const onAuthError = useAuthRedirect();
  const [file, setFile] = useState(null);
  const [fileError, setFileError] = useState('');
  const [albumId, setAlbumId] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState('');
  const [inputKey, setInputKey] = useState(0);
  const uploading = useRef(false);
  const latestCheck = useRef(0);

  async function choose(event) {
    const next = event.target.files?.[0] ?? null;
    setFile(next);
    setFileError('');
    setError('');
    setDone('');
    if (!next) return;
    const check = ++latestCheck.current;
    const problem = await checkPhoto(next);
    if (check === latestCheck.current) setFileError(problem);
  }

  async function submit(event) {
    event.preventDefault();
    if (uploading.current) return;
    uploading.current = true;
    setError('');
    setDone('');

    const problem = await checkPhoto(file);
    if (problem) {
      setFileError(problem);
      uploading.current = false;
      return;
    }

    setBusy(true);
    const chosenAlbumId = fixedAlbumId ?? (albumId || null);
    const started = performance.now();
    try {
      const media = await uploadPhoto({ file, groupId, albumId: chosenAlbumId });
      const seconds = (performance.now() - started) / 1000;
      onUploaded(media, chosenAlbumId);
      setDone(`Photo uploaded (took ${seconds.toFixed(1)} s).`);
      setFile(null);
      setInputKey((key) => key + 1);
    } catch (err) {
      if (!onAuthError(err)) setError(describeMediaError(err, 'upload'));
    } finally {
      uploading.current = false;
      setBusy(false);
    }
  }

  return (
    <form className="media-card media-form" onSubmit={submit} noValidate>
      <Field
        key={inputKey}
        id={PHOTO_INPUT_ID}
        label="Photo"
        type="file"
        accept={PHOTO_TYPES}
        onChange={choose}
        disabled={busy}
        error={fileError}
        hint={file ? `${file.name} · ${formatSize(file.size)}` : 'JPEG, PNG, GIF or WebP, up to 10 MB.'}
      />

      {albums && (
        <div className="field">
          <label className="field__label" htmlFor="media-photo-album">
            Album<span className="field__optional"> (optional)</span>
          </label>
          <select
            id="media-photo-album"
            className="field__input"
            value={albumId}
            onChange={(e) => setAlbumId(e.target.value)}
            disabled={busy}
          >
            <option value="">No album</option>
            {albums.map((album) => (
              <option key={album.id} value={album.id}>{album.name}</option>
            ))}
          </select>
        </div>
      )}

      {error && <p className="banner banner--error" role="alert">{error}</p>}
      {done && <p className="banner banner--info" role="status">{done}</p>}

      <div className="media-form__actions">
        <button type="submit" className="button button--small" disabled={busy || !file || Boolean(fileError)}>
          {busy ? 'Uploading…' : 'Upload photo'}
        </button>
        {busy && <span className="media-note" role="status">Uploading {file?.name}. Keep this page open.</span>}
      </div>
    </form>
  );
}
