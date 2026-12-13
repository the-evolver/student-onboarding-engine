import { useState } from 'react';
import { Clock, Zap } from 'lucide-react';
import { api, errorText, notifyChanged } from '../api';
import { Badge, useLoad } from './ui';

/** Demo clock (IST) with quick time travel. Every advance processes due work in time order. */
export function ClockBar() {
  const { data, reload } = useLoad(() => api.get('/api/admin/demo/state'), [], 5000);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<string>();
  if (!data?.demo) return null;

  const advance = async (body: object) => {
    setBusy(true);
    try {
      const r = await api.post('/api/admin/demo/clock/advance', body);
      const p = r.processed;
      setMsg(`Processed ${p.jobs} jobs · ${p.notifications} sends · ${p.receipts} receipts`);
      reload(); notifyChanged();
    } catch (e) { setMsg(errorText(e)); } finally { setBusy(false); }
  };
  const [d, t] = String(data.nowIst).split('T');
  const day = new Date(d + 'T00:00:00Z').toLocaleDateString('en-GB', { timeZone: 'UTC', weekday: 'short', day: 'numeric', month: 'short' });
  const nextEight = () => {
    const date = new Date(d + 'T00:00:00Z');
    if (t >= '08:00') date.setUTCDate(date.getUTCDate() + 1);
    return date.toISOString().slice(0, 10) + 'T08:00';
  };
  return (
    <div className="clockbar">
      <span className="clock-chip"><Clock size={16} />{day} · {t.slice(0, 5)}<span className="tz">IST</span></span>
      {data.withinSendWindow ? <Badge tone="success" dot>Send window open</Badge> : <Badge tone="warning" dot>Quiet hours</Badge>}
      <span className="sim-tag">Simulated clock</span>
      <span className="spacer" />
      {msg && <span className="clock-msg">{msg}</span>}
      <div className="btn-group">
        <button className="ghost small" disabled={busy} onClick={() => advance({ minutes: 60 })}>+1h</button>
        <button className="ghost small" disabled={busy} onClick={() => advance({ minutes: 240 })}>+4h</button>
        <button className="ghost small" disabled={busy} onClick={() => advance({ minutes: 1440 })}>+1d</button>
        <button className="ghost small" disabled={busy} onClick={() => advance({ to: nextEight() })}>Next 08:00</button>
      </div>
      <button className="small" disabled={busy} onClick={async () => { await api.post('/api/admin/demo/run-due'); notifyChanged(); }}><Zap size={14} />Run due</button>
    </div>
  );
}
