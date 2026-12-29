import { useState } from 'react';
import { ChartLine, Table2 } from 'lucide-react';
import { CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { formatTime } from '../format.js';
import { SERIES } from '../series.js';
import Panel from './Panel.jsx';

const AXIS = { fill: 'var(--muted)', fontSize: 12 };
const toTime = (epochSecond) => formatTime(epochSecond * 1000);

export default function ThroughputChart({ metrics, className }) {
  const [asTable, setAsTable] = useState(false);
  const Icon = asTable ? ChartLine : Table2;
  const bucket = metrics?.bucketSeconds ?? 2;

  return (
    <Panel
      title="Throughput"
      subtitle={`Deliveries per ${bucket} seconds. An event counts once per subscriber.`}
      className={className}
      actions={
        <button className="btn" onClick={() => setAsTable(!asTable)}>
          <Icon size={14} aria-hidden />
          {asTable ? 'Show chart' : 'Show table'}
        </button>
      }
    >
      <div className="relative min-h-80 flex-1">
        <div className="absolute inset-x-2 top-0 bottom-3">
          {metrics && (asTable ? <SeriesTable series={metrics.series} /> : <SeriesChart series={metrics.series} />)}
        </div>
      </div>
    </Panel>
  );
}

function SeriesChart({ series }) {
  return (
    <ResponsiveContainer width="100%" height="100%">
      <LineChart data={series} margin={{ top: 8, right: 16, bottom: 0, left: -8 }}>
        <CartesianGrid vertical={false} stroke="var(--line)" />
        <XAxis
          dataKey="epochSecond"
          tickFormatter={toTime}
          tick={AXIS}
          tickLine={false}
          axisLine={{ stroke: 'var(--axis)' }}
          minTickGap={48}
        />
        <YAxis allowDecimals={false} tick={AXIS} tickLine={false} axisLine={false} />
        <Tooltip content={<SeriesTooltip />} cursor={{ stroke: 'var(--axis)' }} isAnimationActive={false} />
        <Legend
          iconType="plainline"
          itemSorter={null}
          formatter={(label) => <span className="text-xs text-muted">{label}</span>}
        />
        {SERIES.map(({ key, label, color }) => (
          <Line
            key={key}
            dataKey={key}
            name={label}
            type="linear"
            stroke={color}
            strokeWidth={2}
            dot={false}
            activeDot={{ r: 4, stroke: 'var(--surface)', strokeWidth: 2 }}
            isAnimationActive={false}
          />
        ))}
      </LineChart>
    </ResponsiveContainer>
  );
}

function SeriesTooltip({ active, payload, label }) {
  if (!active || !payload?.length) return null;
  return (
    <div className="rounded-md border border-line bg-surface px-3 py-2 text-xs shadow-md">
      <p className="mb-1 text-muted">{toTime(label)}</p>
      {payload.map((item) => (
        <p key={item.dataKey} className="flex items-center gap-2">
          <span className="h-0.5 w-3 rounded" style={{ background: item.color }} aria-hidden />
          <span className="min-w-6 text-right font-semibold tabular-nums">{item.value}</span>
          <span className="text-muted">{item.name}</span>
        </p>
      ))}
    </div>
  );
}

function SeriesTable({ series }) {
  return (
    <div className="h-full overflow-auto" tabIndex={0} role="region" aria-label="Throughput table">
      <table className="w-full tabular-nums">
        <thead>
          <tr>
            <th className="th">Time</th>
            {SERIES.map((s) => (
              <th key={s.key} className="th text-right">{s.label}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {series.toReversed().map((row) => (
            <tr key={row.epochSecond}>
              <td className="td text-muted">{toTime(row.epochSecond)}</td>
              {SERIES.map((s) => (
                <td key={s.key} className="td text-right">{row[s.key]}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
