import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { login, register } from '../api.js';
import { saveTokens, takeDestination } from '../auth.js';
import Field from '../components/Field.jsx';
import PasswordField from '../components/PasswordField.jsx';

// The same limits as authentication-service (UserDTO): 8 to 72 characters
const MIN_PASSWORD = 8;
const MAX_PASSWORD = 72;

// Phone numbers are saved in one form, "+" then country code and number with nothing in between
// (+919876543210), the same form circle invites use. Then "+91 98765 43210" and "+91-9876543210"
// count as the same number, and authentication-service's "one account per number" rule holds.
const PHONE = /^\+[1-9]\d{7,14}$/;
const cleanPhone = (value) => value.replace(/[\s\-().]/g, '');

// Yesterday in local time as YYYY-MM-DD: the backend requires a date of birth in the past.
function yesterday() {
  const d = new Date();
  d.setDate(d.getDate() - 1);
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

// These limits match UserDTO in authentication-service, so most mistakes are caught before sending.
function validate(v) {
  const errors = {};
  const fullName = `${v.firstName.trim()} ${v.lastName.trim()}`.trim();

  if (!v.firstName.trim()) errors.firstName = 'Enter your first name.';
  else if (fullName.length > 100) errors.firstName = 'Your full name must be 100 characters or fewer.';

  if (!v.email.trim()) errors.email = 'Enter your email address.';
  else if (!/^\S+@\S+\.\S+$/.test(v.email.trim())) errors.email = 'Enter an email address like name@example.com.';
  else if (v.email.trim().length > 254) errors.email = 'Email must be 254 characters or fewer.';

  // Optional: only checked when something was typed
  const phone = cleanPhone(v.phoneNumber);
  if (phone && !PHONE.test(phone)) {
    errors.phoneNumber = phone.startsWith('+')
      ? 'That doesn’t look like a full phone number. Check the digits.'
      : 'Start with + and the country code, like +91 98765 43210.';
  }

  if (!v.password) errors.password = 'Choose a password.';
  else if (v.password.length < MIN_PASSWORD) errors.password = `Use at least ${MIN_PASSWORD} characters.`;
  else if (v.password.length > MAX_PASSWORD) errors.password = `Use ${MAX_PASSWORD} characters or fewer.`;

  if (!v.dateOfBirth) errors.dateOfBirth = 'Enter your date of birth.';
  else if (v.dateOfBirth > yesterday()) errors.dateOfBirth = 'Date of birth must be in the past.';

  if (!v.region.trim()) errors.region = 'Enter your city or region.';
  else if (v.region.trim().length > 50) errors.region = 'Region must be 50 characters or fewer.';

  return errors;
}

// The server reports errors by DTO field; fullName belongs to the first-name input here.
function toFormErrors(serverErrors = {}) {
  const { fullName, ...rest } = serverErrors;
  return fullName ? { ...rest, firstName: fullName } : rest;
}

export default function RegisterPage() {
  const navigate = useNavigate();
  const [values, setValues] = useState({
    firstName: '',
    lastName: '',
    email: '',
    phoneNumber: '',
    password: '',
    dateOfBirth: '',
    region: '',
  });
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
    if (Object.keys(errors).length) {
      // Move focus to the first field with a problem.
      document.getElementById(Object.keys(errors)[0])?.focus();
      return;
    }

    const email = values.email.trim();
    setSubmitting(true);

    try {
      await register({
        fullName: `${values.firstName.trim()} ${values.lastName.trim()}`.trim(),
        email,
        // Left out when empty: the account then has no number
        phoneNumber: cleanPhone(values.phoneNumber) || undefined,
        password: values.password,
        dateOfBirth: values.dateOfBirth,
        region: values.region.trim(),
      });
    } catch (error) {
      if (error.status === 409) {
        // authentication-service says which one is taken: "... email already exists" or "Phone number is already registered"
        if (/^phone/i.test(error.message)) {
          setFieldErrors({ phoneNumber: 'An account already uses this phone number. Log in instead, or leave it empty.' });
        } else if (/email already exists/i.test(error.message)) {
          setFieldErrors({ email: 'An account already uses this email. Log in instead.' });
        } else {
          setFormError('An account already uses this email or phone number.');
        }
      } else {
        setFormError(error.message);
        setFieldErrors(toFormErrors(error.fieldErrors));
      }
      setSubmitting(false);
      return;
    }

    // Registering doesn't return a token, so log in with the same details and go straight in.
    try {
      saveTokens(await login(email, values.password));
      navigate(takeDestination(), { replace: true });
    } catch {
      navigate('/login', {
        replace: true,
        state: { email, notice: 'Your account is ready. Log in to continue.' },
      });
    }
  }

  return (
    <>
      <h1 className="auth__title">Start your circle.</h1>
      <p className="auth__lede">Create your account. Then make a group or join one with an invite code.</p>

      {formError && <p className="banner banner--error" role="alert">{formError}</p>}

      <form className="auth__fields" onSubmit={handleSubmit} noValidate>
        <div className="field-row">
          <Field
            id="firstName"
            label="First name"
            autoComplete="given-name"
            value={values.firstName}
            onChange={update('firstName')}
            error={fieldErrors.firstName}
            autoFocus
          />
          <Field
            id="lastName"
            label="Last name"
            optional
            autoComplete="family-name"
            value={values.lastName}
            onChange={update('lastName')}
            error={fieldErrors.lastName}
          />
        </div>
        <Field
          id="email"
          label="Email"
          type="email"
          autoComplete="email"
          inputMode="email"
          value={values.email}
          onChange={update('email')}
          error={fieldErrors.email}
        />
        <Field
          id="phoneNumber"
          label="Phone number"
          optional
          type="tel"
          autoComplete="tel"
          inputMode="tel"
          placeholder="+91 98765 43210"
          maxLength={20}
          hint="With the country code."
          value={values.phoneNumber}
          onChange={update('phoneNumber')}
          error={fieldErrors.phoneNumber}
        />
        <PasswordField
          id="password"
          label="Password"
          autoComplete="new-password"
          hint={`At least ${MIN_PASSWORD} characters.`}
          value={values.password}
          onChange={update('password')}
          error={fieldErrors.password}
        />
        <div className="field-row">
          <Field
            id="dateOfBirth"
            label="Date of birth"
            type="date"
            autoComplete="bday"
            max={yesterday()}
            value={values.dateOfBirth}
            onChange={update('dateOfBirth')}
            error={fieldErrors.dateOfBirth}
          />
          <Field
            id="region"
            label="City or region"
            autoComplete="address-level1"
            value={values.region}
            onChange={update('region')}
            error={fieldErrors.region}
          />
        </div>

        <button className="button" type="submit" disabled={submitting}>
          {submitting ? 'Creating account…' : 'Create account'}
        </button>
      </form>

      <p className="auth__switch">
        Already have an account? <Link to="/login">Log in</Link>
      </p>
    </>
  );
}
