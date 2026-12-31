import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { useNavigate } from 'react-router';
import { clearToken, rememberDestination } from '../../auth.js';

/** Sends the user to log in when the gateway says the token is no longer accepted. Returns true if it did. */
export function useAuthRedirect() {
  const navigate = useNavigate();
  return useCallback(
    (error) => {
      if (error?.status !== 401) return false;
      clearToken();
      rememberDestination(window.location.pathname + window.location.search);
      navigate('/login', { replace: true });
      return true;
    },
    [navigate],
  );
}

/**
 * Runs load() now and whenever it changes, keeping track of loading and error states.
 * load must be memoised (useCallback). A late answer from an older call is ignored, so switching
 * circles quickly never shows the previous circle's data.
 * Reloading keeps the old data on screen until the new data arrives, so nothing flickers.
 */
export function useLoad(load) {
  const onAuthError = useAuthRedirect();
  const [state, setState] = useState({ data: null, error: null, loading: true });
  const latest = useRef(0);

  const run = useCallback(async () => {
    const call = ++latest.current;
    setState((s) => ({ ...s, error: null, loading: true }));
    try {
      const data = await load();
      if (call === latest.current) setState({ data, error: null, loading: false });
    } catch (error) {
      if (call !== latest.current || onAuthError(error)) return;
      setState({ data: null, error, loading: false });
    }
  }, [load, onAuthError]);

  useEffect(() => {
    run();
  }, [run]);

  return { ...state, reload: run };
}

/**
 * For a button that changes something: tracks "busy" and the error, and logs out on 401.
 * run(fn) resolves to true when fn succeeded.
 */
export function useAction() {
  const onAuthError = useAuthRedirect();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  const run = useCallback(
    async (fn) => {
      setBusy(true);
      setError(null);
      try {
        await fn();
        return true;
      } catch (err) {
        if (!onAuthError(err)) setError(err);
        return false;
      } finally {
        setBusy(false);
      }
    },
    [onAuthError],
  );

  return { busy, error, run, clearError: useCallback(() => setError(null), []) };
}

function onVisibilityChange(callback) {
  document.addEventListener('visibilitychange', callback);
  return () => document.removeEventListener('visibilitychange', callback);
}

const isPageVisible = () => document.visibilityState !== 'hidden';

/** true while this browser tab is the one being looked at. */
export const usePageVisible = () => useSyncExternalStore(onVisibilityChange, isPageVisible);

/** true while the window is at least this wide; follows resizing. */
export function useWideScreen(minWidth = 860) {
  const query = `(min-width: ${minWidth}px)`;
  const [wide, setWide] = useState(() => window.matchMedia(query).matches);
  useEffect(() => {
    const list = window.matchMedia(query);
    const update = () => setWide(list.matches);
    list.addEventListener('change', update);
    return () => list.removeEventListener('change', update);
  }, [query]);
  return wide;
}
