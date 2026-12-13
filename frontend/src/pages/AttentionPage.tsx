import { useState } from 'react';
import { Link } from 'react-router-dom';
import { CircleCheck, MailX, PhoneOff, Siren, Timer, TriangleAlert } from 'lucide-react';
import { api, notifyChanged } from '../api';
import { ist, pretty } from '../fmt';
import { ActionDialog, Badge, DetailList, Empty, ErrorBox, PageHeader, StageBadge, useLoad } from '../components/ui';

const TYPES = ['', 'ESCALATED', 'STUCK', 'INVALID_PHONE', 'INVALID_EMAIL', 'EMAIL_BOUNCED', 'SEND_FAILED', 'DELIVERY_UNKNOWN', 'JOB_FAILED'];
const label = (t: string) => pretty(t);
const icon = (t: string) => t === 'INVALID_PHONE' ? <PhoneOff size={18} /> : t === 'EMAIL_BOUNCED' || t === 'INVALID_EMAIL' ? <MailX size={18} />
  : t === 'STUCK' ? <Timer size={18} /> : t === 'ESCALATED' ? <Siren size={18} /> : <TriangleAlert size={18} />;
const tone = (t: string) => (t === 'STUCK' || t === 'ESCALATED' || t === 'DELIVERY_UNKNOWN' ? 'tone-warning' : '');

export function AttentionPage() {
  const [type, setType] = useState('');
  const [open, setOpen] = useState('true');
  const [resolving, setResolving] = useState<any>();
  const { data, error, reload } = useLoad(() => api.get(`/api/admin/attention?open=${open}${type ? '&type=' + type : ''}`), [type, open]);
  return (
    <>
      <PageHeader title="Needs attention" description="Problems automation can't fix on its own: bad contact details, failed deliveries, escalations and students stuck in a stage." />
      <section className="card">
        <div className="toolbar">
          <div className="segmented">
            <button className={open === 'true' ? 'on' : ''} onClick={() => setOpen('true')}>Open</button>
            <button className={open === 'false' ? 'on' : ''} onClick={() => setOpen('false')}>Resolved</button>
          </div>
          <select value={type} onChange={(e) => setType(e.target.value)}>{TYPES.map((t) => <option key={t} value={t}>{t ? label(t) : 'All types'}</option>)}</select>
          <span className="spacer" />
          {data && <span className="small muted">{data.length} item{data.length === 1 ? '' : 's'}</span>}
        </div>
        <ErrorBox error={error} />
        {data?.length === 0 && <Empty icon={<CircleCheck size={18} />}>{open === 'true' ? 'All clear. Nothing needs attention.' : 'Nothing resolved yet.'}</Empty>}
        {data?.map((x: any) => (
          <div key={x.id} className="issue">
            <div className={`issue-icon ${x.resolvedAt ? 'tone-neutral' : tone(x.type)}`}>{icon(x.type)}</div>
            <div>
              <div className="issue-head">
                <b>{label(x.type)}</b><span className="code">{x.type}</span>
                <span className="subtle">·</span>
                <Link to={`/admin/students/${x.studentId}`} style={{ fontWeight: 550 }}>{x.studentName}</Link>
                <span className="mono xs subtle">{x.enrollmentCode}</span>
                <StageBadge stage={x.stage} />
              </div>
              <div className="xs subtle" style={{ marginTop: 2 }}>Opened {ist(x.openedAt)}</div>
              <div className="issue-body"><DetailList value={x.details} compact /></div>
              {x.resolvedAt && <div className="small" style={{ marginTop: 10 }}><Badge tone="success" mini>Resolved</Badge> <span className="muted">{ist(x.resolvedAt)} by {x.resolvedBy}: {x.resolution}</span></div>}
            </div>
            <div>{!x.resolvedAt && <button className="ghost small" onClick={() => setResolving(x)}>Resolve…</button>}</div>
          </div>
        ))}
      </section>
      {resolving && <ActionDialog title={`Resolve: ${label(resolving.type)}`} description="The history is kept. The item is marked resolved with your reason." confirmLabel="Resolve"
        onConfirm={(reason) => api.post(`/api/admin/attention/${resolving.id}/resolve`, { reason }).then(() => { reload(); notifyChanged(); })}
        onClose={() => setResolving(undefined)} />}
    </>
  );
}
