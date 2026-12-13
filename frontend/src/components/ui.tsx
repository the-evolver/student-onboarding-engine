import { InputHTMLAttributes, ReactNode, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowLeft, CircleAlert, CircleCheck, Info, Inbox, X } from 'lucide-react';
import { DATA_CHANGED, errorText } from '../api';
import { STAGE_LABEL } from '../fmt';

export type Tone = 'neutral' | 'accent' | 'success' | 'warning' | 'danger' | 'info' | 'violet';

export function Badge({ tone = 'neutral', dot, mini, children, title }: { tone?: Tone; dot?: boolean; mini?: boolean; children: ReactNode; title?: string }) {
  return <span className={`badge tone-${tone}${mini ? ' mini' : ''}`} title={title}>{dot && <i className="dot" />}{children}</span>;
}

export const STAGE_TONE: Record<string, Tone> = {
  PROSPECT: 'neutral', WAITING_PARENT_FORM: 'warning', WAITING_FIRST_LOGIN: 'info', QUESTIONNAIRE: 'violet', ACTIVE: 'success',
};

export function StageBadge({ stage }: { stage: string }) {
  return <Badge tone={STAGE_TONE[stage] ?? 'neutral'} dot>{STAGE_LABEL[stage] ?? stage}</Badge>;
}

const STATUS_TONE: Record<string, Tone> = {
  DELIVERED: 'success', ACCEPTED: 'success', DONE: 'success', LIVE: 'success', PUBLISHED: 'success', COMPLETED: 'success',
  QUEUED: 'info', PENDING: 'info', SENDING: 'info', RUNNING: 'info', IN_PROGRESS: 'info',
  DEFERRED: 'warning', RETRYABLE_FAILURE: 'warning', UNKNOWN: 'warning', BOUNCE_PENDING: 'warning', DRAFT: 'warning',
  PERMANENT_FAILURE: 'danger', FAILED: 'danger', BOUNCED: 'danger',
};

export function StatusBadge({ status }: { status: string }) {
  const label = status.replace(/_/g, ' ').toLowerCase();
  return <Badge tone={STATUS_TONE[status] ?? 'neutral'}>{label.charAt(0).toUpperCase() + label.slice(1)}</Badge>;
}

export function PageHeader({ title, description, actions, back, badges }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; back?: { to: string; label: string }; badges?: ReactNode;
}) {
  return (
    <div className="page-header">
      {back && <Link className="back-link" to={back.to}><ArrowLeft size={14} />{back.label}</Link>}
      <div className="page-header-row">
        <div>
          <div className="page-title"><h1>{title}</h1>{badges}</div>
          {description && <p className="page-desc">{description}</p>}
        </div>
        {actions && <div className="page-actions">{actions}</div>}
      </div>
    </div>
  );
}

export function Section({ title, description, actions, children, flush, className }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; children: ReactNode; flush?: boolean; className?: string;
}) {
  return (
    <section className={`card ${className ?? ''}`}>
      <header className="card-header">
        <div><h3>{title}</h3>{description && <p>{description}</p>}</div>
        {actions && <div className="card-actions">{actions}</div>}
      </header>
      <div className={flush ? 'card-body flush' : 'card-body'}>{children}</div>
    </section>
  );
}

export function Kpi({ label, value, hint, icon, tone, onClick, selected, bar }: {
  label: string; value: ReactNode; hint?: ReactNode; icon?: ReactNode; tone?: Tone; onClick?: () => void; selected?: boolean;
  bar?: { pct: number; color: string };
}) {
  const body = (
    <>
      <div className="kpi-top"><span>{label}</span>{icon}</div>
      <div className="kpi-value">{value}</div>
      {hint && <div className="kpi-hint">{hint}</div>}
      {bar && <div className="kpi-bar"><i style={{ width: `${Math.max(bar.pct, bar.pct > 0 ? 4 : 0)}%`, background: bar.color }} /></div>}
    </>
  );
  const cls = `kpi${tone ? ' tone-' + tone : ''}${selected ? ' selected' : ''}`;
  return onClick ? <button type="button" className={cls} onClick={onClick}>{body}</button> : <div className={cls}>{body}</div>;
}

