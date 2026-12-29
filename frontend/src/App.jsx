import { useCallback, useEffect, useState } from 'react';
import { Radio, TriangleAlert, Webhook } from 'lucide-react';
import { getDeliveries, getDlq, getEndpoints, getMetrics } from './api/client.js';
import ChaosPanel from './components/ChaosPanel.jsx';
import DeliveryDrawer from './components/DeliveryDrawer.jsx';
import DeliveryFeed from './components/DeliveryFeed.jsx';
import DlqTable from './components/DlqTable.jsx';
import StatTiles from './components/StatTiles.jsx';
import ThroughputChart from './components/ThroughputChart.jsx';
import { usePolling } from './hooks/usePolling.js';

export default function App() {
  const metrics = usePolling(getMetrics);
  const endpoints = usePolling(getEndpoints);
  const deliveries = usePolling(getDeliveries);
  const dlq = usePolling(getDlq);
  const [selectedId, setSelectedId] = useState(null);
  const [notice, setNotice] = useState(null);

  // Runs a button's request and reports its message, or its error, in one place.
  const runAction = useCallback(async (action) => {
    try {
      const message = await action();
      if (message) setNotice({ message });
    } catch (error) {
      setNotice({ message: error.message, failed: true });
    }
  }, []);

  useEffect(() => {
    if (!notice) return undefined;
    const timer = setTimeout(() => setNotice(null), 5000);
    return () => clearTimeout(timer);
  }, [notice]);

  const error = [metrics, endpoints, deliveries, dlq].find((source) => source.error)?.error;

  return (
    <div className="mx-auto max-w-screen-2xl space-y-4 p-4 lg:p-6">
      <header className="flex items-center justify-between">
        <h1 className="flex items-center gap-2 text-lg font-semibold">
          <Webhook size={20} aria-hidden />
          Webhook Control Room
        </h1>
        <span className={`inline-flex items-center gap-1.5 ${error ? 'text-bad' : 'text-muted'}`}>
          {error ? <TriangleAlert size={14} aria-hidden /> : <Radio size={14} aria-hidden />}
          {error ? 'Not updating' : 'Live, every 2 s'}
        </span>
      </header>

      {error && (
        <p role="alert" className="rounded-lg border border-bad px-4 py-3 text-bad">
          {error.message}. Check that the backend is running; this page reconnects by itself.
        </p>
      )}

      <main className={`space-y-4 ${error ? 'opacity-60' : ''}`}>
        <StatTiles metrics={metrics.data} />
        <div className="grid gap-4 xl:grid-cols-5">
          <ThroughputChart metrics={metrics.data} className="xl:col-span-3" />
          <ChaosPanel
            endpoints={endpoints.data}
            onChange={endpoints.refresh}
            runAction={runAction}
            className="xl:col-span-2"
          />
        </div>
        <div className="grid gap-4 xl:grid-cols-2">
          <DeliveryFeed deliveries={deliveries.data} onSelect={setSelectedId} />
          <DlqTable dlq={dlq.data} onChange={dlq.refresh} onSelect={setSelectedId} runAction={runAction} />
        </div>
      </main>

      {selectedId !== null && (
        <DeliveryDrawer key={selectedId} id={selectedId} onClose={() => setSelectedId(null)} />
      )}

      <div aria-live="polite" className="pointer-events-none fixed inset-x-0 bottom-6 flex justify-center">
        {notice && (
          <p className={`rounded-md bg-ink px-4 py-2 text-surface shadow-lg ${notice.failed ? 'border-l-4 border-bad' : ''}`}>
            {notice.message}
          </p>
        )}
      </div>
    </div>
  );
}
