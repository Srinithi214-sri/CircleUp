import { useState } from 'react';
import { Link } from 'react-router';
import Field from '../../../components/Field.jsx';
import { formatMoney, fromHundredths, SPLIT_LABELS, toHundredths } from '../format.js';
import Avatar from './Avatar.jsx';

// The same limits as expense-service's ExpenseRequest and ExpenseShareRequest
const LIMITS = {
  description: 500, // the expenses.description column is VARCHAR(500)
  note: 500, //        @Size(max = 500)
  category: 50, //     @Size(max = 50)
  amountDigits: 10, // @TwoDecimals: 10 whole digits, 2 decimals
  percentDigits: 3, // @TwoDecimals: 3 whole digits, 2 decimals
};

const SPLIT_TYPES = ['EQUAL', 'EXACT', 'PERCENTAGE'];

// Request field names from the backend, mapped to the field that shows the error
const SERVER_FIELDS = {
  description: 'description',
  amount: 'amount',
  expenseDate: 'expenseDate',
  paidBy: 'paidBy',
  note: 'note',
  category: 'category',
  splitType: 'split',
};

function validate(values) {
  const errors = {};
  const shareErrors = {};

  const description = values.description.trim();
  if (!description) errors.description = 'Enter what the expense was for, like "Dinner".';
  else if (description.length > LIMITS.description) {
    errors.description = `Keep it to ${LIMITS.description} characters or fewer.`;
  }

  const total = toHundredths(values.amount, LIMITS.amountDigits);
  if (!values.amount.trim()) errors.amount = 'Enter the amount.';
  else if (total === null) errors.amount = 'Enter an amount like 450 or 450.50, with up to 2 decimals.';
  else if (total === 0) errors.amount = 'The amount must be more than ₹0.';

  if (!values.expenseDate) errors.expenseDate = 'Choose the date of the expense.';
  if (!values.paidBy) errors.paidBy = 'Choose who paid.';
  if (values.category.trim().length > LIMITS.category) {
    errors.category = `Keep the category to ${LIMITS.category} characters or fewer.`;
  }
  if (values.note.trim().length > LIMITS.note) errors.note = `Keep the note to ${LIMITS.note} characters or fewer.`;

  const people = values.participants;
  if (people.length === 0) {
    errors.split = 'Choose at least one person to split it with.';
  } else if (values.splitType === 'EXACT') {
    let sum = 0;
    for (const userId of people) {
      const cents = toHundredths(values.exact[userId] ?? '', LIMITS.amountDigits);
      if (cents === null) shareErrors[userId] = 'Enter an amount like 150 or 150.50.';
      else sum += cents;
    }
    if (!Object.keys(shareErrors).length && total !== null && sum !== total) {
      errors.split = `The amounts add up to ${formatMoney(fromHundredths(sum))}. They need to add up to ${formatMoney(fromHundredths(total))}.`;
    }
  } else if (values.splitType === 'PERCENTAGE') {
    let sum = 0;
    for (const userId of people) {
      const hundredths = toHundredths(values.percent[userId] ?? '', LIMITS.percentDigits);
      if (hundredths === null || hundredths > 10000) shareErrors[userId] = 'Enter a percentage from 0 to 100, like 25 or 33.33.';
      else sum += hundredths;
    }
    if (!Object.keys(shareErrors).length && sum !== 10000) {
      errors.split = `The percentages add up to ${fromHundredths(sum)}%. They need to add up to 100%.`;
    }
  }

  if (Object.keys(shareErrors).length) errors.shares = shareErrors;
  return errors;
}

// What POST and PUT /api/expenses expect. Numbers are sent as JSON numbers; the backend reads
// them as exact decimals.
function toRequest(values, groupId) {
  const shares = values.participants.map((userId) => {
    if (values.splitType === 'EXACT') return { userId, amount: Number(values.exact[userId]) };
    if (values.splitType === 'PERCENTAGE') return { userId, percentage: Number(values.percent[userId]) };
    return { userId };
  });
  return {
    groupId,
    description: values.description.trim(),
    amount: Number(values.amount),
    expenseDate: values.expenseDate,
    note: values.note.trim() || null,
    category: values.category.trim() || null,
    paidBy: values.paidBy,
    splitType: values.splitType,
    shares,
  };
}

/**
 * Add and edit share this form. onSave(body) sends it and throws the ApiError on failure;
 * describe(error) turns that error into the banner text for this action.
 */
