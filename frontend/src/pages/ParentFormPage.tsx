import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { CircleCheck, Link2Off, Lock, MailCheck } from 'lucide-react';
import { ApiError } from '../api';
import { Brand } from '../components/AdminLayout';
import { Loading } from '../components/ui';

/** Public, token-scoped parent onboarding form. Only the token identifies the student. */
export function ParentFormPage() {
  const { token } = useParams();
  const [ctx, setCtx] = useState<any>();
  const [loadError, setLoadError] = useState<ApiError>();
  const [form, setForm] = useState({ studentName: '', studentPhone: '', parentName: '', parentPhone: '', parentEmail: '', consent: false });
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [result, setResult] = useState<string>();
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    fetch(`/api/parent/onboarding/${token}`).then(async (r) => {
      const d = await r.json();
      if (!r.ok) throw new ApiError(r.status, d.error, d.message);
      setCtx(d);
      // Only the first name is exposed to a link holder, so the full-name field is NOT pre-filled
      // (pre-filling it would silently overwrite the full name with just the first name).
      setForm((f) => ({ ...f, parentName: d.parentName ?? '' }));
    }).catch((e) => setLoadError(e));
  }, [token]);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true); setFieldErrors({});
    const r = await fetch(`/api/parent/onboarding/${token}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(form) });
    const d = await r.json();
    setBusy(false);
    if (r.ok) setResult(d.message);
    else if (d.details) setFieldErrors(d.details);
    else setLoadError(new ApiError(r.status, d.error, d.message));
  };

  const field = (k: keyof typeof form, label: string, props: React.InputHTMLAttributes<HTMLInputElement> = {}, help?: string) => (
    <label>{label}
      <input value={form[k] as string} onChange={(e) => setForm({ ...form, [k]: e.target.value })} aria-invalid={!!fieldErrors[k]}
        style={fieldErrors[k] ? { borderColor: 'var(--danger)' } : undefined} {...props} />
      {fieldErrors[k] ? <span className="error-text">{fieldErrors[k]}</span> : help && <span className="xs subtle" style={{ fontWeight: 400 }}>{help}</span>}
    </label>
  );

  const resultCard = (kind: 'ok' | 'bad' | 'info', icon: React.ReactNode, title: string, text: React.ReactNode) => (
    <div className="result"><div className={`result-icon ${kind}`}>{icon}</div><h2>{title}</h2><p>{text}</p></div>
  );

  return (
    <div className="public">
      <div className="public-wrap">
        <div className="public-brand"><Brand /></div>
        <div className="public-card">
          {loadError && resultCard('bad', <Link2Off size={26} />, 'This link can’t be used', <>{loadError.message} Please contact your counsellor for a new link.</>)}
          {!loadError && !ctx && <Loading />}
          {!loadError && ctx?.status === 'COMPLETED' && !result && resultCard('info', <MailCheck size={26} />, 'Already submitted',
            'This form has already been submitted. Thank you! Check your messages for the app download link.')}
          {result && resultCard('ok', <CircleCheck size={26} />, 'All done, thank you!', result)}
          {!loadError && ctx?.status === 'OPEN' && !result && (
            <>
              <div className="public-card-head">
                <div className="eyebrow">Student onboarding</div>
                <h1 style={{ marginTop: 6 }}>Welcome, {ctx.parentName}</h1>
                <p>Please confirm a few details so {ctx.studentFirstName} can start using the app. It takes about a minute.</p>
              </div>
              <form className="public-card-body form" onSubmit={submit} noValidate>
                <div className="fieldset-title">Student</div>
                {field('studentName', "Student's full name", { placeholder: `${ctx.studentFirstName} …`, autoComplete: 'off' })}
                {field('studentPhone', "Student's mobile (optional)", { placeholder: '+91 98xxxxxxxx', inputMode: 'tel' }, 'If you add it, we’ll send the app link there too.')}
                <div className="fieldset-title" style={{ marginTop: 6 }}>Parent / guardian</div>
                {field('parentName', 'Your name', { autoComplete: 'name' })}
                <div className="form-grid">
                  {field('parentPhone', 'Your mobile', { placeholder: '+91 98xxxxxxxx', inputMode: 'tel', autoComplete: 'tel' })}
                  {field('parentEmail', 'Your email', { type: 'email', autoComplete: 'email', placeholder: 'you@example.com' })}
                </div>
                <label className="consent"><input type="checkbox" checked={form.consent} onChange={(e) => setForm({ ...form, consent: e.target.checked })} />
                  <span>I am the parent or guardian, and these details are correct.</span></label>
                {fieldErrors.consent && <span className="error-text">{fieldErrors.consent}</span>}
                <button className="block" disabled={busy} type="submit">{busy ? 'Submitting…' : 'Submit'}</button>
              </form>
            </>
          )}
        </div>
        <div className="public-foot"><Lock size={12} />This private link works only for your family. Please don’t share it.</div>
      </div>
    </div>
  );
}
