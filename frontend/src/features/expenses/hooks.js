import { useCallback, useEffect, useRef, useState } from 'react';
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
 * load must be memoised (useCallback). A late answer from an older call is ignored.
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

  return { ...state, reload: run, setData: (data) => setState((s) => ({ ...s, data })) };
}
