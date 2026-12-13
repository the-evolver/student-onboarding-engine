import { createContext } from 'react';
import { NavLink, Outlet } from 'react-router-dom';
import { FlaskConical, GraduationCap, LayoutDashboard, ListChecks, LogOut, ScrollText, Send, Settings2, TriangleAlert } from 'lucide-react';
import { api } from '../api';
import { ClockBar } from './ClockBar';
import { Avatar, useLoad } from './ui';

/** True when the backend runs in demo mode (simulated clock, mock-provider views, demo tools). */
export const DemoMode = createContext(false);

export function Brand() {
  return (
    <div className="brand">
      <div className="brand-mark"><GraduationCap size={18} /></div>
      <div><div className="brand-name">Onboarding</div><div className="brand-sub">Engagement engine</div></div>
    </div>
  );
}

export function AdminLayout({ username, demo }: { username: string; demo: boolean }) {
  const { data: ops } = useLoad(() => api.get('/api/admin/ops'), [], 5000);
  const cls = ({ isActive }: { isActive: boolean }) => `nav-item${isActive ? ' active' : ''}`;
  return (
    <DemoMode.Provider value={demo}>
      <div className="shell">
        <aside className="sidebar">
          <Brand />
          <nav>
            <div className="nav-label">Operations</div>
            <NavLink to="/admin" end className={cls}><LayoutDashboard size={17} /><span>Pipeline</span></NavLink>
            <NavLink to="/admin/attention" className={cls}><TriangleAlert size={17} /><span>Needs attention</span>
              {ops?.openAttention ? <span className="nav-count">{ops.openAttention}</span> : null}</NavLink>
            <NavLink to="/admin/outbox" className={cls}><Send size={17} /><span>Outbox</span></NavLink>
            <div className="nav-label">Setup</div>
            <NavLink to="/admin/config" className={cls}><Settings2 size={17} /><span>Configuration</span></NavLink>
            <NavLink to="/admin/questionnaire" className={cls}><ListChecks size={17} /><span>Questionnaire</span></NavLink>
            <div className="nav-label">System</div>
            {demo && <NavLink to="/admin/demo" className={cls}><FlaskConical size={17} /><span>Demo tools</span></NavLink>}
            <NavLink to="/admin/audit" className={cls}><ScrollText size={17} /><span>Audit log</span></NavLink>
          </nav>
          <div className="sidebar-foot">
            <Avatar name={username} size="sm" />
            <div className="who"><b className="truncate">{username}</b><span className="xs subtle">Administrator</span></div>
            <button className="subtle icon small" title="Log out" aria-label="Log out"
              onClick={async () => { await api.post('/api/auth/logout'); window.location.assign('/admin'); }}><LogOut size={16} /></button>
          </div>
        </aside>
        <div className="main">
          {demo && <ClockBar />}
          <main className="content"><Outlet /></main>
        </div>
      </div>
    </DemoMode.Provider>
  );
}
