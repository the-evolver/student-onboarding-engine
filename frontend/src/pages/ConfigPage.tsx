import { useEffect, useState } from 'react';
import { Plus, Save } from 'lucide-react';
import { api, ApiError, notifyChanged } from '../api';
import { Alert, Avatar, Badge, Empty, ErrorBox, Loading, PageHeader, Section, useLoad } from '../components/ui';

function Field({ label, help, children, span }: { label: string; help?: string; children: React.ReactNode; span?: boolean }) {
  return (
    <label className={span ? 'span-2' : undefined}>
      {label}
      {children}
      {help && <span className="help" style={{ fontWeight: 400, fontSize: 12, color: 'var(--text-3)' }}>{help}</span>}
    </label>
  );
}

/** Policy editor. Saving creates a new policy version; pending reminders are recomputed, sent history is untouched. */
export function ConfigPage() {
  const { data, reload } = useLoad(() => api.get('/api/admin/config'), [], 0);
  const [p, setP] = useState<any>();
  const [errors, setErrors] = useState<string[]>([]);
  const [saved, setSaved] = useState<string>();
  const [error, setError] = useState<unknown>();
  const [busy, setBusy] = useState(false);
  useEffect(() => { if (data) setP(structuredClone(data.policy)); }, [data]);
  if (!p) return <Loading />;
  const set = (k: string, v: unknown) => setP({ ...p, [k]: v });
  const list = (s: string) => s.split(',').map((x) => x.trim()).filter(Boolean);
  const dirty = JSON.stringify(p) !== JSON.stringify(data.policy);

  const save = async () => {
    setErrors([]); setSaved(undefined); setError(undefined); setBusy(true);
    try {
      const r = await api.put('/api/admin/config', p);
      setSaved(`Saved as policy version ${r.version}. Pending reminders were recomputed; sent history is unchanged.`);
      reload(); notifyChanged();
    } catch (e) {
      if (e instanceof ApiError && Array.isArray(e.details)) setErrors(e.details as string[]); else setError(e);
    } finally { setBusy(false); }
  };

  return (
    <>
      <PageHeader title="Configuration" badges={<Badge tone="accent">Policy v{data.version}</Badge>}
        description="Saving creates a new policy version. Pending work is recomputed under the new rules; messages already sent are never changed."
        actions={<>
          {dirty && <span className="small muted">Unsaved changes</span>}
          <button className="ghost" disabled={!dirty} onClick={() => setP(structuredClone(data.policy))}>Discard</button>
          <button onClick={save} disabled={busy}><Save size={15} />Save new version</button>
        </>} />
      {saved && <Alert tone="success" className="notice">{saved}</Alert>}
      {errors.length > 0 && <Alert tone="danger" className="error"><b>Not saved. Please fix:</b><ul>{errors.map((e) => <li key={e}>{e}</li>)}</ul></Alert>}
      <ErrorBox error={error} />

      <div className="grid-2" style={{ marginBottom: 20 }}>
        <Section title="Send window & reminders" description="Applies to every outbound message, including manual resends.">
          <div className="form-grid">
            <Field label="Timezone"><input value={p.timezone} onChange={(e) => set('timezone', e.target.value)} /></Field>
            <Field label="Reminder interval (minutes)"><input type="number" value={p.reminderIntervalMinutes} onChange={(e) => set('reminderIntervalMinutes', +e.target.value)} /></Field>
            <Field label="Window opens (HH:mm)"><input value={p.windowStart} onChange={(e) => set('windowStart', e.target.value)} /></Field>
            <Field label="Window closes (HH:mm)" help="Exclusive: 20:00 means the last send is at 19:59."><input value={p.windowEnd} onChange={(e) => set('windowEnd', e.target.value)} /></Field>
            <Field label="Max reminder rounds" help="After the last round, the CRO is escalated."><input type="number" value={p.maxReminderRounds} onChange={(e) => set('maxReminderRounds', +e.target.value)} /></Field>
            <Field label="Parent link validity (days)"><input type="number" value={p.tokenValidityDays} onChange={(e) => set('tokenValidityDays', +e.target.value)} /></Field>
            <Field label="Stuck after (hours in a waiting stage)"><input type="number" value={p.stuckThresholdHours} onChange={(e) => set('stuckThresholdHours', +e.target.value)} /></Field>
            <Field label="Retry backoff (minutes)" help="Comma separated, e.g. 1, 5, 15"><input value={p.retryBackoffMinutes.join(', ')} onChange={(e) => set('retryBackoffMinutes', list(e.target.value).map(Number))} /></Field>
          </div>
        </Section>
        <Section title="Channels, app & engagement" description="The first available channel is used. Later channels are fallbacks.">
          <div className="form-grid">
            {['PARENT', 'STUDENT', 'CRO'].map((r) => (
              <Field key={r} span label={`${r === 'CRO' ? 'CRO' : r.charAt(0) + r.slice(1).toLowerCase()} channel order`}>
                <input value={p.channelOrder[r].join(', ')} onChange={(e) => set('channelOrder', { ...p.channelOrder, [r]: list(e.target.value).map((x) => x.toUpperCase()) })} />
              </Field>
            ))}
            <Field span label="APK download URL"><input value={p.apkUrl} onChange={(e) => set('apkUrl', e.target.value)} /></Field>
            <label className="check span-2"><input type="checkbox" checked={p.apkIsPlaceholder} onChange={(e) => set('apkIsPlaceholder', e.target.checked)} />This URL is a placeholder (no real APK)</label>
            <label className="check span-2"><input type="checkbox" checked={p.engagement.enabled} onChange={(e) => set('engagement', { ...p.engagement, enabled: e.target.checked })} />Send daily study-log nudges</label>
            <Field label="Daily log check (HH:mm)"><input value={p.engagement.dailyLogCheckTime} onChange={(e) => set('engagement', { ...p.engagement, dailyLogCheckTime: e.target.value })} /></Field>
            <Field label="Parent nudge delay (minutes)"><input type="number" value={p.engagement.parentDelayMinutes} onChange={(e) => set('engagement', { ...p.engagement, parentDelayMinutes: +e.target.value })} /></Field>
          </div>
        </Section>
      </div>

      <CroSection />
      <div style={{ height: 20 }} />

      <Section title="Message templates" description={<>Rendered when the message is dispatched and stored as a snapshot. Allowed placeholders: {data.allowedPlaceholders.map((x: string) => <code key={x} style={{ marginRight: 4 }}>{`{{${x}}}`}</code>)}</>}>
        <div className="form-grid">
          {Object.keys(p.templates).sort().map((k) => (
            <label key={k}><span className="mono" style={{ fontWeight: 600 }}>{k}</span>
              <textarea rows={3} value={p.templates[k]} onChange={(e) => set('templates', { ...p.templates, [k]: e.target.value })} /></label>
          ))}
        </div>
      </Section>
    </>
  );
}

