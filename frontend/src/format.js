const time = new Intl.DateTimeFormat(undefined, {
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
});

/** Accepts an ISO string or epoch milliseconds. */
export const formatTime = (value) => (value == null ? '–' : time.format(new Date(value)));

export function prettyJson(text) {
  // Re-indenting goes through JavaScript numbers, which would alter long decimals,
  // so show the raw text whenever the round trip is not exact.
  try {
    const value = JSON.parse(text);
    return JSON.stringify(value) === text ? JSON.stringify(value, null, 2) : text;
  } catch {
    return text;
  }
}
