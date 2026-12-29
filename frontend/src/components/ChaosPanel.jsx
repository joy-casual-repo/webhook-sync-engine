import { useState } from 'react';
import { HeartPulse, Zap } from 'lucide-react';
import { sendBurst, setChaos } from '../api/client.js';
import CircuitBadge from './CircuitBadge.jsx';
import Panel from './Panel.jsx';

const BURST_SIZE = 50;

const STATUS_CODES = [
  { value: 500, label: '500 · retried' },
  { value: 429, label: '429 · retried' },
  { value: 404, label: '404 · to DLQ' },
];

const LATENCIES = [
  { value: 0, label: 'None' },
  { value: 500, label: '0.5 s' },
  { value: 2000, label: '2 s' },
  { value: 6000, label: '6 s · times out' },
];

export default function ChaosPanel({ endpoints, onChange, runAction, className }) {
  const [sending, setSending] = useState(false);

  const update = (chaos) =>
    runAction(async () => {
      await setChaos(chaos);
      await onChange();
    });

  const healAll = () =>
    runAction(async () => {
      await Promise.all(
        endpoints.map(({ chaos }) => setChaos({ ...chaos, failurePercent: 0, latencyMs: 0 })),
      );
      await onChange();
      return 'All endpoints are healthy again';
    });

  const burst = async () => {
    setSending(true);
    await runAction(async () => {
      const accepted = await sendBurst(BURST_SIZE);
      return `${accepted} of ${BURST_SIZE} events accepted`;
    });
    setSending(false);
  };

  return (
    <Panel
      title="Chaos control"
      subtitle="Break the mock subscribers and watch the engine cope"
      className={className}
      actions={
        <div className="flex gap-2">
          <button className="btn" onClick={healAll} disabled={!endpoints?.length}>
            <HeartPulse size={14} aria-hidden />
            Heal all
          </button>
          <button
            className="btn border-transparent bg-ink text-surface hover:bg-ink hover:opacity-85"
            onClick={burst}
            disabled={sending}
          >
            <Zap size={14} aria-hidden />
            {sending ? 'Sending…' : `Send ${BURST_SIZE} events`}
          </button>
        </div>
      }
    >
      {endpoints?.length === 0 && (
        <p className="px-4 pb-4 text-muted">
          No subscription uses the mock receiver. Start the backend with the demo profile.
        </p>
      )}
      <ul>
        {endpoints?.map((endpoint) => (
          <EndpointControls key={endpoint.id} endpoint={endpoint} onUpdate={update} />
        ))}
      </ul>
    </Panel>
  );
}

function EndpointControls({ endpoint, onUpdate }) {
  const { name, eventType, circuit, chaos } = endpoint;
  // Slider position while dragging; null means "show the saved value".
  const [draft, setDraft] = useState(null);
  const percent = draft ?? chaos.failurePercent;

  const broken = chaos.failurePercent > 0 || chaos.latencyMs > 0;

  const commit = async () => {
    if (draft === null) return;
    if (draft !== chaos.failurePercent) await onUpdate({ ...chaos, failurePercent: draft });
    setDraft(null);
  };

  return (
    <li className="border-t border-line px-4 py-3">
      <div className="mb-2 flex items-center justify-between gap-2">
        <div>
          <span className="font-medium">{name}</span>{' '}
          <span className="text-xs text-muted">{eventType}</span>
        </div>
        <div className="flex items-center gap-3">
          <CircuitBadge circuit={circuit} />
          <button
            className="btn w-14 justify-center px-2 py-0.5 text-xs"
            aria-label={`${broken ? 'Heal' : 'Break'} ${name}`}
            onClick={() =>
              onUpdate({ ...chaos, failurePercent: broken ? 0 : 100, latencyMs: broken ? 0 : chaos.latencyMs })
            }
          >
            {broken ? 'Heal' : 'Break'}
          </button>
        </div>
      </div>
      <div className="grid grid-cols-2 items-end gap-3 text-xs text-muted sm:grid-cols-[1fr_auto_auto]">
        <label className="col-span-2 min-w-0 sm:col-span-1">
          <span className="flex justify-between">
            Failure rate <span className="text-ink tabular-nums">{percent}%</span>
          </span>
          <input
            type="range"
            min="0"
            max="100"
            step="10"
            className="h-7 w-full accent-accent"
            aria-label={`${name} failure rate`}
            value={percent}
            onChange={(e) => setDraft(Number(e.target.value))}
            onPointerUp={commit}
            onKeyUp={commit}
            onBlur={commit}
          />
        </label>
        <Select
          label="Fails with"
          name={name}
          options={STATUS_CODES}
          value={chaos.statusCode}
          onChange={(statusCode) => onUpdate({ ...chaos, statusCode })}
        />
        <Select
          label="Latency"
          name={name}
          options={LATENCIES}
          value={chaos.latencyMs}
          onChange={(latencyMs) => onUpdate({ ...chaos, latencyMs })}
        />
      </div>
    </li>
  );
}

function Select({ label, name, options, value, onChange }) {
  // Settings made with curl may not be in the list; show them rather than a blank box.
  const known = options.some((o) => o.value === value);
  return (
    <label>
      <span className="block">{label}</span>
      <select
        className="h-7 w-full rounded-md sm:w-28 border border-line bg-surface px-1.5 text-ink"
        aria-label={`${name} ${label.toLowerCase()}`}
        value={value}
        onChange={(e) => onChange(Number(e.target.value))}
      >
        {!known && <option value={value}>{value}</option>}
        {options.map((o) => (
          <option key={o.value} value={o.value}>{o.label}</option>
        ))}
      </select>
    </label>
  );
}
