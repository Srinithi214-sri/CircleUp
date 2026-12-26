import { useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router';
import { login } from '../api.js';
import { saveToken, takeDestination } from '../auth.js';
import Field from '../components/Field.jsx';
import PasswordField from '../components/PasswordField.jsx';

function validate({ email, password }) {
  const errors = {};
  if (!email.trim()) errors.email = 'Enter your email address.';
  else if (!/^\S+@\S+\.\S+$/.test(email.trim())) errors.email = 'Enter an email address like name@example.com.';
  if (!password) errors.password = 'Enter your password.';
  return errors;
}

export default function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  // Set by the register page when the account was created but the automatic login failed.
  const notice = location.state?.notice;

  const [values, setValues] = useState({ email: location.state?.email ?? '', password: '' });
  const [fieldErrors, setFieldErrors] = useState({});
  const [formError, setFormError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const update = (name) => (event) => {
    setValues((v) => ({ ...v, [name]: event.target.value }));
    if (fieldErrors[name]) setFieldErrors((e) => ({ ...e, [name]: undefined }));
  };

  async function handleSubmit(event) {
    event.preventDefault();
    setFormError('');

    const errors = validate(values);
    setFieldErrors(errors);
    if (Object.keys(errors).length) return;

    setSubmitting(true);
    try {
      const tokens = await login(values.email.trim(), values.password);
      saveToken(tokens);
      navigate(takeDestination(), { replace: true });
    } catch (error) {
      setFormError(error.message);
      setFieldErrors(error.fieldErrors ?? {});
      setSubmitting(false);
    }
  }

  return (
    <>
      <h1 className="auth__title">Welcome back.</h1>
      <p className="auth__lede">Log in to see your groups, plans and who owes what.</p>

      {formError ? (
        <p className="banner banner--error" role="alert">{formError}</p>
      ) : (
        notice && <p className="banner banner--info" role="status">{notice}</p>
      )}

      <form className="auth__fields" onSubmit={handleSubmit} noValidate>
        <Field
          id="email"
          label="Email"
          type="email"
          autoComplete="email"
          inputMode="email"
          value={values.email}
          onChange={update('email')}
          error={fieldErrors.email}
          autoFocus
        />
        <PasswordField
          id="password"
          label="Password"
          autoComplete="current-password"
          value={values.password}
          onChange={update('password')}
          error={fieldErrors.password}
        />

        <button className="button" type="submit" disabled={submitting}>
          {submitting ? 'Logging in…' : 'Log in'}
        </button>
      </form>

      <p className="auth__switch">
        New to CircleUp? <Link to="/register">Create an account</Link>
      </p>
    </>
  );
}
