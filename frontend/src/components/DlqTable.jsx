import { useState } from 'react';
import { RotateCcw } from 'lucide-react';
import { replay, replayAll } from '../api/client.js';
import { formatTime } from '../format.js';
import Panel from './Panel.jsx';

export default function DlqTable({ dlq, onChange, onSelect, runAction }) {
  const [busy, setBusy] = useState(false);

  const run = async (action) => {
    setBusy(true);
    await runAction(async () => {
      const message = await action();
      await onChange();
      return message;
    });
    setBusy(false);
  };

  const replayOne = (id) =>
    run(async () => {
      await replay(id);
      return `Delivery #${id} is back in the queue`;
    });

  const replayEverything = () =>
    run(async () => {
      const { replayed, remaining } = await replayAll();
      return `${replayed} deliveries are back in the queue${remaining > 0 ? `, ${remaining} still in the DLQ` : ''}`;
    });

  const total = dlq?.total ?? 0;
  return (
    <Panel
      title="Dead-letter queue"
      subtitle={total > 50 ? `Newest 50 of ${total.toLocaleString()}` : 'Deliveries that gave up'}
      actions={
        <button className="btn" onClick={replayEverything} disabled={busy || total === 0}>
          <RotateCcw size={14} aria-hidden />
          Replay all{total > 0 && ` (${total.toLocaleString()})`}
        </button>
      }
    >
      <div className="h-96 overflow-auto">
        <table className="w-full">
          <thead>
            <tr>
              <th className="th">Delivery</th>
              <th className="th">Subscriber</th>
              <th className="th">Reason</th>
              <th className="th text-right">Gave up</th>
              <th className="th"><span className="sr-only">Actions</span></th>
            </tr>
          </thead>
          <tbody>
            {dlq?.items.map((d) => (
              <tr key={d.id}>
                <td className="td">
                  <button
                    className="font-medium text-accent tabular-nums hover:underline"
                    onClick={() => onSelect(d.id)}
                  >
                    #{d.id}
                  </button>
                </td>
                <td className="td">{d.subscription}</td>
                <td className="td max-w-48 truncate" title={d.lastError}>{d.lastError}</td>
                <td className="td text-right text-muted tabular-nums">{formatTime(d.completedAt)}</td>
                <td className="td text-right">
                  <button
                    className="btn px-2 py-0.5 text-xs"
                    aria-label={`Replay delivery ${d.id}`}
                    onClick={() => replayOne(d.id)}
                    disabled={busy}
                  >
                    Replay
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {dlq?.items.length === 0 && (
          <p className="px-4 py-8 text-center text-muted">Empty. Every delivery succeeded or is still being tried.</p>
        )}
      </div>
    </Panel>
  );
}
