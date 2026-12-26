import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLoad } from '../groups/hooks.js';
import { getPins } from './api.js';

const EXPIRY_MARGIN_MS = 50;

// Pins have no live events, so they're loaded on opening, on returning to the tab and on reload()
export function useGroupPins(groupId, token) {
  const load = useCallback(() => getPins(token, groupId), [token, groupId]);
  const { data, loading, error, reload } = useLoad(load);
  const [now, setNow] = useState(Date.now);

  useEffect(() => {
    const onVisibilityChange = () => {
      if (document.visibilityState === 'visible') reload();
    };
    document.addEventListener('visibilitychange', onVisibilityChange);
    return () => document.removeEventListener('visibilitychange', onVisibilityChange);
  }, [reload]);

  const pins = useMemo(() => (data ?? []).filter((p) => Date.parse(p.expiresAt) > now), [data, now]);

  // Drop each pin at its expiresAt without waiting for the next reload
  useEffect(() => {
    if (pins.length === 0) return undefined;
    const next = Math.min(...pins.map((p) => Date.parse(p.expiresAt)));
    const timer = setTimeout(() => setNow(Date.now()), Math.max(0, next - Date.now()) + EXPIRY_MARGIN_MS);
    return () => clearTimeout(timer);
  }, [pins]);

  return { pins, loading, error, reload };
}
