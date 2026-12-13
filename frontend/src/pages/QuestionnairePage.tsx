import { Fragment, useEffect, useState } from 'react';
import { Info, Plus, Rocket, ScanSearch, Trash2, X } from 'lucide-react';
import { api, ApiError, errorText } from '../api';
import { ist } from '../fmt';
import { Alert, Badge, Empty, ListInput, Loading, PageHeader, Section, StatusBadge, useLoad } from '../components/ui';

type Q = { id: string; text: string; type: string; choices: string[]; min?: number | null; max?: number | null; order: number; when: string };
type C = { id: string; title: string; body: string; when: string };
type Def = { questions: Q[]; content: C[] };

export function QuestionnairePage() {
  const { data, reload } = useLoad(() => api.get('/api/admin/question-versions'), [], 0);
  const [def, setDef] = useState<Def>();
  const [preview, setPreview] = useState<any>();
  const [msg, setMsg] = useState<string>();
  const [errors, setErrors] = useState<string[]>([]);
  useEffect(() => { if (data) setDef(structuredClone((data.draft ?? data.published).definition)); }, [data]);
  if (!data || !def) return <Loading />;

  const setQ = (i: number, patch: Partial<Q>) => setDef({ ...def, questions: def.questions.map((q, j) => (j === i ? { ...q, ...patch } : q)) });
  const setC = (i: number, patch: Partial<C>) => setDef({ ...def, content: def.content.map((c, j) => (j === i ? { ...c, ...patch } : c)) });
  const act = async (fn: () => Promise<unknown>, ok: string) => {
    setMsg(undefined); setErrors([]);
    try { await fn(); setMsg(ok); reload(); } catch (e) { if (e instanceof ApiError && Array.isArray(e.details)) setErrors(e.details as string[]); else setMsg(errorText(e)); }
  };
  const saved = (data.draft ?? data.published).definition;
  const unsaved = JSON.stringify(def) !== JSON.stringify(saved);
  const runPreview = async () => setPreview(await api.post('/api/admin/question-versions/preview', { definition: def }));

  return (
    <>
      <PageHeader title="Questionnaire rules"
        badges={<><Badge tone="success" dot>Published v{data.published.id}</Badge>{data.draft ? <Badge tone="warning" dot>Draft v{data.draft.id}</Badge> : <Badge>No draft</Badge>}</>}
        description={data.draft ? 'You are editing the draft. Publishing affects only sessions that start afterwards.' : 'You are editing a copy of the published version. Save it to create a draft.'}
        actions={<>
          <button className="ghost" onClick={runPreview}><ScanSearch size={15} />Validate & preview paths</button>
          <button className="ghost" onClick={() => act(() => api.put('/api/admin/question-versions/draft', def), 'Draft saved.')}>Save draft</button>
          {data.draft && <button className="ghost" onClick={() => act(() => api.del('/api/admin/question-versions/draft'), 'Draft discarded.')}><Trash2 size={15} />Discard draft</button>}
          <button disabled={!data.draft && !unsaved} title={unsaved ? 'Saves your edits as the draft, then publishes them' : undefined}
            onClick={() => act(async () => {
              if (unsaved) await api.put('/api/admin/question-versions/draft', def);
              await api.post('/api/admin/question-versions/publish');
            }, 'Published. New sessions use the new version; existing sessions stay on theirs.')}><Rocket size={15} />{unsaved ? 'Save & publish' : 'Publish draft'}</button>
        </>} />
      {msg && <Alert tone="success" className="notice">{msg}</Alert>}
      {errors.length > 0 && <Alert tone="danger" className="error"><b>Cannot publish:</b><ul>{errors.map((e) => <li key={e}>{e}</li>)}</ul></Alert>}
      {data.draftErrors?.length > 0 && errors.length === 0 && <Alert tone="warning">The saved draft has {data.draftErrors.length} validation error{data.draftErrors.length > 1 ? 's' : ''}: {data.draftErrors.join('; ')}</Alert>}

      <div className="callout"><Info size={16} /><div>
        <b style={{ color: 'var(--text)' }}>Rule syntax:</b> <code>Q1 = YES</code> · <code>Q4 IN (STUDY, BUSINESS)</code> · combine with <code>AND</code> / <code>OR</code> and parentheses.
        Rules may only refer to earlier CHOICE questions. A blank rule means always; an unanswered question counts as false.
      </div></div>

      <Section title="Questions" description="Asked in order. Each question is shown only when its rule matches." flush
        actions={<button className="ghost small" onClick={() => setDef({ ...def, questions: [...def.questions, { id: `Q${def.questions.length + 1}`, text: '', type: 'CHOICE', choices: ['YES', 'NO'], order: Math.max(0, ...def.questions.map((q) => q.order)) + 1, when: '' }] })}><Plus size={14} />Add question</button>}>
        <div className="table-wrap">
          <table className="edit">
            <thead><tr><th style={{ width: 70 }}>Order</th><th style={{ width: 90 }}>Id</th><th>Question</th><th style={{ width: 120 }}>Type</th><th style={{ width: 260 }}>Choices / range</th><th style={{ width: 200 }}>Shown when</th><th style={{ width: 44 }} /></tr></thead>
            <tbody>{def.questions.map((q, i) => (
              <tr key={i}>
                <td><input type="number" value={q.order} onChange={(e) => setQ(i, { order: +e.target.value })} /></td>
                <td><input className="mono" value={q.id} onChange={(e) => setQ(i, { id: e.target.value })} /></td>
                <td><input value={q.text} title={q.text} onChange={(e) => setQ(i, { text: e.target.value })} /></td>
                <td><select value={q.type} onChange={(e) => setQ(i, { type: e.target.value })}><option>CHOICE</option><option>NUMBER</option><option>TEXT</option></select></td>
                <td>{q.type === 'CHOICE' ? <ListInput className="mono" value={q.choices} map={(x) => x} onChange={(v) => setQ(i, { choices: v })} />
                  : q.type === 'NUMBER' ? <span className="row"><input type="number" placeholder="min" value={q.min ?? ''} onChange={(e) => setQ(i, { min: e.target.value === '' ? null : +e.target.value })} /><span className="subtle">to</span><input type="number" placeholder="max" value={q.max ?? ''} onChange={(e) => setQ(i, { max: e.target.value === '' ? null : +e.target.value })} /></span>
                  : <span className="subtle small">Free text</span>}</td>
                <td><input className="mono" value={q.when} placeholder="always" onChange={(e) => setQ(i, { when: e.target.value })} /></td>
                <td><button className="subtle icon small" aria-label="Remove question" onClick={() => setDef({ ...def, questions: def.questions.filter((_, j) => j !== i) })}><X size={15} /></button></td>
              </tr>))}</tbody>
          </table>
        </div>
      </Section>
      <div style={{ height: 20 }} />

      <Section title="Content cards" description="Shown in the student app when their rule matches the student's answers." flush
        actions={<button className="ghost small" onClick={() => setDef({ ...def, content: [...def.content, { id: `C_NEW${def.content.length}`, title: '', body: '', when: '' }] })}><Plus size={14} />Add content</button>}>
        <div className="table-wrap">
          <table className="edit">
            <thead><tr><th style={{ width: 150 }}>Id</th><th style={{ width: 220 }}>Title</th><th>Body</th><th style={{ width: 220 }}>Shown when</th><th style={{ width: 44 }} /></tr></thead>
            <tbody>{def.content.map((c, i) => (
              <tr key={i}>
                <td><input className="mono" value={c.id} onChange={(e) => setC(i, { id: e.target.value })} /></td>
                <td><input value={c.title} onChange={(e) => setC(i, { title: e.target.value })} /></td>
                <td><input value={c.body} onChange={(e) => setC(i, { body: e.target.value })} /></td>
                <td><input className="mono" value={c.when} placeholder="always" onChange={(e) => setC(i, { when: e.target.value })} /></td>
                <td><button className="subtle icon small" aria-label="Remove content" onClick={() => setDef({ ...def, content: def.content.filter((_, j) => j !== i) })}><X size={15} /></button></td>
              </tr>))}</tbody>
          </table>
        </div>
      </Section>
      <div style={{ height: 20 }} />

      {preview && (
        <>
          <Section title={`Preview: ${preview.pathCount ?? 0} distinct paths`} description="Every combination of answers that changes what a student sees." flush>
            <div style={{ padding: '14px 18px 0' }}>
              {preview.errors.length > 0
                ? <Alert tone="danger"><ul style={{ margin: 0 }}>{preview.errors.map((e: string) => <li key={e}>{e}</li>)}</ul></Alert>
                : <Alert tone="success">Valid. Every question and content card is reachable.</Alert>}
            </div>
            {preview.paths && (
              <div className="table-wrap"><table className="compact">
                <thead><tr><th>Answers that matter</th><th>Questions asked</th><th>Content shown</th></tr></thead>
                <tbody>{preview.paths.map((p: any, i: number) => (
                  <tr key={i}>
                    <td><div className="chips">{Object.entries(p.answers).filter(([, v]) => v !== '<any>').map(([k, v]) => <span key={k} className="chip">{k} <b>{String(v)}</b></span>)}</div></td>
                    <td><div className="flow">{p.questions.map((q: string, j: number) => <Fragment key={q}>{j > 0 && <span className="arrow">→</span>}<span className="q">{q}</span></Fragment>)}</div></td>
                    <td><div className="chips">{p.content.map((c: string) => <span key={c} className="chip">{c}</span>)}</div></td>
                  </tr>))}</tbody>
              </table></div>
            )}
          </Section>
          <div style={{ height: 20 }} />
        </>
      )}

      <Section title="Versions" flush>
        {data.history.length === 0 ? <Empty>None</Empty> : (
          <table className="compact"><thead><tr><th>Version</th><th>Status</th><th>Published</th><th>By</th><th className="num">Pinned sessions</th></tr></thead>
            <tbody>{data.history.map((v: any) => (
              <tr key={v.id}><td className="mono">v{v.id}</td><td><StatusBadge status={v.status} /></td>
                <td className="muted">{v.publishedAt && v.publishedAt !== 'null' ? ist(v.publishedAt) : '—'}</td>
                <td className="muted">{v.publishedBy && v.publishedBy !== 'null' ? v.publishedBy : '—'}</td>
                <td className="num">{data.sessionsByVersion.find((s: any) => s.versionId === v.id)?.sessions ?? 0}</td></tr>))}</tbody></table>
        )}
      </Section>
    </>
  );
}
