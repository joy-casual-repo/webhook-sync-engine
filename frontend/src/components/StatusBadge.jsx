import { CircleCheck, CircleDashed, CircleX, Clock, LoaderCircle } from 'lucide-react';

const STATUSES = {
  PENDING: { label: 'Pending', icon: CircleDashed, tone: 'text-muted' },
  IN_PROGRESS: { label: 'Sending', icon: LoaderCircle, tone: 'text-accent' },
  RETRY_WAIT: { label: 'Waiting', icon: Clock, tone: 'text-warn' },
  DELIVERED: { label: 'Delivered', icon: CircleCheck, tone: 'text-good' },
  DEAD_LETTER: { label: 'Dead letter', icon: CircleX, tone: 'text-bad' },
};

export default function StatusBadge({ status }) {
  const { label, icon: Icon, tone } = STATUSES[status];
  return (
    <span className={`inline-flex items-center gap-1.5 font-medium ${tone}`}>
      <Icon size={14} aria-hidden />
      {label}
    </span>
  );
}
