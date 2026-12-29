import { formatTime } from '../format.js';
import Panel from './Panel.jsx';
import StatusBadge from './StatusBadge.jsx';

export default function DeliveryFeed({ deliveries, onSelect }) {
  return (
    <Panel title="Delivery feed" subtitle="The 50 newest deliveries. Select one for its payload and attempts.">
      <div className="h-96 overflow-auto">
        <table className="w-full">
          <thead>
            <tr>
              <th className="th">Delivery</th>
              <th className="th">Subscriber</th>
              <th className="th">Status</th>
              <th className="th text-right">Attempts</th>
              <th className="th text-right">Received</th>
            </tr>
          </thead>
          <tbody>
            {deliveries?.map((d) => (
              <tr key={d.id} className="cursor-pointer hover:bg-page" onClick={() => onSelect(d.id)}>
                <td className="td">
                  {/* The click bubbles to the row; the button makes it reachable by keyboard. */}
                  <button className="font-medium text-accent tabular-nums hover:underline">#{d.id}</button>
                </td>
                <td className="td">{d.subscription}</td>
                <td className="td"><StatusBadge status={d.status} /></td>
                <td className="td text-right tabular-nums">{d.attemptCount}</td>
                <td className="td text-right text-muted tabular-nums">{formatTime(d.createdAt)}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {deliveries?.length === 0 && (
          <p className="px-4 py-8 text-center text-muted">Nothing yet. Send 50 events to see them here.</p>
        )}
      </div>
    </Panel>
  );
}
