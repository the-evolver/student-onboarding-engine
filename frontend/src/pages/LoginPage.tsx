import { useEffect, useState } from 'react';
import { BellRing, Clock4, ShieldCheck, Sparkles } from 'lucide-react';
import { api } from '../api';
import { Brand } from '../components/AdminLayout';
import { ErrorBox } from '../components/ui';

export function LoginPage({ onLogin }: { onLogin: () => void }) {
  const [username, setU] = useState('admin');
  const [password, setP] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  useEffect(() => { api.get('/api/auth/me'); }, []); // primes the XSRF-TOKEN cookie
  return (
    <div className="auth">
      <aside className="auth-aside">
        <Brand />
        <div>
          <h2>Every new student, from payment to first day, on autopilot.</h2>
          <p>Invite parents, chase forms politely, get students logged in and onboarded, and see exactly where each family stands.</p>
          <div className="auth-points">
            <div><BellRing size={18} />Reminders every 4 hours, never during quiet hours (08:00–20:00 IST)</div>
            <div><Clock4 size={18} />Durable scheduling that survives restarts, with no duplicate messages</div>
            <div><Sparkles size={18} />An adaptive questionnaire that tailors content to each student</div>
            <div><ShieldCheck size={18} />Every admin action is reasoned and audited</div>
          </div>
        </div>
        <div className="xs" style={{ color: '#a5b4fc' }}>Admin console</div>
      </aside>
      <main className="auth-main">
        <form className="auth-card" onSubmit={async (e) => {
          e.preventDefault(); setBusy(true); setError(undefined);
          try { await api.post('/api/auth/login', { username, password }); onLogin(); } catch (err) { setError(err); } finally { setBusy(false); }
        }}>
          <h1>Sign in</h1>
          <p className="muted" style={{ marginTop: 6 }}>Welcome back. Sign in to the admin console.</p>
          <div className="form">
            <label>Username<input value={username} onChange={(e) => setU(e.target.value)} autoComplete="username" /></label>
            <label>Password<input type="password" value={password} onChange={(e) => setP(e.target.value)} autoFocus autoComplete="current-password" /></label>
            <ErrorBox error={error} />
            <button type="submit" className="block" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button>
          </div>
          <div className="demo-hint">Demo credentials: <code>admin</code> / <code>admin123</code></div>
        </form>
      </main>
    </div>
  );
}
