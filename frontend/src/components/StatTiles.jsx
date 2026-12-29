import { SERIES } from '../series.js';

export default function StatTiles({ metrics }) {
  const sum = (key) => metrics?.series.reduce((total, bucket) => total + bucket[key], 0);
  const minutes = metrics && (metrics.bucketSeconds * metrics.series.length) / 60;
  const recent = metrics ? `last ${minutes} min` : '';
  const tiles = [
    { key: 'ingested', value: sum('ingested'), note: recent },
    { key: 'delivered', value: sum('delivered'), note: recent },
    { key: 'retried', label: 'Retrying', value: metrics?.current.retrying, note: 'waiting now' },
    { key: 'deadLettered', label: 'In DLQ', value: metrics?.current.deadLettered, note: 'now' },
  ];
  return (
    <dl className="grid grid-cols-2 gap-4 lg:grid-cols-4">
      {tiles.map(({ key, label, value, note }) => {
        const series = SERIES.find((s) => s.key === key);
        return (
          <div key={key} className="rounded-lg border border-line bg-surface px-4 py-3">
            <dt className="flex items-center gap-2 text-muted">
              <span className="h-0.5 w-3 rounded" style={{ background: series.color }} aria-hidden />
              {label ?? series.label}
            </dt>
            <dd className="mt-1 flex items-baseline gap-2">
              <span className="text-3xl font-semibold">{value?.toLocaleString() ?? '–'}</span>
              <span className="text-xs text-muted">{note}</span>
            </dd>
          </div>
        );
      })}
    </dl>
  );
}
