import { useContext, useState } from 'react';
import { Link } from 'react-router-dom';
import { Eye, Mail, MessageCircle, Smartphone } from 'lucide-react';
import { api, errorText } from '../api';
import { ist, pretty } from '../fmt';
import { DemoMode } from '../components/AdminLayout';
import { Alert, Badge, Empty, ErrorBox, PageHeader, StatusBadge, useLoad } from '../components/ui';

const STATUSES = ['', 'QUEUED', 'DEFERRED', 'SENDING', 'ACCEPTED', 'DELIVERED', 'RETRYABLE_FAILURE', 'PERMANENT_FAILURE', 'UNKNOWN', 'CANCELLED', 'SKIPPED'];
const CH: Record<string, JSX.Element> = { SMS: <Smartphone size={14} />, WHATSAPP: <MessageCircle size={14} />, EMAIL: <Mail size={14} /> };
const chName = (c: string) => (c === 'WHATSAPP' ? 'WhatsApp' : c === 'SMS' ? 'SMS' : 'Email');

export function OutboxPage() {
  const demo = useContext(DemoMode);
  const [tab, setTab] = useState<'intents' | 'provider'>('intents');
  return (
    <>
      <PageHeader title="Outbox" description="Every message the engine intends to send, and (in demo mode) what the mock provider actually received." />
      {demo && (
        <div className="segmented" style={{ marginBottom: 16 }}>
          <button className={tab === 'intents' ? 'on' : ''} onClick={() => setTab('intents')}>Notification intents</button>
          <button className={tab === 'provider' ? 'on' : ''} onClick={() => setTab('provider')}>Mock provider</button>
        </div>
      )}
      {tab === 'provider' && demo ? <Provider /> : <Intents />}
    </>
  );
}

function Intents() {
  const [status, setStatus] = useState('');
  const [channel, setChannel] = useState('');
  const { data, error } = useLoad(() => api.get(`/api/admin/notifications?limit=300${status ? '&status=' + status : ''}${channel ? '&channel=' + channel : ''}`), [status, channel]);
  return (
    <section className="card">
      <div className="toolbar">
        <select value={status} onChange={(e) => setStatus(e.target.value)}>{STATUSES.map((s) => <option key={s} value={s}>{s ? pretty(s) : 'All statuses'}</option>)}</select>
        <select value={channel} onChange={(e) => setChannel(e.target.value)}><option value="">All channels</option><option value="SMS">SMS</option><option value="WHATSAPP">WhatsApp</option><option value="EMAIL">Email</option></select>
        <span className="spacer" />{data && <span className="small muted">{data.length} messages</span>}
      </div>
      <ErrorBox error={error} />
      <div className="table-wrap">
        <table className="hover compact">
          <thead><tr><th>Created</th><th>Student</th><th>Purpose</th><th>Recipient</th><th>Status</th><th>Due</th><th className="num">Attempts</th></tr></thead>
          <tbody>{data?.map((n: any) => (
            <tr key={n.id}>
              <td className="nowrap">{ist(n.createdAt)}</td>
              <td><Link to={`/admin/students/${n.studentId}`} className="mono">{n.enrollmentCode}</Link></td>
              <td><div className="small" style={{ fontWeight: 550 }}>{pretty(n.purpose)}</div>
                <div className="row wrap" style={{ marginTop: 3 }}>{n.manual && <Badge tone="accent" mini>Manual</Badge>}{n.fallbackOf && <Badge tone="violet" mini>Fallback</Badge>}</div></td>
              <td><span className="channel">{CH[n.channel]}{chName(n.channel)}</span><div className="xs subtle">{pretty(n.recipientRole)} · {n.destination || '—'}</div></td>
              <td><StatusBadge status={n.status} />{n.statusNote && <div className="xs subtle" style={{ marginTop: 3 }}>{n.statusNote}</div>}</td>
              <td className="nowrap muted">{ist(n.dueAt)}</td>
              <td className="num">{n.attempts}</td>
            </tr>))}</tbody>
        </table>
        {data?.length === 0 && <Empty>No messages match.</Empty>}
      </div>
    </section>
  );
}

function Provider() {
  const { data, error } = useLoad(() => api.get('/api/admin/demo/outbox'), []);
  const [revealed, setRevealed] = useState<Record<string, string>>({});
  return (
    <>
      <Alert tone="info">This is a mock SMS/WhatsApp/email vendor, so nothing leaves this machine. Parent links are redacted unless you reveal them, and every reveal is audited.</Alert>
      <section className="card">
        <ErrorBox error={error} />
        <div className="table-wrap">
          <table className="compact">
            <thead><tr><th>Accepted</th><th>Student</th><th>Channel</th><th>Status</th><th>Body</th></tr></thead>
            <tbody>{data?.map((m: any) => (
              <tr key={m.idempotencyKey}>
                <td className="nowrap">{ist(m.acceptedAt)}<div className="xs subtle mono">{m.providerMessageId.slice(0, 13)}</div></td>
                <td><span className="mono">{m.enrollmentCode}</span><div className="xs subtle">{pretty(m.recipientRole)} · {pretty(m.purpose)}</div></td>
                <td><span className="channel">{CH[m.channel]}{chName(m.channel)}</span><div className="xs subtle">{m.destination}</div></td>
                <td><StatusBadge status={m.status} /><div className="xs subtle" style={{ marginTop: 3 }}>{m.deliveredAt ? ist(m.deliveredAt) : ''}</div></td>
                <td><div className="msg">{revealed[m.idempotencyKey] ? <Linkify text={revealed[m.idempotencyKey]} /> : <Linkify text={m.body} />}</div>
                  {m.body.includes('[redacted]') && !revealed[m.idempotencyKey] && (
                    <button className="ghost xsmall" style={{ marginTop: 6 }} onClick={async () => {
                      try { const r = await api.post('/api/admin/demo/outbox/reveal', { idempotencyKey: m.idempotencyKey }); setRevealed({ ...revealed, [m.idempotencyKey]: r.body }); }
                      catch (e) { alert(errorText(e)); }
                    }}><Eye size={13} />Reveal link</button>)}
                </td>
              </tr>))}</tbody>
          </table>
          {data?.length === 0 && <Empty>Nothing sent yet.</Empty>}
        </div>
      </section>
    </>
  );
}

function Linkify({ text }: { text: string }) {
  const parts = text.split(/(https?:\/\/\S+)/g);
  return <>{parts.map((p, i) => p.startsWith('http') && !p.includes('[redacted]') ? <a key={i} href={p} target="_blank" rel="noreferrer">{p}</a> : <span key={i}>{p}</span>)}</>;
}
