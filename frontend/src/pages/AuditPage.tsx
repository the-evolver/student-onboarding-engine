import { api } from '../api';
import { ist, pretty } from '../fmt';
import { Avatar, Chips, Empty, ErrorBox, PageHeader, useLoad } from '../components/ui';


export function AuditPage() {
  const { data, error } = useLoad(() => api.get('/api/admin/audit?limit=300'), []);
  return (
    <>
      <PageHeader title="Audit log" description="Every admin and system action that changes state, with who did it and why." />
      <ErrorBox error={error} />
      <section className="card">
        <div className="table-wrap">
          <table className="compact">
            <thead><tr><th>When</th><th>Actor</th><th>Action</th><th>Reason</th><th>Details</th></tr></thead>
            <tbody>{data?.map((x: any, i: number) => (
              <tr key={i}>
                <td className="nowrap muted">{ist(x.occurredAt)}</td>
                <td><div className="who-cell"><Avatar name={x.actor} size="sm" /><span>{x.actor}</span></div></td>
                <td><b>{pretty(x.action)}</b>{x.target && <div className="xs subtle mono truncate" style={{ maxWidth: 220 }}>{x.target}</div>}</td>
                <td>{x.reason || <span className="subtle">—</span>}</td>
                <td><Chips value={x.details} /></td>
              </tr>))}</tbody>
          </table>
          {data?.length === 0 && <Empty>No actions recorded yet.</Empty>}
        </div>
      </section>
    </>
  );
}
