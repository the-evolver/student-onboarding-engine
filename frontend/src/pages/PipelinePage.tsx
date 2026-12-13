import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ChevronLeft, ChevronRight, Plus, Search, Users } from 'lucide-react';
import { api } from '../api';
import { age, ist, STAGES, STAGE_LABEL } from '../fmt';
import { Avatar, Badge, Empty, ErrorBox, Kpi, PageHeader, StageBadge, useLoad } from '../components/ui';
import { NewStudentDialog } from '../components/NewStudentDialog';

const STAGE_COLOR: Record<string, string> = {
  PROSPECT: '#94a3b8', WAITING_PARENT_FORM: '#f59e0b', WAITING_FIRST_LOGIN: '#0ea5e9', QUESTIONNAIRE: '#8b5cf6', ACTIVE: '#10b981',
};

export function PipelinePage() {
  const navigate = useNavigate();
  const [stage, setStage] = useState('');
  const [paused, setPaused] = useState('');
  const [attention, setAttention] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [creating, setCreating] = useState(false);
  const params = new URLSearchParams({ page: String(page), size: '25' });
  if (stage) params.set('stage', stage);
  if (paused) params.set('paused', paused);
  if (attention) params.set('attention', attention);
  if (q) params.set('q', q);
  const { data, error } = useLoad(() => api.get(`/api/admin/students?${params}`), [params.toString()]);
  const { data: ops } = useLoad(() => api.get('/api/admin/ops'), []);
  const total = ops ? STAGES.reduce((n, s) => n + (ops.studentsByStage[s] ?? 0), 0) : 0;
  const reset = (fn: () => void) => { fn(); setPage(0); };

  return (
    <>
      {creating && <NewStudentDialog onClose={() => setCreating(false)} />}
      <PageHeader title="Pipeline" description="Every student from prospect to active, with the next scheduled action and anything that needs a human."
        actions={<button onClick={() => setCreating(true)}><Plus size={16} />New student</button>} />

      {ops && (
        <>
          <div className="kpis">
            {STAGES.map((s) => {
              const n = ops.studentsByStage[s] ?? 0;
              return <Kpi key={s} label={STAGE_LABEL[s]} value={n} selected={stage === s}
                hint={stage === s ? 'Filtering · click to clear' : `${total ? Math.round((n / total) * 100) : 0}% of students`}
                bar={{ pct: total ? (n / total) * 100 : 0, color: STAGE_COLOR[s] }}
                onClick={() => reset(() => setStage(stage === s ? '' : s))} />;
            })}
          </div>
          <div className="kpis">
            <Kpi label="Pending jobs" value={ops.pendingJobs} hint="Scheduled reminders and checks" />
            <Kpi label="Due now" value={ops.dueJobs} hint={ops.oldestDueJobAt ? `Oldest ${ist(ops.oldestDueJobAt)}` : 'Nothing overdue'} tone={ops.dueJobs ? 'warning' : undefined} />
            <Kpi label="Retries scheduled" value={ops.retriesScheduled} hint="Transient provider failures" tone={ops.retriesScheduled ? 'warning' : undefined} />
            <Kpi label="Terminal failures" value={ops.terminalFailures} hint="Messages that could not be delivered" tone={ops.terminalFailures ? 'danger' : undefined} />
            <Kpi label="Need attention" value={ops.openAttention} hint="Open items for the team" tone={ops.openAttention ? 'danger' : undefined}
              onClick={() => navigate('/admin/attention')} />
          </div>
        </>
      )}

      <section className="card">
        <div className="toolbar">
          <div className="search"><Search size={15} /><input placeholder="Search name, code or CRO" value={q} onChange={(e) => reset(() => setQ(e.target.value))} /></div>
          <select value={stage} onChange={(e) => reset(() => setStage(e.target.value))}>
            <option value="">All stages</option>
            {STAGES.map((s) => <option key={s} value={s}>{STAGE_LABEL[s]}</option>)}
          </select>
          <select value={paused} onChange={(e) => reset(() => setPaused(e.target.value))}>
            <option value="">Paused: any</option><option value="true">Paused</option><option value="false">Not paused</option>
          </select>
          <select value={attention} onChange={(e) => reset(() => setAttention(e.target.value))}>
            <option value="">Attention: any</option><option value="true">Needs attention</option><option value="false">No issues</option>
          </select>
        </div>
        <ErrorBox error={error} />
        <div className="table-wrap">
          <table className="hover">
            <thead><tr><th>Student</th><th>CRO</th><th>Stage</th><th>In stage</th><th>Next action</th><th className="num">Reminders</th><th>Last activity</th><th /></tr></thead>
            <tbody>
              {data?.items.map((s: any) => (
                <tr key={s.id} className="clickable" onClick={(e) => { if (!(e.target as HTMLElement).closest('a')) navigate(`/admin/students/${s.id}`); }}>
                  <td><div className="who-cell"><Avatar name={s.name} /><div><Link className="name" to={`/admin/students/${s.id}`}>{s.name}</Link><div className="sub">{s.enrollmentCode}</div></div></div></td>
                  <td className="muted">{s.croName?.replace(' (CRO)', '')}</td>
                  <td><StageBadge stage={s.stage} /></td>
                  <td className="nowrap">{age(s.stageAgeMinutes)}</td>
                  <td><div>{s.nextAction}</div>{s.nextDueAt && <div className="xs subtle">Due {ist(s.nextDueAt)}</div>}</td>
                  <td className="num">{s.reminderCount}</td>
                  <td className="muted nowrap">{ist(s.lastActivity)}</td>
                  <td><div className="row wrap">{s.paused && <Badge tone="warning" mini>Paused</Badge>}{s.openAttention > 0 && <Badge tone="danger" mini>{s.openAttention} issue{s.openAttention > 1 ? 's' : ''}</Badge>}</div></td>
                </tr>
              ))}
            </tbody>
          </table>
          {data?.items.length === 0 && <Empty icon={<Users size={18} />}>No students match these filters.</Empty>}
        </div>
        {data && (
          <div className="table-foot">
            <span>{data.total === 0 ? 'No students' : `Showing ${page * data.size + 1}–${Math.min((page + 1) * data.size, data.total)} of ${data.total}`}</span>
            <span className="spacer" />
            <button className="ghost icon small" aria-label="Previous page" disabled={page === 0} onClick={() => setPage(page - 1)}><ChevronLeft size={16} /></button>
            <button className="ghost icon small" aria-label="Next page" disabled={(page + 1) * data.size >= data.total} onClick={() => setPage(page + 1)}><ChevronRight size={16} /></button>
          </div>
        )}
      </section>
    </>
  );
}
