import { useEffect, useState } from 'react';
import { BookOpen, CalendarCheck, CircleCheck, FlaskConical, GraduationCap, LogOut, Sparkles } from 'lucide-react';
import { ApiError, errorText, studentApi } from '../api';
import { Alert, Avatar } from '../components/ui';

/**
 * DEMO STUDENT APP SIMULATOR. Stands in for the Android app: a credential login from here is what the
 * backend treats as the verified first login. It is not an installed APK.
 */
export function StudentAppPage() {
  const [token, setToken] = useState(studentApi.token());
  const [me, setMe] = useState<any>();
  const [q, setQ] = useState<any>();
  const [logs, setLogs] = useState<any>();
  const [error, setError] = useState<string>();
  const [login, setLogin] = useState({ loginId: '', password: '' });
  const [value, setValue] = useState('');
  const [busy, setBusy] = useState(false);

  const refresh = async () => {
    try {
      const m = await studentApi.get('/api/student/me');
      setMe(m);
      setQ(await studentApi.get('/api/student/questionnaire'));
      if (m.stage === 'ACTIVE') setLogs(await studentApi.get('/api/student/logs'));
    } catch (e) { fail(e); }
  };
  /** Any call can find the session gone (expired, demo reset): send the student back to login. */
  const fail = (e: unknown) => {
    if (e instanceof ApiError && e.status === 401) { logout(); setError('Your session has ended. Please log in again.'); }
    else setError(errorText(e));
  };
  useEffect(() => { if (token) refresh(); }, [token]);

  const logout = () => { studentApi.setToken(null); setToken(null); setMe(undefined); setQ(undefined); setLogs(undefined); setError(undefined); };
  const answer = async (v: string) => {
    setError(undefined); setBusy(true);
    try { setQ(await studentApi.post('/api/student/questionnaire/answers', { questionId: q.nextQuestion.id, value: v })); setValue(''); await refresh(); }
    catch (e) { fail(e); } finally { setBusy(false); }
  };
  const answeredCount = q?.answered ? (Array.isArray(q.answered) ? q.answered.length : Object.keys(q.answered).length) : 0;
  const now = new Date().toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });
  const loggedToday = logs?.dates?.includes(logs?.today);

  return (
    <div className="device-stage">
      <div>
        <div className="sim-note"><FlaskConical size={14} />Demo student app simulator. This is not a real APK installation.</div>
        <div className="phone">
          <div className="screen">
            <div className="statusbar"><span>{now}</span><span className="notch" /><span>5G</span></div>

            {!token && (
              <form className="app-login" onSubmit={async (e) => {
                e.preventDefault(); setError(undefined); setBusy(true);
                try {
                  const r = await fetch('/api/student/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(login) });
                  const d = await r.json();
                  if (!r.ok) throw new Error(d.message);
                  studentApi.setToken(d.token); setToken(d.token);
                } catch (err) { setError(String((err as Error).message)); } finally { setBusy(false); }
              }}>
                <div className="logo"><GraduationCap size={26} /></div>
                <div><h2>Welcome</h2><p className="muted" style={{ marginTop: 4 }}>Log in with the details your counsellor shared.</p></div>
                <input value={login.loginId} onChange={(e) => setLogin({ ...login, loginId: e.target.value })} placeholder="Login id" autoCapitalize="none" aria-label="Login id" />
                <input type="password" value={login.password} onChange={(e) => setLogin({ ...login, password: e.target.value })} placeholder="Password" aria-label="Password" />
                {error && <Alert tone="danger">{error}</Alert>}
                <button type="submit" disabled={busy}>{busy ? 'Logging in…' : 'Log in'}</button>
                <p className="xs subtle" style={{ textAlign: 'center' }}>Demo logins: aarav, diya, ishaan, anya, kabir, rohan · password student123</p>
              </form>
            )}

            {token && !me && error && (
              <div className="app-login">
                <Alert tone="danger">{error}</Alert>
                <button onClick={() => { setError(undefined); refresh(); }}>Try again</button>
                <button className="ghost" onClick={logout}>Log out</button>
              </div>
            )}

            {token && me && (
              <>
                <div className="app-head">
                  <Avatar name={me.firstName} />
                  <div className="hello"><span className="xs subtle">Good to see you</span><b>Hi {me.firstName}!</b></div>
                  <button className="subtle icon small" aria-label="Log out" title="Log out" onClick={logout}><LogOut size={16} /></button>
                </div>
                <div className="app-scroll">
                  {error && <Alert tone="danger">{error}</Alert>}
                  {q?.nextQuestion && (
                    <div className="app-card">
                      <div className="row space"><span className="eyebrow">Getting to know you</span><span className="xs subtle">Question {answeredCount + 1}</span></div>
                      <div className="progress"><i style={{ width: `${Math.min(90, (answeredCount / (answeredCount + 2)) * 100 + 10)}%` }} /></div>
                      <h3>{q.nextQuestion.text}</h3>
                      {q.nextQuestion.type === 'CHOICE' ? (
                        <div className="choices">{q.nextQuestion.choices.map((c: string) => <button key={c} disabled={busy} onClick={() => answer(c)}>{c.replace(/_/g, ' ').toLowerCase()}</button>)}</div>
                      ) : (
                        <form className="stack-sm" style={{ marginTop: 14 }} onSubmit={(e) => { e.preventDefault(); answer(value); }}>
                          {q.nextQuestion.type === 'NUMBER'
                            ? <input type="number" min={q.nextQuestion.min} max={q.nextQuestion.max} value={value} onChange={(e) => setValue(e.target.value)} style={{ height: 44, borderRadius: 12 }} />
                            : <textarea value={value} onChange={(e) => setValue(e.target.value)} rows={3} style={{ borderRadius: 12 }} />}
                          <button type="submit" disabled={busy || !value.trim()} style={{ height: 44, borderRadius: 12 }}>Next</button>
                        </form>
                      )}
                    </div>
                  )}
                  {q?.status === 'COMPLETED' && <div className="done-banner"><CircleCheck size={18} />You're all set. Onboarding complete.</div>}

                  {me.stage === 'ACTIVE' && (
                    <div className="app-card">
                      <div className="content-card">
                        <div className="ic" style={loggedToday ? { background: 'var(--success-soft)', color: 'var(--success)' } : undefined}><CalendarCheck size={18} /></div>
                        <div style={{ flex: 1 }}>
                          <b>Daily study log</b>
                          <p>{loggedToday ? 'Logged for today. Nice work!' : `Today (${logs?.today ?? ''}): not submitted yet`}</p>
                        </div>
                      </div>
                      {!loggedToday && <button className="block" style={{ marginTop: 12, borderRadius: 12 }} onClick={async () => { try { await studentApi.post('/api/student/logs', {}); refresh(); } catch (e) { fail(e); } }}>Submit today's log</button>}
                    </div>
                  )}

                  {q?.content?.length > 0 && <div className="section-title" style={{ marginTop: 4 }}>For you</div>}
                  {q?.content?.map((c: any, i: number) => (
                    <div key={c.id} className="app-card content-card">
                      <div className="ic">{i === 0 ? <Sparkles size={18} /> : <BookOpen size={18} />}</div>
                      <div><b>{c.title}</b><p>{c.body}</p></div>
                    </div>
                  ))}
                </div>
              </>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
