import { useCallback, useEffect, useRef } from 'react';
import { X } from 'lucide-react';
import { getDelivery } from '../api/client.js';
import { formatTime, prettyJson } from '../format.js';
import { usePolling } from '../hooks/usePolling.js';
import StatusBadge from './StatusBadge.jsx';

const OUTCOMES = {
  SUCCESS: { label: 'Delivered', tone: 'text-good' },
  RETRYABLE_FAILURE: { label: 'Failed, can retry', tone: 'text-warn' },
  PERMANENT_FAILURE: { label: 'Rejected, no retry', tone: 'text-bad' },
  LEASE_EXPIRED: { label: 'Worker lost', tone: 'text-warn' },
};

/** Render with key={id}, so that each delivery starts with a clean state. */
export default function DeliveryDrawer({ id, onClose }) {
  const dialog = useRef(null);
  const { data, error } = usePolling(useCallback(() => getDelivery(id), [id]));

  // A native modal dialog brings the focus trap, Escape and inert background with it.
  useEffect(() => {
    dialog.current.showModal();
  }, []);

  return (
    <dialog
      ref={dialog}
      onClose={onClose}
      onClick={(e) => e.target === dialog.current && dialog.current.close()}
      aria-labelledby="drawer-title"
      className="mt-0 mr-0 mb-0 ml-auto h-dvh max-h-none w-full max-w-lg border-l border-line bg-surface text-ink backdrop:bg-black/40"
    >
      <div className="flex min-h-full flex-col gap-5 p-5">
        <header className="flex items-start justify-between">
          <div>
            <h2 id="drawer-title" className="text-lg font-semibold">Delivery #{id}</h2>
            {data && <StatusBadge status={data.delivery.status} />}
          </div>
          <button className="btn px-2" onClick={() => dialog.current.close()} aria-label="Close">
            <X size={16} aria-hidden />
          </button>
        </header>
        {error && <p className="text-bad">{error.message}</p>}
        {data && <Details {...data} />}
      </div>
    </dialog>
  );
}

function Details({ delivery, payload, attempts }) {
  return (
    <>
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1">
        <Field label="Subscriber">{delivery.subscription}</Field>
        <Field label="Event type">{delivery.eventType}</Field>
        <Field label="X-Event-Id"><span className="font-mono text-xs break-all">{delivery.eventId}</span></Field>
        <Field label="Received">{formatTime(delivery.createdAt)}</Field>
        {delivery.nextAttemptAt && <Field label="Next try">{formatTime(delivery.nextAttemptAt)}</Field>}
        {delivery.replayCount > 0 && <Field label="Replays">{delivery.replayCount}</Field>}
      </dl>

      <section>
        <h3 className="mb-2 font-semibold">Payload</h3>
        <pre className="max-h-64 overflow-auto rounded-md border border-line bg-page p-3 text-xs">
          {prettyJson(payload)}
        </pre>
      </section>

      <section>
        <h3 className="mb-2 font-semibold">Attempts</h3>
        {attempts.length === 0 && (
          <p className="text-muted">
            {delivery.status === 'RETRY_WAIT'
              ? 'Not sent yet: held back by an open circuit or the rate limit.'
              : 'Not sent yet.'}
          </p>
        )}
        <ol>
          {attempts.map((a) => (
            <li key={`${a.replayNumber}-${a.attemptNumber}`} className="border-t border-line py-2">
              <div className="flex justify-between gap-3">
                <span className={`font-medium ${OUTCOMES[a.outcome].tone}`}>
                  {OUTCOMES[a.outcome].label}
                  {a.statusCode && ` · ${a.statusCode}`}
                </span>
                <span className="text-muted tabular-nums">
                  {a.durationMs != null && `${a.durationMs} ms · `}
                  {formatTime(a.attemptedAt)}
                </span>
              </div>
              <p className="text-xs text-muted">
                {a.replayNumber > 0 && `Replay ${a.replayNumber}, `}attempt {a.attemptNumber}
                {!a.statusCode && a.error && ` · ${a.error}`}
              </p>
              {a.responseSnippet && (
                <pre className="mt-1 overflow-x-auto text-xs text-muted">{a.responseSnippet}</pre>
              )}
            </li>
          ))}
        </ol>
      </section>
    </>
  );
}

function Field({ label, children }) {
  return (
    <>
      <dt className="text-muted">{label}</dt>
      <dd>{children}</dd>
    </>
  );
}
