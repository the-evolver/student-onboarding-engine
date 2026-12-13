import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Check, Copy } from 'lucide-react';
import { api, ApiError, notifyChanged } from '../api';
import { Alert, Modal, useLoad } from './ui';

/** Create a PROSPECT. A payment or a trial grant then starts onboarding. */
export function NewStudentDialog({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate();
  const { data: cros } = useLoad(() => api.get('/api/admin/cros'), [], 0);
  const [sibling, setSibling] = useState(false);
  const [parentQuery, setParentQuery] = useState('');
  const { data: parents } = useLoad(() => (sibling ? api.get(`/api/admin/parents?q=${encodeURIComponent(parentQuery)}`) : Promise.resolve([])), [sibling, parentQuery], 0);
  const [f, setF] = useState({ name: '', loginId: '', croId: '', existingParentId: '', parentName: '', parentPhone: '', parentEmail: '' });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string>();
  const [created, setCreated] = useState<any>();
  const [copied, setCopied] = useState(false);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });
  const err = (k: string) => errors[k] && <span className="error-text">{errors[k]}</span>;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault(); setErrors({}); setError(undefined); setBusy(true);
    const body = sibling
      ? { name: f.name, loginId: f.loginId, croId: f.croId || null, existingParentId: f.existingParentId || null }
      : { name: f.name, loginId: f.loginId, croId: f.croId || null, parent: { name: f.parentName, phone: f.parentPhone, email: f.parentEmail || null } };
    try { setCreated(await api.post('/api/admin/students', body)); notifyChanged(); }
    catch (x) {
      if (x instanceof ApiError && x.details && typeof x.details === 'object') setErrors(x.details as Record<string, string>);
      else setError(x instanceof Error ? x.message : String(x));
    } finally { setBusy(false); }
  };

  if (created) {
    return (
      <Modal title={`Prospect created: ${created.enrollmentCode}`} description="Onboarding starts when a payment arrives or you grant a trial." onClose={onClose}
        footer={<><button type="button" className="ghost" onClick={() => { onClose(); navigate(`/admin/students/${created.id}`); }}>Open student</button><button type="button" onClick={onClose}>Done</button></>}>
        <div className="form">
          <label>Student app login<div className="secret">{created.loginId}</div></label>
          <label>Initial password
            <div className="secret"><span>{created.initialPassword}</span>
              <button type="button" className="ghost xsmall" onClick={() => { navigator.clipboard?.writeText(created.initialPassword); setCopied(true); }}>
                {copied ? <><Check size={13} />Copied</> : <><Copy size={13} />Copy</>}</button></div>
          </label>
          <Alert tone="warning">This password is shown only once and stored only as a hash. Share it with the family through the CRO.</Alert>
        </div>
      </Modal>
    );
  }

  return (
    <Modal as="form" onSubmit={submit} title="New student" description="Creates a prospect. Payment or a trial grant then starts onboarding." onClose={onClose}
      footer={<><button type="button" className="ghost" onClick={onClose}>Cancel</button><button type="submit" disabled={busy}>Create prospect</button></>}>
      <div className="form-grid">
        <label>Student name<input value={f.name} onChange={set('name')} autoFocus placeholder="Full name" />{err('name')}</label>
        <label>Student app login id<input value={f.loginId} onChange={set('loginId')} placeholder="e.g. tara_k" />{err('loginId')}</label>
        <label className="span-2">CRO<select value={f.croId} onChange={set('croId')}><option value="">Select a CRO…</option>{cros?.map((c: any) => <option key={c.id} value={c.id}>{c.name}</option>)}</select>{err('croId')}
          {cros?.length === 0 && <span className="xs subtle" style={{ fontWeight: 400 }}>No CROs yet. Add one under Configuration.</span>}</label>
      </div>
      <label className="check"><input type="checkbox" checked={sibling} onChange={(e) => setSibling(e.target.checked)} />Sibling of an existing student (same parent)</label>
      {sibling ? (
        <div className="form-grid">
          <label>Find parent<input value={parentQuery} onChange={(e) => setParentQuery(e.target.value)} placeholder="Name or phone" /></label>
          <label>Parent<select value={f.existingParentId} onChange={set('existingParentId')}><option value="">Choose…</option>
            {parents?.map((p: any) => <option key={p.id} value={p.id}>{p.name} · {p.phone} ({p.students ?? 'no students'})</option>)}</select>{err('existingParentId')}</label>
        </div>
      ) : (
        <div className="form-grid">
          <label>Parent name<input value={f.parentName} onChange={set('parentName')} />{err('parent.name')}</label>
          <label>Parent mobile<input value={f.parentPhone} onChange={set('parentPhone')} placeholder="+91 98xxxxxxxx" />{err('parent.phone')}</label>
          <label className="span-2">Parent email <input value={f.parentEmail} onChange={set('parentEmail')} placeholder="Optional" />{err('parent.email')}</label>
        </div>
      )}
      {error && <Alert tone="danger">{error}</Alert>}
    </Modal>
  );
}