function CroSection() {
  const { data: cros, reload } = useLoad(() => api.get('/api/admin/cros'), [], 0);
  const [f, setF] = useState({ name: '', phone: '', email: '' });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const add = async (e: React.FormEvent) => {
    e.preventDefault(); setErrors({});
    try { await api.post('/api/admin/cros', { ...f, phone: f.phone || null }); setF({ name: '', phone: '', email: '' }); reload(); }
    catch (x) { if (x instanceof ApiError && x.details && typeof x.details === 'object') setErrors(x.details as Record<string, string>); }
  };
  return (
    <Section title="CROs" description="Counsellors who receive enrollment alerts and escalations." flush>
      {cros?.length === 0 ? <Empty>No CROs yet. Add one below.</Empty> : (
        <table className="compact"><tbody>{cros?.map((c: any) => (
          <tr key={c.id}><td><div className="who-cell"><Avatar name={c.name} size="sm" /><span className="name">{c.name}</span></div></td><td className="muted">{c.email}</td><td className="muted">{c.phone ?? '—'}</td></tr>))}</tbody></table>
      )}
      <form className="cro-form toolbar" style={{ borderTop: '1px solid var(--border)', borderBottom: 0, alignItems: 'flex-start' }} onSubmit={add}>
        {(['name', 'email', 'phone'] as const).map((k) => (
          <label key={k} style={{ display: 'grid', gap: 4, flex: 1, minWidth: 180, fontSize: 12.5, fontWeight: 550, color: '#334155' }}>{k === 'phone' ? 'Phone (optional)' : k === 'name' ? 'Name' : 'Email'}
            <input value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value })} placeholder={k === 'phone' ? '+91 98xxxxxxxx' : k === 'email' ? 'name@company.com' : 'Full name'} />
            {errors[k] && <span className="error-text">{errors[k]}</span>}</label>
        ))}
        <button type="submit" style={{ marginTop: 22 }}><Plus size={15} />Add CRO</button>
      </form>
    </Section>
  );
}
