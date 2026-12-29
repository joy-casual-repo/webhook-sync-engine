// The tenant created by the backend's demo profile.
const DEMO_TENANT = 'acme';

async function request(path, { method = 'GET', body, headers } = {}) {
  const response = await fetch(path, {
    method,
    headers: { ...(body && { 'Content-Type': 'application/json' }), ...headers },
    body: body && JSON.stringify(body),
  });
  if (!response.ok) {
    // The backend describes errors as ProblemDetail JSON; the dev proxy does not.
    const problem = await response.json().catch(() => null);
    throw new Error(problem?.detail ?? `The backend returned HTTP ${response.status}`);
  }
  return response.json();
}

export const getMetrics = () => request('/api/v1/metrics/live');
export const getDeliveries = () => request('/api/v1/deliveries?limit=50');
export const getDelivery = (id) => request(`/api/v1/deliveries/${id}`);
export const getDlq = () => request('/api/v1/dlq?limit=50');
export const replay = (id) => request(`/api/v1/dlq/${id}/replay`, { method: 'POST' });
export const replayAll = () => request('/api/v1/dlq/replay-batch', { method: 'POST' });
export const setChaos = (config) => request('/mock-receiver/config', { method: 'POST', body: config });

/** Subscriptions that point at the mock receiver, each with its current chaos settings. */
export async function getEndpoints() {
  const [subscriptions, configs] = await Promise.all([
    request('/api/v1/subscriptions'),
    request('/mock-receiver/config'),
  ]);
  const byEndpoint = new Map(configs.map((config) => [config.endpoint, config]));
  return subscriptions
    .filter((s) => s.targetUrl.includes('/mock-receiver/webhook'))
    .map((s) => {
      const endpoint = new URL(s.targetUrl).searchParams.get('endpoint') ?? 'default';
      const chaos = byEndpoint.get(endpoint) ?? { endpoint, failurePercent: 0, statusCode: 500, latencyMs: 0 };
      return { ...s, chaos };
    });
}

/** Sends real events through the public API. Returns how many were accepted. */
export async function sendBurst(count) {
  const burst = crypto.randomUUID();
  const results = await Promise.allSettled(
    Array.from({ length: count }, (_, i) =>
      request('/api/v1/events', {
        method: 'POST',
        headers: { 'X-Tenant-Id': DEMO_TENANT, 'Idempotency-Key': `${burst}-${i}` },
        body: {
          eventType: 'order.created',
          payload: { orderId: `ORD-${burst.slice(0, 4)}-${i + 1}`, amount: 19.5 + i, currency: 'USD' },
        },
      }),
    ),
  );
  const failed = results.find((r) => r.status === 'rejected');
  const accepted = results.filter((r) => r.status === 'fulfilled').length;
  if (accepted === 0) {
    throw failed.reason;
  }
  return accepted;
}
