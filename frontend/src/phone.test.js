import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { COUNTRIES, countryOf, DEFAULT_COUNTRY, toPhoneNumberIn } from './phone.js';

describe('phone numbers with a country picker', () => {
  it('starts on India and lists each country once, with a name and a valid code', () => {
    assert.deepEqual(countryOf(DEFAULT_COUNTRY), { iso: 'IN', name: 'India', code: '+91' });
    assert.equal(new Set(COUNTRIES.map((c) => c.iso)).size, COUNTRIES.length);
    for (const { iso, name, code } of COUNTRIES) {
      assert.notEqual(name, iso);
      assert.match(code, /^\+[1-9]\d{0,2}$/);
    }
  });

  it('puts the picked country code in front', () => {
    assert.equal(toPhoneNumberIn('IN', '98765 43210'), '+919876543210');
    assert.equal(toPhoneNumberIn('IN', '098765-43210'), '+919876543210');
    assert.equal(toPhoneNumberIn('GB', '07911 123456'), '+447911123456');
    assert.equal(toPhoneNumberIn('US', '(415) 555-0132'), '+14155550132');
    assert.equal(toPhoneNumberIn('IT', '06 6982 1234'), '+390669821234');
  });

  it('keeps a number pasted with its own country code', () => {
    assert.equal(toPhoneNumberIn('IN', '+44 7911 123456'), '+447911123456');
    assert.equal(toPhoneNumberIn('GB', '+91 98765 43210'), '+919876543210');
  });

  it('refuses incomplete numbers', () => {
    for (const [iso, typed] of [['IN', ''], ['IN', '98765'], ['US', '555 0132'], ['GB', '12'], ['GB', 'hello']]) {
      assert.equal(toPhoneNumberIn(iso, typed), null);
    }
  });
});
