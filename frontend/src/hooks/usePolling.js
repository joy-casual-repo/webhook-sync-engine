import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * Calls fetcher now and then every intervalMs, starting the wait after each response so slow
 * requests never pile up. Keeps the last good data when a request fails.
 *
 * fetcher must be stable: a module-level function, or wrapped in useCallback.
 */
export function usePolling(fetcher, intervalMs = 2000) {
  const [state, setState] = useState({ data: null, error: null });
  const latest = useRef(0);

  const refresh = useCallback(async () => {
    const call = ++latest.current;
    // A newer call makes this one stale, so its result is dropped.
    const isCurrent = () => call === latest.current;
    try {
      const data = await fetcher();
      if (isCurrent()) setState({ data, error: null });
    } catch (error) {
      if (isCurrent()) setState((previous) => ({ ...previous, error }));
    }
  }, [fetcher]);

  useEffect(() => {
    let timer;
    let stopped = false;
    const loop = async () => {
      await refresh();
      if (!stopped) timer = setTimeout(loop, intervalMs);
    };
    loop();
    return () => {
      stopped = true;
      latest.current++;
      clearTimeout(timer);
    };
  }, [refresh, intervalMs]);

  return { ...state, refresh };
}
