import { useState } from 'react';
import Field from '../../../components/Field.jsx';
import { createCircle, joinCircle, updateCircle } from '../api.js';
import { CIRCLE_GONE, describeError, describeJoinError, NOT_ALLOWED } from '../errors.js';
import { useAction } from '../hooks.js';
import Dialog from './Dialog.jsx';

const NAME_MAX = 100;
const DESCRIPTION_MAX = 500;

// The form shared by "Create a circle" and "Edit circle". Checks the same limits as group-service
// (name 1 to 100 characters, description up to 500) before sending, so most mistakes never leave the page.
function CircleForm({ initial, submitLabel, busyLabel, onSubmit, action }) {
  const [name, setName] = useState(initial?.groupName ?? '');
  const [description, setDescription] = useState(initial?.groupDescription ?? '');
  const [errors, setErrors] = useState({});

  async function submit(event) {
    event.preventDefault();
    const found = {};
    if (!name.trim()) found.groupName = 'Give the circle a name.';
    else if (name.trim().length > NAME_MAX) found.groupName = `Keep the name to ${NAME_MAX} characters.`;
    if (description.trim().length > DESCRIPTION_MAX) found.groupDescription = `Keep the description to ${DESCRIPTION_MAX} characters.`;
    setErrors(found);
    if (Object.keys(found).length) return;
    await onSubmit({ groupName: name.trim(), groupDescription: description.trim() });
  }

  // group-service's own field messages ("must not be blank") if it still refused something
  const serverFields = action.error?.fieldErrors ?? {};

  return (
    <form className="dialog__form" onSubmit={submit} noValidate>
      <Field
        id="circle-name"
        label="Name"
        value={name}
        onChange={(e) => setName(e.target.value)}
        placeholder="Goa trip ’27"
        maxLength={NAME_MAX}
        autoComplete="off"
        autoFocus
        error={errors.groupName || serverFields.groupName}
      />
      <Field
        id="circle-description"
        label="Description"
        optional
        value={description}
        onChange={(e) => setDescription(e.target.value)}
        placeholder="Who’s in it, or what it’s for"
        maxLength={DESCRIPTION_MAX}
        autoComplete="off"
        error={errors.groupDescription || serverFields.groupDescription}
      />
      {action.error && !Object.keys(serverFields).length && (
        <p className="banner banner--error" role="alert">{action.message}</p>
      )}
      <div className="dialog__actions">
        <button type="submit" className="button button--small" disabled={action.busy}>
          {action.busy ? busyLabel : submitLabel}
        </button>
      </div>
    </form>
  );
}

export function CreateCircleDialog({ open, onClose, token, onCreated }) {
  const action = useAction();
  return (
    <Dialog
      open={open}
      onClose={() => { action.clearError(); onClose(); }}
      title="Create a circle"
      description="You’ll be its owner. Invite people with its code once it’s made."
    >
      <CircleForm
        submitLabel="Create circle"
        busyLabel="Creating…"
        action={{ ...action, message: describeError(action.error) }}
        onSubmit={async (values) => {
          let created;
          if (await action.run(async () => { created = await createCircle(token, values); })) onCreated(created);
        }}
      />
    </Dialog>
  );
}

export function EditCircleDialog({ open, onClose, token, circle, onSaved }) {
  const action = useAction();
  return (
    <Dialog open={open} onClose={() => { action.clearError(); onClose(); }} title="Edit circle">
      <CircleForm
        // key: start from the latest name each time it opens
        key={open ? circle.groupId : 'closed'}
        initial={circle}
        submitLabel="Save changes"
        busyLabel="Saving…"
        action={{ ...action, message: describeError(action.error, { 403: NOT_ALLOWED, 404: CIRCLE_GONE }) }}
        onSubmit={async (values) => {
          if (await action.run(() => updateCircle(token, circle.groupId, values))) onSaved();
        }}
      />
    </Dialog>
  );
}

export function JoinCircleDialog({ open, onClose, token, onJoined }) {
  const action = useAction();
  const [code, setCode] = useState('');
  const [error, setError] = useState('');

  function close() {
    action.clearError();
    setError('');
    setCode('');
    onClose();
  }

  async function submit(event) {
    event.preventDefault();
    const clean = code.trim();
    if (!clean) {
      setError('Enter the invite code you were sent.');
      return;
    }
    setError('');
    let joined;
    if (await action.run(async () => { joined = await joinCircle(token, clean); })) {
      setCode('');
      onJoined(joined);
    }
  }

  return (
    <Dialog
      open={open}
      onClose={close}
      title="Join with a code"
      description="Ask the circle’s owner or an admin for its invite code. Capital letters don’t matter."
    >
      <form className="dialog__form" onSubmit={submit} noValidate>
        <Field
          id="invite-code"
          label="Invite code"
          value={code}
          onChange={(e) => setCode(e.target.value)}
          placeholder="K7QM3XPA9R"
          maxLength={20}
          autoComplete="off"
          autoCapitalize="characters"
          spellCheck={false}
          autoFocus
          error={error || (action.error ? describeJoinError(action.error) : '')}
        />
        <div className="dialog__actions">
          <button type="submit" className="button button--small" disabled={action.busy}>
            {action.busy ? 'Joining…' : 'Join circle'}
          </button>
        </div>
      </form>
    </Dialog>
  );
}

// "Are you sure?" for anything that can't be undone. The button says exactly what will happen.
export function ConfirmDialog({ open, onClose, title, children, confirmLabel, busyLabel, danger = false, onConfirm, action, errorMessage }) {
  return (
    <Dialog open={open} onClose={() => { action.clearError(); onClose(); }} title={title}>
      <div className="dialog__form">
        <div className="dialog__text">{children}</div>
        {action.error && <p className="banner banner--error" role="alert">{errorMessage}</p>}
        <div className="dialog__actions">
          <button type="button" className="text-button" onClick={onClose}>Cancel</button>
          <button
            type="button"
            className={`button button--small${danger ? ' button--danger' : ''}`}
            disabled={action.busy}
            onClick={onConfirm}
          >
            {action.busy ? busyLabel : confirmLabel}
          </button>
        </div>
      </div>
    </Dialog>
  );
}