export default function ExpenseForm({ initial, members, groupId, submitLabel, busyLabel, cancelTo, onSave, describe }) {
  const [values, setValues] = useState(initial);
  const [errors, setErrors] = useState({});
  const [formError, setFormError] = useState('');
  const [saving, setSaving] = useState(false);

  const set = (name) => (event) => {
    const value = event.target.value;
    setValues((v) => ({ ...v, [name]: value }));
    if (errors[name]) setErrors((e) => ({ ...e, [name]: undefined }));
  };

  const setShare = (kind, userId) => (event) => {
    const value = event.target.value;
    setValues((v) => ({ ...v, [kind]: { ...v[kind], [userId]: value } }));
    if (errors.shares?.[userId]) setErrors((e) => ({ ...e, shares: { ...e.shares, [userId]: undefined } }));
  };

  const toggle = (userId) => {
    setValues((v) => ({
      ...v,
      // Keep the group's member order, whatever order people are ticked in
      participants: v.participants.includes(userId)
        ? v.participants.filter((id) => id !== userId)
        : members.map((m) => m.userId).filter((id) => id === userId || v.participants.includes(id)),
    }));
    setErrors((e) => ({ ...e, split: undefined }));
  };

  const selectAll = (all) => {
    setValues((v) => ({ ...v, participants: all ? members.map((m) => m.userId) : [] }));
    setErrors((e) => ({ ...e, split: undefined }));
  };

  async function handleSubmit(event) {
    event.preventDefault();
    setFormError('');
    const found = validate(values);
    setErrors(found);
    if (Object.keys(found).length) {
      setFormError('Check the highlighted details, then try again.');
      return;
    }

    setSaving(true);
    try {
      await onSave(toRequest(values, groupId));
    } catch (error) {
      if (error.status === 401) return; // the page has already sent the user to log in
      setFormError(describe(error));
      const mapped = {};
      for (const [field, message] of Object.entries(error.fieldErrors ?? {})) {
        const target = SERVER_FIELDS[field] ?? (field.startsWith('shares') ? 'split' : null);
        if (target) mapped[target] = `This wasn't accepted: ${message}.`;
      }
      setErrors(mapped);
      setSaving(false);
    }
  }

  // Live total under the split, so people see what's left before saving
  const total = toHundredths(values.amount, LIMITS.amountDigits);
  let runningTotal = null;
  if (values.splitType === 'EXACT') {
    const sum = values.participants.reduce((s, id) => s + (toHundredths(values.exact[id] ?? '', LIMITS.amountDigits) ?? 0), 0);
    runningTotal = `${formatMoney(fromHundredths(sum))} of ${total === null ? 'the total' : formatMoney(fromHundredths(total))} assigned`;
  } else if (values.splitType === 'PERCENTAGE') {
    const sum = values.participants.reduce((s, id) => s + (toHundredths(values.percent[id] ?? '', LIMITS.percentDigits) ?? 0), 0);
    runningTotal = `${fromHundredths(sum)}% of 100% assigned`;
  } else if (values.participants.length) {
    runningTotal = `Split equally between ${values.participants.length} ${values.participants.length === 1 ? 'person' : 'people'}.`;
  }

  const allSelected = values.participants.length === members.length;

  return (
    <form className="exp-form" onSubmit={handleSubmit} noValidate>
      {formError && (
        <p className="banner banner--error" role="alert">
          {formError}
        </p>
      )}

      <Field
        id="expense-description"
        label="What was it for?"
        value={values.description}
        onChange={set('description')}
        error={errors.description}
        maxLength={LIMITS.description}
        autoComplete="off"
      />

      <div className="field-row">
        <Field
          id="expense-amount"
          label="Amount (₹)"
          inputMode="decimal"
          value={values.amount}
          onChange={set('amount')}
          error={errors.amount}
          hint="Up to 2 decimals, like 450.50"
          autoComplete="off"
        />
        <Field
          id="expense-date"
          label="Date"
          type="date"
          value={values.expenseDate}
          onChange={set('expenseDate')}
          error={errors.expenseDate}
        />
      </div>

      <div className="field-row">
        <div className={`field${errors.paidBy ? ' field--invalid' : ''}`}>
          <label className="field__label" htmlFor="expense-paid-by">
            Paid by
          </label>
          <select
            id="expense-paid-by"
            className="field__input exp-select"
            value={values.paidBy}
            onChange={set('paidBy')}
            aria-invalid={errors.paidBy ? true : undefined}
            aria-describedby={errors.paidBy ? 'expense-paid-by-error' : undefined}
          >
            {!values.paidBy && (
              <option value="" disabled>
                Choose who paid
              </option>
            )}
            {members.map((member) => (
              <option key={member.userId} value={member.userId}>
                {member.label}
              </option>
            ))}
          </select>
          {errors.paidBy && (
            <p className="field__error" id="expense-paid-by-error">
              {errors.paidBy}
            </p>
          )}
        </div>
        <Field
          id="expense-category"
          label="Category"
          optional
          value={values.category}
          onChange={set('category')}
          error={errors.category}
          hint="Like Food, Travel or Rent"
          maxLength={LIMITS.category}
        />
      </div>

      <div className={`field${errors.note ? ' field--invalid' : ''}`}>
        <label className="field__label" htmlFor="expense-note">
          Note<span className="field__optional"> (optional)</span>
        </label>
        <textarea
          id="expense-note"
          className="field__input exp-textarea"
          rows={3}
          value={values.note}
          onChange={set('note')}
          maxLength={LIMITS.note}
          aria-invalid={errors.note ? true : undefined}
          aria-describedby={errors.note ? 'expense-note-error' : 'expense-note-hint'}
        />
        {errors.note ? (
          <p className="field__error" id="expense-note-error">
            {errors.note}
          </p>
        ) : (
          <p className="field__hint" id="expense-note-hint">
            {values.note.length} of {LIMITS.note} characters
          </p>
        )}
      </div>

      <fieldset className="exp-fieldset">
        <legend className="field__label">How to split it</legend>
        <div className="exp-segments">
          {SPLIT_TYPES.map((type) => (
            <label key={type} className="exp-segment">
              <input
                type="radio"
                name="split-type"
                value={type}
                checked={values.splitType === type}
                onChange={() => {
                  setValues((v) => ({ ...v, splitType: type }));
                  setErrors((e) => ({ ...e, split: undefined, shares: undefined }));
                }}
              />
              {SPLIT_LABELS[type]}
            </label>
          ))}
        </div>
      </fieldset>

      <fieldset className="exp-fieldset" aria-describedby={errors.split ? 'expense-split-error' : undefined}>
        <div className="exp-fieldset__top">
          <legend className="field__label">Split between</legend>
          <button type="button" className="exp-link-button" onClick={() => selectAll(!allSelected)}>
            {allSelected ? 'Clear all' : 'Everyone in the group'}
          </button>
        </div>

        <ul className="exp-people">
          {members.map((member) => {
            const checked = values.participants.includes(member.userId);
            const shareError = errors.shares?.[member.userId];
            const inputId = `share-${member.userId}`;
            return (
              <li key={member.userId} className={`exp-person${checked ? ' is-checked' : ''}`}>
                <label className="exp-person__pick">
                  <input type="checkbox" checked={checked} onChange={() => toggle(member.userId)} />
                  <Avatar name={member.name} size="small" />
                  <span>{member.label}</span>
                </label>

                {checked && values.splitType !== 'EQUAL' && (
                  <div className={`exp-person__share${shareError ? ' field--invalid' : ''}`}>
                    <label className="exp-person__share-label" htmlFor={inputId}>
                      {values.splitType === 'EXACT' ? 'Amount (₹)' : 'Percent (%)'}
                    </label>
                    <input
                      id={inputId}
                      className="field__input exp-person__input"
                      inputMode="decimal"
                      autoComplete="off"
                      value={(values.splitType === 'EXACT' ? values.exact : values.percent)[member.userId] ?? ''}
                      onChange={setShare(values.splitType === 'EXACT' ? 'exact' : 'percent', member.userId)}
                      aria-invalid={shareError ? true : undefined}
                      aria-describedby={shareError ? `${inputId}-error` : undefined}
                    />
                    {shareError && (
                      <p className="field__error" id={`${inputId}-error`}>
                        {shareError}
                      </p>
                    )}
                  </div>
                )}
              </li>
            );
          })}
        </ul>

        {errors.split ? (
          <p className="field__error" id="expense-split-error">
            {errors.split}
          </p>
        ) : (
          runningTotal && (
            <p className="field__hint" aria-live="polite">
              {runningTotal}
            </p>
          )
        )}
      </fieldset>

      <div className="exp-actions">
        <button className="button" type="submit" disabled={saving}>
          {saving ? busyLabel : submitLabel}
        </button>
        <Link className="button exp-button-outline" to={cancelTo}>
          Cancel
        </Link>
      </div>
    </form>
  );
}
