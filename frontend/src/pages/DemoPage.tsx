import { useState } from 'react';
import { CircleCheck, CircleX, ExternalLink, FastForward, Play, RotateCcw, Square, Trash2, Zap } from 'lucide-react';
import { api, errorText, notifyChanged } from '../api';
import { istInputValue, pretty } from '../fmt';
import { Badge, Empty, Loading, PageHeader, Section, StageBadge, useLoad } from '../components/ui';

type Entry = { ok: boolean; label: string; detail: string; at: string };

/** Demo-only controls. Everything here is synthetic and runs against the mock provider. */
export function DemoPage() {
  const { data, reload } = useLoad(() => api.get('/api/admin/demo/state'), []);
  const { data: cros } = useLoad(() => api.get('/api/admin/cros'), [], 0);
  const [log, setLog] = useState<Entry[]>([]);
  const [code, setCode] = useState('STU-1001');
  const [eventId, setEventId] = useState('');
  const [lastEvent, setLastEvent] = useState<string>();
  const [payStatus, setPayStatus] = useState('SUCCEEDED');
  const [minutes, setMinutes] = useState(60);
  const [to, setTo] = useState('');
  const [step, setStep] = useState(true);
  const [rule, setRule] = useState({ destination: '+919900000101', channel: 'WHATSAPP', mode: 'TRANSIENT', count: 2 });
  const [prospect, setProspect] = useState({ name: '', loginId: '', parentName: '', parentPhone: '+9199000002', parentEmail: '', croId: '' });

  const run = async (label: string, fn: () => Promise<any>) => {
    const at = new Date().toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    try { const r = await fn(); setLog((l) => [{ ok: true, label, detail: JSON.stringify(r), at }, ...l].slice(0, 20)); reload(); notifyChanged(); }
    catch (e) { setLog((l) => [{ ok: false, label, detail: errorText(e), at }, ...l].slice(0, 20)); }
  };
  if (!data) return <Loading />;

  return (
    <>
      <PageHeader title="Demo tools"
        badges={<><Badge tone="violet">Synthetic data</Badge><Badge tone="info">Mock providers</Badge><Badge tone="warning">Simulated clock</Badge></>}
        description="Drive the whole onboarding flow on demand: move time, simulate payments, inject provider failures and add prospects." />

      <div className="grid-2" style={{ marginBottom: 20 }}>
        <Section title="Simulated clock" description={<>Now <b style={{ color: 'var(--text)' }}>{String(data.nowIst).replace('T', ' ').slice(0, 16)} IST</b> · background worker {data.workerEnabled ? 'running' : 'stopped'}</>}>
          <div className="form">
            <div className="row wrap">
              <input className="sm" type="number" value={minutes} onChange={(e) => setMinutes(+e.target.value)} aria-label="Minutes" />
              <span className="muted small">minutes</span>
              <button onClick={() => run('advance', () => api.post('/api/admin/demo/clock/advance', { minutes, step }))}><FastForward size={15} />Advance by</button>
            </div>
            <div className="row wrap">
              <input type="datetime-local" style={{ width: 230 }} value={to || istInputValue(data.now)} onChange={(e) => setTo(e.target.value)} aria-label="Target time (IST)" />
              <span className="muted small">IST</span>
              <button className="ghost" onClick={() => run('advance to', () => api.post('/api/admin/demo/clock/advance', { to: (to || istInputValue(data.now)), step }))}>Advance to</button>
            </div>
            <label className="check"><input type="checkbox" checked={step} onChange={(e) => setStep(e.target.checked)} />Step through due events in order (off = one jump: at most one overdue round per student)</label>
            <div className="row wrap">
              <button className="ghost" onClick={() => run('run due', () => api.post('/api/admin/demo/run-due'))}><Zap size={15} />Run due work now</button>
              <button className="ghost" onClick={() => run('worker', () => api.post('/api/admin/demo/worker', { enabled: !data.workerEnabled }))}>
                {data.workerEnabled ? <><Square size={14} />Stop background worker</> : <><Play size={14} />Start background worker</>}</button>
            </div>
          </div>
        </Section>

        <Section title="Simulate payment webhook" description="Sends an HMAC-signed event through the real webhook handler.">
          <div className="form">
            <label>Student<select value={code} onChange={(e) => setCode(e.target.value)}>{data.students.map((s: any) => <option key={s.id} value={s.enrollmentCode}>{s.enrollmentCode} · {s.name} ({s.stage.replace(/_/g, ' ').toLowerCase()})</option>)}</select></label>
            <div className="form-grid">
              <label>Event id<input value={eventId} onChange={(e) => setEventId(e.target.value)} placeholder="Blank = generate new" /></label>
              <label>Status<select value={payStatus} onChange={(e) => setPayStatus(e.target.value)}><option>SUCCEEDED</option><option>FAILED</option></select></label>
            </div>
            <div className="row wrap">
              <button onClick={() => run('payment', async () => { const r = await api.post('/api/admin/demo/payment', { enrollmentCode: code, eventId: eventId || undefined, status: payStatus }); setLastEvent(r.eventId); return r; })}>Send payment event</button>
              <button className="ghost" disabled={!lastEvent} onClick={() => run('replay', () => api.post('/api/admin/demo/payment', { enrollmentCode: code, eventId: lastEvent, status: payStatus }))}><RotateCcw size={14} />Replay last event</button>
              {lastEvent && <span className="xs subtle mono">{lastEvent}</span>}
            </div>
          </div>
        </Section>

        <Section title="Provider failure scenarios" description="The mock provider fails matching sends the way real vendors do." flush>
          <div className="card-body form">
            <div className="form-grid">
              <label>Destination<input value={rule.destination} onChange={(e) => setRule({ ...rule, destination: e.target.value })} placeholder="* = everyone" /></label>
              <label>Channel<select value={rule.channel} onChange={(e) => setRule({ ...rule, channel: e.target.value })}><option value="">Any</option><option value="SMS">SMS</option><option value="WHATSAPP">WhatsApp</option><option value="EMAIL">Email</option></select></label>
              <label className="span-2">Failure mode<select value={rule.mode} onChange={(e) => setRule({ ...rule, mode: e.target.value })}>
                <option value="TRANSIENT">Transient: provider down, retried with backoff</option>
                <option value="INVALID_DESTINATION">Invalid destination, e.g. not on WhatsApp</option>
                <option value="BOUNCE">Bounce: accepted, then hard bounce</option>
                <option value="TIMEOUT_AFTER_ACCEPT">Timeout after accept (crash-recovery case)</option></select></label>
              <label>Times<input type="number" value={rule.count ?? ''} onChange={(e) => setRule({ ...rule, count: e.target.value === '' ? (null as any) : +e.target.value })} placeholder="Blank = always" /></label>
              <div style={{ display: 'flex', alignItems: 'flex-end' }}><button className="ghost" onClick={() => run('failure rule', () => api.post('/api/admin/demo/provider-failure', rule))}>Add rule</button></div>
            </div>
          </div>
          {data.failureRules.length > 0 && (
            <div className="table-wrap" style={{ borderTop: '1px solid var(--border)' }}><table className="compact"><thead><tr><th>Destination</th><th>Channel</th><th>Mode</th><th className="num">Remaining</th><th /></tr></thead>
              <tbody>{data.failureRules.map((r: any) => (
                <tr key={r.id}><td className="mono small break">{r.destination}</td><td>{r.channel}</td><td><Badge tone="danger" mini>{pretty(r.mode)}</Badge></td><td className="num">{r.remaining ?? '∞'}</td>
                  <td><button className="subtle icon small" aria-label="Delete rule" onClick={() => run('delete rule', () => api.del(`/api/admin/demo/provider-failure/${r.id}`))}><Trash2 size={14} /></button></td></tr>))}</tbody></table></div>
          )}
        </Section>

        <Section title="Student app & credentials" description={<>Every synthetic student uses the password <code>{data.studentPassword}</code>.</>} flush
          actions={<button className="ghost small" onClick={() => window.open('/app', '_blank', 'noopener')}><ExternalLink size={14} />Open student app</button>}>
          <table className="compact"><tbody>{data.students.map((s: any) => (
            <tr key={s.id}><td className="mono small">{s.enrollmentCode}</td><td>{s.name}</td><td><code>{s.loginId}</code></td><td><StageBadge stage={s.stage} /></td></tr>))}</tbody></table>
        </Section>

        <Section title="Add synthetic prospect" description="Creates a demo student with the demo password. To create a real one, use New student on the Pipeline page.">
          <div className="form-grid">
            <label>Student name<input value={prospect.name} onChange={(e) => setProspect({ ...prospect, name: e.target.value })} /></label>
            <label>Login id<input value={prospect.loginId} onChange={(e) => setProspect({ ...prospect, loginId: e.target.value })} /></label>
            <label>Parent name<input value={prospect.parentName} onChange={(e) => setProspect({ ...prospect, parentName: e.target.value })} /></label>
            <label>Parent phone<input value={prospect.parentPhone} onChange={(e) => setProspect({ ...prospect, parentPhone: e.target.value })} /></label>
            <label>Parent email<input value={prospect.parentEmail} onChange={(e) => setProspect({ ...prospect, parentEmail: e.target.value })} placeholder="someone@example.test" /></label>
            <label>CRO<select value={prospect.croId} onChange={(e) => setProspect({ ...prospect, croId: e.target.value })}><option value="">Choose…</option>{cros?.map((c: any) => <option key={c.id} value={c.id}>{c.name}</option>)}</select></label>
          </div>
          <div style={{ marginTop: 14 }}><button onClick={() => run('prospect', () => api.post('/api/admin/demo/prospects', prospect))}>Create prospect</button></div>
        </Section>

        <Section title="Danger zone" className="danger-zone" description="Deletes ALL data, restores the default policy and questions, reseeds the synthetic scenario and sets the clock to 17:55 IST today.">
          <button className="danger" onClick={() => { const c = prompt('Type RESET to confirm'); if (c === 'RESET') run('reset', () => api.post('/api/admin/demo/reset', { confirm: 'RESET' })); }}><RotateCcw size={15} />Reset demo data…</button>
        </Section>
      </div>

      <Section title="Activity" description="Responses from the actions above, newest first." flush>
        {log.length === 0 ? <Empty>Nothing yet. Run an action above.</Empty> : (
          <div className="activity">{log.map((e, i) => (
            <div key={i} className={`activity-item ${e.ok ? 'ok' : 'fail'}`}>
              {e.ok ? <CircleCheck size={16} /> : <CircleX size={16} />}
              <div><div className="label">{e.label}</div><div className="xs subtle">{e.at}</div></div>
              <div className="detail">{e.detail}</div>
            </div>))}</div>
        )}
      </Section>
    </>
  );
}
