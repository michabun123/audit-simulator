import { num } from '../format';
import type { FileResult } from '../types';

interface Props {
  items: FileResult[];
  total: number;
  filter: string;
  selectedFile: string | null;
  onFilter: (f: string) => void;
  onMore: () => void;
  onSelect: (fileId: string) => void;
}

export function ResultsTable({ items, total, filter, selectedFile, onFilter, onMore, onSelect }: Props) {
  return (
    <section className="panel">
      <div className="toolbar">
        <h2 style={{ margin: 0 }}>Results</h2>
        <select value={filter} onChange={e => onFilter(e.target.value)} aria-label="Filter results">
          <option value="">all outcomes</option>
          <option>MATCH</option>
          <option>NO_MATCH</option>
          <option>UNRESOLVED</option>
          <option value="review">needs review</option>
        </select>
        <span className="muted">{num(items.length)} of {num(total)}</span>
        {items.length < total && <button className="secondary" onClick={onMore}>more</button>}
      </div>
      <table>
        <thead><tr><th>File</th><th>Outcome</th><th>Conditions (evidence method)</th></tr></thead>
        <tbody>
          {items.map(r => (
            <tr key={r.fileId} className={`click ${r.fileId === selectedFile ? 'sel' : ''}`} onClick={() => onSelect(r.fileId)}>
              <td><b>{r.fileId}</b></td>
              <td>
                <span className={`badge ${r.outcome}`}>{r.outcome}</span>
                {r.needsReview && <span className="review">needs review</span>}
              </td>
              <td>
                {r.conditions.map(c => (
                  <span key={c.id} style={{ marginRight: 6 }}>
                    <span className={`badge ${c.status}`}>{c.id} {c.status}</span>
                    {c.method && c.status !== 'SKIPPED' && <span className={`badge m-${c.method}`} style={{ marginLeft: 3 }}>{c.method}</span>}
                  </span>
                ))}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
