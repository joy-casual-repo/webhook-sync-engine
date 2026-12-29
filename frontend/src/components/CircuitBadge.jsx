import { ShieldAlert, ShieldCheck, ShieldX } from 'lucide-react';

const STATES = {
  CLOSED: { label: 'Closed', icon: ShieldCheck, tone: 'text-good', hint: 'Healthy: deliveries flow normally' },
  OPEN: { label: 'Open', icon: ShieldX, tone: 'text-bad', hint: 'Failing: deliveries wait and use no attempts' },
  HALF_OPEN: { label: 'Half-open', icon: ShieldAlert, tone: 'text-warn', hint: 'Testing with a few deliveries' },
};

export default function CircuitBadge({ circuit }) {
  const { label, icon: Icon, tone, hint } = STATES[circuit.state];
  const seconds = Math.ceil(circuit.reopensInMs / 1000);
  return (
    <span title={hint} className={`inline-flex items-center gap-1 text-xs font-medium ${tone}`}>
      <Icon size={14} aria-hidden />
      <span className="sr-only">Circuit </span>
      {label}
      {circuit.state === 'OPEN' && seconds > 0 && <span className="tabular-nums">· {seconds}s</span>}
    </span>
  );
}