export function Alert({ tone, children, className }: { tone: 'danger' | 'success' | 'info' | 'warning'; children: ReactNode; className?: string }) {
  const Icon = tone === 'success' ? CircleCheck : tone === 'info' ? Info : CircleAlert;
  return <div className={`alert alert-${tone} ${className ?? ''}`} role={tone === 'danger' ? 'alert' : 'status'}><Icon size={16} /><div>{children}</div></div>;
}

export function ErrorBox({ error }: { error?: unknown }) {
  if (!error) return null;
  return <Alert tone="danger" className="error">{errorText(error)}</Alert>;
}

export function Empty({ children, icon }: { children: ReactNode; icon?: ReactNode }) {
  return <div className="empty"><div className="empty-icon">{icon ?? <Inbox size={18} />}</div><div>{children}</div></div>;
}

export function Loading() {
  return <div className="loading"><div className="spinner" /></div>;
}

export function initials(name?: string | null) {
  if (!name) return '?';
  const parts = name.replace(/\(.*?\)/g, '').trim().split(/\s+/);
  return ((parts[0]?.[0] ?? '') + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
}

const AVATAR_COLORS = [['#e0e7ff', '#3730a3'], ['#dcfce7', '#166534'], ['#fef3c7', '#92400e'], ['#fce7f3', '#9d174d'], ['#e0f2fe', '#075985'], ['#ede9fe', '#5b21b6']];
export function Avatar({ name, size }: { name?: string | null; size?: 'sm' | 'lg' }) {
  const n = name ?? '';
  let h = 0;
  for (let i = 0; i < n.length; i++) h = (h * 31 + n.charCodeAt(i)) >>> 0;
  const [bg, fg] = AVATAR_COLORS[h % AVATAR_COLORS.length];
  return <span className={`avatar${size ? ' ' + size : ''}`} style={{ background: bg, color: fg }}>{initials(name)}</span>;
}

export function humanize(key: string) {
  const s = key.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/_/g, ' ').toLowerCase();
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Readable key/value rendering for structured details (instead of raw JSON). */
export function DetailList({ value, compact }: { value: unknown; compact?: boolean }) {
  if (value == null) return <span className="subtle">—</span>;
  if (typeof value !== 'object') return <span>{String(value)}</span>;
  const entries = Object.entries(value as Record<string, unknown>);
  if (entries.length === 0) return <span className="subtle">—</span>;
  return (
    <dl className={`details${compact ? ' compact' : ''}`}>
      {entries.map(([k, v]) => (
        <div key={k}>
          <dt>{humanize(k)}</dt>
          <dd className={/id$/i.test(k) ? 'mono' : undefined}>{v == null ? '—' : typeof v === 'object' ? JSON.stringify(v) : String(v)}</dd>
        </div>
      ))}
    </dl>
  );
}

/** Compact inline rendering of a small object, e.g. audit details. */
export function Chips({ value }: { value: unknown }) {
  if (value == null || typeof value !== 'object') return value == null ? null : <span className="chip">{String(value)}</span>;
  return <div className="chips">{Object.entries(value as Record<string, unknown>).map(([k, v]) => (
    <span key={k} className="chip">{k}: <b>{typeof v === 'object' ? JSON.stringify(v) : String(v)}</b></span>))}</div>;
}

export function Json({ value }: { value: unknown }) {
  return <DetailList value={value} />;
}

/** Loads data and reloads on demand, on DATA_CHANGED, and every `pollMs`. */
export function useLoad<T>(loader: () => Promise<T>, deps: unknown[], pollMs = 5000) {
  const [data, setData] = useState<T>();
  const [error, setError] = useState<unknown>();
  const [tick, setTick] = useState(0);
  useEffect(() => {
    let alive = true;
    loader().then((d) => { if (alive) { setData(d); setError(undefined); } }).catch((e) => alive && setError(e));
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick]);
  useEffect(() => {
    const bump = () => setTick((t) => t + 1);
    window.addEventListener(DATA_CHANGED, bump);
    const id = pollMs ? window.setInterval(bump, pollMs) : undefined;
    return () => { window.removeEventListener(DATA_CHANGED, bump); if (id) window.clearInterval(id); };
  }, [pollMs]);
  return { data, error, reload: () => setTick((t) => t + 1) };
}

export function Modal({ title, description, onClose, children, footer, as = 'div', onSubmit }: {
  title: ReactNode; description?: ReactNode; onClose: () => void; children?: ReactNode; footer?: ReactNode;
  as?: 'div' | 'form'; onSubmit?: (e: React.FormEvent) => void;
}) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);
  const inner = (
    <>
      <div className="modal-header">
        <div><h2>{title}</h2>{description && <p>{description}</p>}</div>
        <button type="button" className="subtle icon small" aria-label="Close" onClick={onClose}><X size={16} /></button>
      </div>
      {children && <div className="modal-body">{children}</div>}
      {footer && <div className="modal-footer">{footer}</div>}
    </>
  );
  return (
    <div className="modal-backdrop" onMouseDown={onClose}>
      {as === 'form'
        ? <form className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()} onSubmit={onSubmit}>{inner}</form>
        : <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>{inner}</div>}
    </div>
  );
}

