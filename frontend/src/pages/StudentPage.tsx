import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Check, Eye, Gift, Mail, MessageCircle, Pause, Play, RotateCw, Send, Smartphone, TriangleAlert } from 'lucide-react';
import { api, notifyChanged } from '../api';
import { age, ist, pretty, STAGES, STAGE_LABEL } from '../fmt';
import { ActionDialog, Alert, Avatar, Badge, DetailList, Empty, ErrorBox, Loading, Section, StageBadge, StatusBadge, useLoad } from '../components/ui';

type Dialog = 'pause' | 'resume' | 'resend' | 'reopen' | null;

const CHANNEL_ICON: Record<string, JSX.Element> = {
  SMS: <Smartphone size={14} />, WHATSAPP: <MessageCircle size={14} />, EMAIL: <Mail size={14} />,
};
const ROLE_LABEL: Record<string, string> = { PARENT: 'Parent', STUDENT: 'Student', CRO: 'CRO (internal)' };
const STEP_LABEL: Record<string, string> = {
  PROSPECT: 'Prospect', WAITING_PARENT_FORM: 'Parent form', WAITING_FIRST_LOGIN: 'First login', QUESTIONNAIRE: 'Questionnaire', ACTIVE: 'Active',
};

export function StudentPage() {
  const { id } = useParams();
  const { data: d, error, reload } = useLoad(() => api.get(`/api/admin/students/${id}`), [id]);
  const { data: notes } = useLoad(() => api.get(`/api/admin/students/${id}/notifications`), [id]);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [override, setOverride] = useState(false);
  const [link, setLink] = useState<string>();
  const [actionError, setActionError] = useState<unknown>();
  if (error) return <ErrorBox error={error} />;
  if (!d) return <Loading />;
  const s = d.student, a = d.actions;
  const done = () => { reload(); notifyChanged(); };
  const run = async (fn: () => Promise<unknown>) => { try { setActionError(undefined); await fn(); done(); } catch (e) { setActionError(e); } };

  const byRecipient: Record<string, any[]> = {};
  (notes ?? []).forEach((n: any) => (byRecipient[n.recipientRole] ??= []).push(n));
  const current = STAGES.indexOf(s.stage);
  const enteredAt = (stage: string) => d.history.find((h: any) => h.newStage === stage)?.occurredAt;
  const apkClicks = d.activity.filter((x: any) => x.type === 'APK_DOWNLOAD_CLICK').length;
  const openIssues = d.attention.filter((x: any) => !x.resolvedAt);

  return (
    <>
      <Link className="back-link" to="/admin">← Pipeline</Link>

      <section className="card" style={{ marginBottom: 20 }}>
        <div className="card-body">
          <div className="profile">
            <Avatar name={s.name} size="lg" />
            <div className="profile-main">
              <div className="profile-name"><h1>{s.name}</h1><span className="mono subtle">{s.enrollmentCode}</span></div>
              <div className="profile-meta">
                <StageBadge stage={s.stage} />
                <span>In stage for {age(s.stageAgeMinutes)} · since {ist(s.stageEnteredAt)}</span>
                {s.pausedAt && <Badge tone="warning" dot>Paused since {ist(s.pausedAt)}</Badge>}
                {openIssues.length > 0 && <Badge tone="danger" dot>{openIssues.length} open issue{openIssues.length > 1 ? 's' : ''}</Badge>}
              </div>
            </div>
            <div className="page-actions">
              {a.canGrantTrial && <button onClick={() => run(() => api.post(`/api/admin/students/${id}/trial`, {}, { 'Idempotency-Key': crypto.randomUUID() }))}><Gift size={15} />Grant trial</button>}
              {a.canResend && <button onClick={() => { setOverride(false); setDialog('resend'); }}><Send size={15} />Resend current step</button>}
              {a.canPause && <button className="ghost" onClick={() => setDialog('pause')}><Pause size={15} />Pause</button>}
              {a.canResume && <button className="ghost" onClick={() => setDialog('resume')}><Play size={15} />Resume</button>}
              {a.canReopenReminders && <button className="ghost" onClick={() => setDialog('reopen')}><RotateCw size={15} />Reopen reminders</button>}
              {a.canRevealLink && <button className="ghost" onClick={() => run(async () => setLink((await api.post(`/api/admin/students/${id}/reveal-link`)).link))}><Eye size={15} />Reveal parent link (demo)</button>}
            </div>
          </div>
        </div>
        <div className="card-body" style={{ borderTop: '1px solid var(--border)', paddingTop: 22 }}>
          <div className="stepper">
            {STAGES.map((st, i) => {
              const state = i < current ? 'done' : i === current ? 'current' : '';
              const at = enteredAt(st);
              return (
                <div key={st} className={`step ${state}`}>
                  <div className="step-dot">{i < current || (i === current && st === 'ACTIVE') ? <Check size={15} /> : i + 1}</div>
                  <div className="step-label">{STEP_LABEL[st]}</div>
                  <div className="step-time">{at ? ist(at).replace(' IST', '') : ''}</div>
                </div>
              );
            })}
          </div>
        </div>
      </section>

      <ErrorBox error={actionError} />
      {link && <Alert tone="info" className="notice">Parent link (synthetic, demo only — this reveal is audited): <a href={link} target="_blank" rel="noreferrer">{link}</a></Alert>}

      <div className="grid-main" style={{ marginBottom: 20 }}>
        <div className="stack">
          <Section title="Onboarding status">
            <dl className="details">
              <div><dt>Enrollment</dt><dd>{d.enrollment ? <>{d.enrollment.source === 'PAYMENT' ? 'Paid' : 'Trial'} · {d.enrollment.programKey}{d.enrollment.paidAt && <span className="subtle"> · {ist(d.enrollment.paidAt)}</span>}</> : <span className="subtle">Not enrolled yet</span>}</dd></div>
              <div><dt>Parent form</dt><dd>{d.form ? <>Submitted {ist(d.form.submittedAt)} <span className="subtle">· student mobile {d.form.studentPhoneProvided ? 'provided' : 'not provided'}</span></> : <span className="subtle">Not submitted</span>}</dd></div>
              <div><dt>Parent links</dt><dd>{d.tokens.length === 0 ? <span className="subtle">—</span> : <div className="stack-sm">{d.tokens.map((t: any, i: number) => (
                <div key={i} className="row wrap"><StatusBadge status={t.status} /><span className="xs subtle">created {ist(t.createdAt)} · expires {ist(t.expiresAt)}</span></div>))}</div>}</dd></div>
              <div><dt>APK link clicks</dt><dd>{apkClicks} <span className="subtle xs">· a click is not proof of install</span></dd></div>
              <div><dt>First login</dt><dd>{s.firstLoginAt ? ist(s.firstLoginAt) : <span className="subtle">Not yet</span>}</dd></div>
              <div><dt>Onboarded</dt><dd>{s.onboardedAt ? ist(s.onboardedAt) : <span className="subtle">Not yet</span>}</dd></div>
            </dl>
          </Section>

          <Section title="Stage timeline">
            {d.history.length === 0 ? <Empty>Not enrolled yet.</Empty> : (
              <ol className="timeline">{d.history.map((h: any, i: number) => (
                <li key={i}><span className="tl-dot" /><div className="tl-title">{STAGE_LABEL[h.newStage] ?? h.newStage}</div>
                  <div className="tl-meta">{ist(h.occurredAt)}</div><div className="tl-body">{h.reason}</div></li>))}</ol>
            )}
          </Section>
        </div>

        <div className="stack">
          <Section title="People">
            <div className="stack">
              <div className="who-cell"><Avatar name={d.contacts.parentName} size="sm" /><div><div className="name">{d.contacts.parentName}</div><div className="xs subtle">Parent · {d.contacts.parentPhone ?? '—'}</div><div className="xs subtle">{d.contacts.parentEmail ?? 'no email'}</div></div></div>
              <div className="who-cell"><Avatar name={s.name} size="sm" /><div><div className="name">{s.name}</div><div className="xs subtle">Student · {d.contacts.studentPhone ?? 'no mobile'}</div><div className="xs subtle">App login <code>{s.loginId}</code></div></div></div>
              <div className="who-cell"><Avatar name={d.contacts.croName} size="sm" /><div><div className="name">{d.contacts.croName}</div><div className="xs subtle">{d.contacts.croEmail}</div></div></div>
            </div>
          </Section>
        </div>
      </div>

      {d.attention.length > 0 && (<>
            <Section title="Attention items" flush actions={<Link to="/admin/attention" className="small">Open queue →</Link>}>
              {d.attention.map((x: any) => (
                <div key={x.id} className="issue">
                  <div className={`issue-icon${x.resolvedAt ? ' tone-neutral' : ''}`}><TriangleAlert size={18} /></div>
                  <div>
                    <div className="issue-head"><b>{pretty(x.type)}</b><span className="code">{x.type}</span>
                      {x.resolvedAt ? <Badge tone="neutral" mini>Resolved</Badge> : <Badge tone="danger" mini>Open</Badge>}</div>
                    <div className="xs subtle">Opened {ist(x.openedAt)}{x.resolvedAt && ` · resolved ${ist(x.resolvedAt)} by ${x.resolvedBy}: ${x.resolution}`}</div>
                    <div className="issue-body"><DetailList value={x.details} compact /></div>
                  </div>
                  <div />
                </div>
              ))}
            </Section>
          <div style={{ height: 20 }} /></>)}
      <Section title="Scheduled jobs" description="Reminder rounds and checks. Effective due differs from nominal when quiet hours or a pause apply." flush>
        {d.jobs.length === 0 ? <Empty>No scheduled work.</Empty> : (
          <div className="table-wrap"><table className="compact">
            <thead><tr><th>Stage</th><th>Kind</th><th className="num">Round</th><th>Nominal due</th><th>Effective due</th><th>Status</th><th>Outcome</th></tr></thead>
            <tbody>{d.jobs.map((j: any) => (
              <tr key={j.id}>
                <td className="small muted">{STAGE_LABEL[j.stage] ?? j.stage}</td><td className="mono">{j.kind}</td><td className="num">{j.round}</td>
                <td className="nowrap">{ist(j.nominalDueAt)}</td>
                <td className="nowrap">{ist(j.dueAt)}{j.dueAt !== j.nominalDueAt && <div className="xs" style={{ color: 'var(--warning)' }}>shifted</div>}</td>
                <td><StatusBadge status={j.status} /></td>
                <td className="small muted">{j.outcome}{j.lastError && <div className="error-text">{j.lastError}</div>}</td>
              </tr>))}</tbody>
          </table></div>
        )}
      </Section>
      <div style={{ height: 20 }} />

      <Section title="Notifications by recipient" description="Each message keeps the exact text sent, every delivery attempt and its outcome." flush>
        {Object.keys(byRecipient).length === 0 && <Empty>No messages yet.</Empty>}
        {Object.entries(byRecipient).map(([role, list]) => (
          <div key={role}>
            <div className="group-head"><h4>{ROLE_LABEL[role] ?? role}</h4><Badge mini>{list.length}</Badge></div>
            <div className="table-wrap"><table className="compact">
              <thead><tr><th>Created</th><th>Purpose</th><th>Channel</th><th>Status</th><th>Sent · delivered</th><th>Attempts</th><th>Message</th></tr></thead>
              <tbody>{list.map((n: any) => (
                <tr key={n.id}>
                  <td className="nowrap">{ist(n.createdAt)}</td>
                  <td><div className="small" style={{ fontWeight: 550 }}>{pretty(n.purpose)}</div>
                    <div className="row wrap" style={{ marginTop: 4 }}>{n.manual && <Badge tone="accent" mini>Manual</Badge>}{n.fallbackOf && <Badge tone="violet" mini>Fallback</Badge>}</div></td>
                  <td><span className="channel">{CHANNEL_ICON[n.channel]}{n.channel === 'WHATSAPP' ? 'WhatsApp' : n.channel === 'SMS' ? 'SMS' : 'Email'}</span><div className="xs subtle">{n.destination || '—'}</div></td>
                  <td><StatusBadge status={n.status} />{n.statusNote && <div className="xs subtle" style={{ marginTop: 4 }}>{n.statusNote}</div>}{n.lastError && <div className="error-text" style={{ marginTop: 4 }}>{n.lastError}</div>}</td>
                  <td className="small nowrap">{ist(n.sentAt)}<div className="subtle">{ist(n.deliveredAt)}</div></td>
                  <td><div className="attempts">{n.attemptHistory.length === 0 ? <span className="subtle">—</span> : n.attemptHistory.map((t: any) => <div key={t.attemptNo}>#{t.attemptNo} {t.result.toLowerCase()}{t.errorCode ? ` · ${t.errorCode}` : ''}</div>)}</div></td>
                  <td><div className="msg clamp-2" title={n.renderedBody}>{n.renderedBody}</div></td>
                </tr>
              ))}</tbody>
            </table></div>
          </div>
        ))}
      </Section>
      <div style={{ height: 20 }} />

      <div className="grid-2">
        {d.questionnaire ? (
          <Section title={`Questionnaire (version ${d.questionnaire.versionId}, ${d.questionnaire.status.toLowerCase().replace('_', ' ')})`} description="Answers are pinned to the version this student started on.">
            {d.questionnaire.answers.length === 0 ? <Empty>No answers yet.</Empty> :
              <dl className="details">{d.questionnaire.answers.map((x: any) => <div key={x.questionId}><dt><span className="mono">{x.questionId}</span> {x.text}</dt><dd><Badge tone="accent">{x.value}</Badge></dd></div>)}</dl>}
          </Section>
        ) : (
          <Section title="Questionnaire"><Empty>Starts after the first login.</Empty></Section>
        )}
        <Section title="Admin actions" flush>
          {d.audit.length === 0 ? <Empty>No admin actions yet.</Empty> : (
            <table className="compact"><tbody>{d.audit.map((x: any, i: number) => (
              <tr key={i}><td className="nowrap small muted">{ist(x.occurredAt)}</td><td><b className="small">{pretty(x.action)}</b><div className="xs subtle">by {x.actor}</div></td><td className="small">{x.reason}</td></tr>))}</tbody></table>
          )}
        </Section>
      </div>

      {dialog === 'pause' && <ActionDialog title="Pause student" description="No automatic messages are sent while paused. You can resume at any time." confirmLabel="Pause"
        onConfirm={(reason) => api.post(`/api/admin/students/${id}/pause`, { reason }).then(done)} onClose={() => setDialog(null)} />}
      {dialog === 'resume' && <ActionDialog title="Resume student" description="Overdue work is rescheduled once, within the send window." confirmLabel="Resume"
        onConfirm={(reason) => api.post(`/api/admin/students/${id}/resume`, { reason }).then(done)} onClose={() => setDialog(null)} />}
      {dialog === 'reopen' && <ActionDialog title="Reopen automatic reminders" description="Schedules the next reminder round after an escalation. Counters are not reset." confirmLabel="Reopen"
        onConfirm={(reason) => api.post(`/api/admin/students/${id}/reopen-reminders`, { reason }).then(done)} onClose={() => setDialog(null)} />}
      {dialog === 'resend' && <ActionDialog title="Resend current step"
        description={<>Sends the current {s.stage === 'WAITING_PARENT_FORM' ? 'parent form link' : 'app download link'} to the family as a new, audited message. Quiet hours still apply, and the stage and reminder count don't change.</>}
        extra={s.pausedAt ? <label className="check"><input type="checkbox" checked={override} onChange={(e) => setOverride(e.target.checked)} />This student is paused. Send anyway (override).</label> : undefined}
        confirmLabel="Resend" onConfirm={(reason) => api.post(`/api/admin/students/${id}/resend`, { reason, overridePause: override, requestId: crypto.randomUUID() }).then(done)}
        onClose={() => setDialog(null)} />}
    </>
  );
}
