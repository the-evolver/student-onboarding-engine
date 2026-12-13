import { useContext, useEffect, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { api } from './api';
import { AdminLayout, DemoMode } from './components/AdminLayout';
import { Loading } from './components/ui';
import { AttentionPage } from './pages/AttentionPage';
import { AuditPage } from './pages/AuditPage';
import { ConfigPage } from './pages/ConfigPage';
import { DemoPage } from './pages/DemoPage';
import { LoginPage } from './pages/LoginPage';
import { OutboxPage } from './pages/OutboxPage';
import { ParentFormPage } from './pages/ParentFormPage';
import { PipelinePage } from './pages/PipelinePage';
import { QuestionnairePage } from './pages/QuestionnairePage';
import { StudentAppPage } from './pages/StudentAppPage';
import { StudentPage } from './pages/StudentPage';

function DemoOnly({ children }: { children: React.ReactNode }) {
  return useContext(DemoMode) ? <>{children}</> : <Navigate to="/admin" />;
}

function AdminGate() {
  const [me, setMe] = useState<{ authenticated: boolean; username?: string; demo?: boolean }>();
  const check = () => api.get('/api/auth/me').then(setMe);
  useEffect(() => { check(); }, []);
  if (!me) return <Loading />;
  if (!me.authenticated) return <LoginPage onLogin={check} />;
  return <AdminLayout username={me.username!} demo={!!me.demo} />;
}

export function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/onboard/:token" element={<ParentFormPage />} />
        <Route path="/app" element={<StudentAppPage />} />
        <Route path="/login" element={<Navigate to="/admin" />} />
        <Route path="/admin" element={<AdminGate />}>
          <Route index element={<PipelinePage />} />
          <Route path="students/:id" element={<StudentPage />} />
          <Route path="attention" element={<AttentionPage />} />
          <Route path="outbox" element={<OutboxPage />} />
          <Route path="config" element={<ConfigPage />} />
          <Route path="questionnaire" element={<QuestionnairePage />} />
          <Route path="demo" element={<DemoOnly><DemoPage /></DemoOnly>} />
          <Route path="audit" element={<AuditPage />} />
        </Route>
        <Route path="*" element={<Navigate to="/admin" />} />
      </Routes>
    </BrowserRouter>
  );
}
