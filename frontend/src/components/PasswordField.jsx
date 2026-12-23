import { useState } from 'react';
import Field from './Field.jsx';

// A password field with a Show/Hide button inside the input.
export default function PasswordField(props) {
  const [visible, setVisible] = useState(false);

  return (
    <Field {...props} type={visible ? 'text' : 'password'}>
      {(input) => (
        <div className="field__password">
          {input}
          <button
            type="button"
            className="field__toggle"
            onClick={() => setVisible((v) => !v)}
            aria-controls={props.id}
            aria-label={visible ? 'Hide password' : 'Show password'}
          >
            {visible ? 'Hide' : 'Show'}
          </button>
        </div>
      )}
    </Field>
  );
}
