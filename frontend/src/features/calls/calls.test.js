import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  applyLiveCallEvent,
  computeCallAvailableAt,
  indexActiveCallsByEvent,
  isCallStartUnlocked,
  resolveEventCallAction,
} from './activeCalls.js';
import {
  filterCalls,
  formatDuration,
  formatEndedReason,
  partitionCalls,
} from './historyUtils.js';

describe('activeCalls helpers', () => {
  it('indexes active calls by lowercase eventId and ignores ended ones', () => {
    const map = indexActiveCallsByEvent([
      { callId: 'c-1', eventId: 'E-1', status: 'ACTIVE' },
      { callId: 'c-2', eventId: 'E-2', status: 'ENDED' },
    ]);
    assert.deepEqual(Object.keys(map), ['e-1']);
    assert.equal(map['e-1'].callId, 'c-1');
  });

  it('adds on CALL_STARTED and removes on CALL_ENDED (by eventId or callId)', () => {
    const started = applyLiveCallEvent({}, {
      type: 'CALL_STARTED',
      payload: { callId: 'C-10', eventId: 'E-10', groupId: 'G-1', eventTitle: 'Match' },
    });
    assert.equal(started['e-10'].callId, 'C-10');
    assert.equal(started['e-10'].status, 'ACTIVE');

    const endedByCallId = applyLiveCallEvent(started, {
      type: 'CALL_ENDED',
      payload: { callId: 'c-10', groupId: 'G-1' },
    });
    assert.deepEqual(endedByCallId, {});

    const endedByEventId = applyLiveCallEvent(started, {
      type: 'CALL_ENDED',
      payload: { eventId: 'e-10', groupId: 'G-1' },
    });
    assert.deepEqual(endedByEventId, {});
  });

  it('shows Join to YES users and creator while active, Start call only to creator when idle', () => {
    const active = { callId: 'c-1', eventId: 'e-1', status: 'ACTIVE' };

    // Active call: YES user sees Join; creator sees Join; NO/MAYBE/unvoted see nothing.
    assert.deepEqual(
      resolveEventCallAction({ eventId: 'e-1', myVote: 'YES', isCreator: false, activeCall: active }),
      { mode: 'join', callId: 'c-1', label: 'Join' },
    );
    assert.deepEqual(
      resolveEventCallAction({ eventId: 'e-1', myVote: null, isCreator: true, activeCall: active }),
      { mode: 'join', callId: 'c-1', label: 'Join' },
    );
    assert.equal(
      resolveEventCallAction({ eventId: 'e-1', myVote: 'NO', isCreator: false, activeCall: active }),
      null,
    );
    assert.equal(
      resolveEventCallAction({ eventId: 'e-1', myVote: 'MAYBE', isCreator: false, activeCall: active }),
      null,
    );

    // No active call: only creator sees Start call once reminder time is reached.
    const startIso = '2027-01-10T15:00:00Z';
    const beforeReminder = Date.parse('2027-01-10T13:59:59Z');
    const atReminder = Date.parse('2027-01-10T14:00:00Z');
    const at15mReminder = Date.parse('2027-01-10T14:45:00Z');
    // Multiple offsets [60, 15] unlock at the nearest reminder (15m before), NOT 60m/24h early.
    assert.equal(computeCallAvailableAt(startIso, [60, 15]), at15mReminder);
    assert.equal(computeCallAvailableAt(startIso, []), Date.parse(startIso));
    // Unloaded offsets (null) stay hidden safely.
    assert.equal(computeCallAvailableAt(startIso, null), null);
    assert.equal(
      resolveEventCallAction({
        eventId: 'e-1',
        myVote: 'YES',
        isCreator: true,
        activeCall: null,
        startDateTime: startIso,
        reminderOffsetsMinutes: null,
        nowMs: atReminder,
      }),
      null,
    );
    assert.equal(isCallStartUnlocked({ startDateTime: startIso, reminderOffsetsMinutes: [60], nowMs: beforeReminder }), false);
    assert.equal(isCallStartUnlocked({ startDateTime: startIso, reminderOffsetsMinutes: [60], nowMs: atReminder }), true);

    assert.deepEqual(
      resolveEventCallAction({
        eventId: 'e-1',
        myVote: 'YES',
        isCreator: true,
        activeCall: null,
        startDateTime: startIso,
        reminderOffsetsMinutes: [60],
        nowMs: beforeReminder,
      }),
      { mode: 'locked', opensAt: atReminder },
    );
    assert.deepEqual(
      resolveEventCallAction({
        eventId: 'e-1',
        myVote: 'YES',
        isCreator: true,
        activeCall: null,
        startDateTime: startIso,
        reminderOffsetsMinutes: [60],
        nowMs: atReminder,
      }),
      { mode: 'start', eventId: 'e-1', label: 'Start call' },
    );
    // Live EVENT_REMINDER signal unlocks Start call immediately.
    assert.deepEqual(
      resolveEventCallAction({
        eventId: 'e-1',
        myVote: 'YES',
        isCreator: true,
        activeCall: null,
        startDateTime: startIso,
        reminderOffsetsMinutes: [60],
        reminderReached: true,
        nowMs: beforeReminder,
      }),
      { mode: 'start', eventId: 'e-1', label: 'Start call' },
    );
    assert.equal(
      resolveEventCallAction({
        eventId: 'e-1',
        myVote: 'YES',
        isCreator: false,
        activeCall: null,
        startDateTime: startIso,
        reminderOffsetsMinutes: [60],
        nowMs: atReminder,
      }),
      null,
    );

    // Cancelled/completed events never show a call action.
    assert.equal(
      resolveEventCallAction({ eventId: 'e-1', myVote: 'YES', isCreator: true, activeCall: active, isCancelled: true }),
      null,
    );
  });
});