/** Confirmation dialog with a required reason (all audited admin actions go through this). */
export function ActionDialog(props: {
  title: string; description?: ReactNode; confirmLabel: string; requireReason?: boolean; danger?: boolean;
  extra?: ReactNode; onConfirm: (reason: string) => Promise<unknown>; onClose: () => void;
}) {
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  const needReason = props.requireReason !== false;
  return (
    <Modal title={props.title} description={props.description} onClose={props.onClose}
      footer={<>
        <button type="button" className="ghost" onClick={props.onClose}>Cancel</button>
        <button type="button" className={props.danger ? 'danger' : undefined} disabled={busy || (needReason && !reason.trim())} onClick={async () => {
          setBusy(true);
          try { await props.onConfirm(reason.trim()); props.onClose(); } catch (e) { setError(e); } finally { setBusy(false); }
        }}>{props.confirmLabel}</button>
      </>}>
      {needReason && (
        <label>Reason <span className="subtle" style={{ fontWeight: 400 }}>· recorded in the audit log</span>
          <textarea value={reason} onChange={(e) => setReason(e.target.value)} rows={3} autoFocus placeholder="Why are you doing this?" />
        </label>
      )}
      {props.extra}
      <ErrorBox error={error} />
    </Modal>
  );
}

const splitList = (s: string) => s.split(',').map((x) => x.trim()).filter(Boolean);

/**
 * Comma-separated list input. Keeps the raw text while typing (so "1, 5," can be extended) and only
 * re-syncs from `value` when it changes from outside, e.g. Discard or a reload.
 */
export function ListInput<T extends string | number>({ value, onChange, map, ...rest }: {
  value: T[]; onChange: (v: T[]) => void; map: (s: string) => T;
} & Omit<InputHTMLAttributes<HTMLInputElement>, 'value' | 'onChange'>) {
  const [raw, setRaw] = useState(value.join(', '));
  const key = JSON.stringify(value);
  useEffect(() => { if (JSON.stringify(splitList(raw).map(map)) !== key) setRaw(value.join(', ')); }, [key]);
  return <input {...rest} value={raw}
    onChange={(e) => { setRaw(e.target.value); onChange(splitList(e.target.value).map(map)); }}
    onBlur={() => setRaw(value.join(', '))} />;
}
