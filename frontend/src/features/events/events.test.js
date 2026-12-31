import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { localDateTimeInZoneToUtcIso, utcIsoToLocalDateTimeInZone } from './timeUtils.js';

describe('event time zone conversions', () => {
  it('round-trips Asia/Kolkata wall-clock times accurately', () => {
    const utc = localDateTimeInZoneToUtcIso('2027-01-10T18:00', 'Asia/Kolkata');
    assert.equal(utc, '2027-01-10T12:30:00.000Z');
    assert.equal(utcIsoToLocalDateTimeInZone(utc, 'Asia/Kolkata'), '2027-01-10T18:00');
  });

  it('handles America/New_York DST offset cleanly across spring-forward', () => {
    const est = localDateTimeInZoneToUtcIso('2027-03-13T09:00', 'America/New_York');
    const edt = localDateTimeInZoneToUtcIso('2027-03-14T09:00', 'America/New_York');
    assert.equal(est, '2027-03-13T14:00:00.000Z'); // UTC-5
    assert.equal(edt, '2027-03-14T13:00:00.000Z'); // UTC-4
    assert.equal(utcIsoToLocalDateTimeInZone(est, 'America/New_York'), '2027-03-13T09:00');
    assert.equal(utcIsoToLocalDateTimeInZone(edt, 'America/New_York'), '2027-03-14T09:00');
  });
});
