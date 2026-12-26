// Phone numbers are saved in one form: "+", country code and number, with nothing in between
// (+919876543210). Then the same number typed two ways still counts as one number.

const COMPLETE = /^\+[1-9]\d{7,14}$/;
const INDIAN_MOBILE = /^(?:\+?91|0)?([6-9]\d{9})$/;

/**
 * What someone typed, in the saved form, or null when it isn't a full phone number.
 * A number without a country code is Indian: "98765 43210" becomes "+919876543210".
 * Numbers from elsewhere still work when typed with + and their country code.
 */
export function toPhoneNumber(typed) {
  const clean = typed.replace(/[\s\-().]/g, '');
  const indian = clean.match(INDIAN_MOBILE);
  if (indian) return `+91${indian[1]}`;
  return COMPLETE.test(clean) && !clean.startsWith('+91') ? clean : null;
}

export const PHONE_ERROR = 'Enter a 10-digit mobile number, like 98765 43210.';