describe('call history helpers', () => {
  it('partitions ongoing and recent without duplicates and promotes active calls', () => {
    const history = [
      { callId: 'c-1', eventTitle: 'Old match', status: 'ENDED', startedAt: '2026-12-01T10:00:00Z' },
      { callId: 'c-2', eventTitle: 'Live match', status: 'ACTIVE', startedAt: '2026-12-02T10:00:00Z', joinedCount: 1 },
    ];
    const active = [
      { callId: 'c-2', eventId: 'e-2', groupId: 'g-1', eventTitle: 'Live match', status: 'ACTIVE', joinedCount: 3, startedAt: '2026-12-02T10:00:00Z' },
      { callId: 'c-3', eventId: 'e-3', groupId: 'g-1', eventTitle: 'Joined late', status: 'ACTIVE', joinedCount: 2, startedAt: '2026-12-02T11:00:00Z' },
    ];

    const { ongoing, recent } = partitionCalls(history, active);
    assert.deepEqual(ongoing.map((c) => c.callId), ['c-3', 'c-2']);
    assert.equal(ongoing.find((c) => c.callId === 'c-2').joinedCount, 3);
    assert.deepEqual(recent.map((c) => c.callId), ['c-1']);
  });

  it('filters calls by event title, group name, or host name', () => {
    const groupNames = new Map([['g-1', 'Cricket Tournament']]);
    const calls = [
      { callId: '1', groupId: 'g-1', eventTitle: 'Semi Final', hostName: 'Ajay' },
      { callId: '2', groupId: 'g-2', eventTitle: 'Movie Night', hostName: 'Revathi' },
    ];
    assert.deepEqual(filterCalls(calls, 'tournament', groupNames).map((c) => c.callId), ['1']);
    assert.deepEqual(filterCalls(calls, 'revathi', groupNames).map((c) => c.callId), ['2']);
    assert.deepEqual(filterCalls(calls, 'semi', groupNames).map((c) => c.callId), ['1']);
  });

  it('formats durations and ended reasons', () => {
    assert.equal(formatDuration(45), '45s');
    assert.equal(formatDuration(125), '2m 5s');
    assert.equal(formatDuration(3900), '1h 05m');
    assert.equal(formatDuration(null), '');
    assert.equal(formatEndedReason('HOST_ENDED'), 'Ended by host');
    assert.equal(formatEndedReason('ALL_LEFT'), 'Everyone left');
  });
});
