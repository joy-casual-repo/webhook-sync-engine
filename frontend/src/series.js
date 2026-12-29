/** The four measures, with the same name and colour everywhere they appear. */
export const SERIES = [
  { key: 'ingested', label: 'Ingested', color: 'var(--ingested)' },
  { key: 'delivered', label: 'Delivered', color: 'var(--delivered)' },
  { key: 'retried', label: 'Failed, will retry', color: 'var(--retried)' },
  { key: 'deadLettered', label: 'Sent to DLQ', color: 'var(--dead)' },
];
