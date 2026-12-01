import { useEffect, useState } from 'react';
import { api, ApiError } from '../api';
import { highlight, money } from '../format';
import type { FileResult, FileView, SourceDocument } from '../types';

interface Props {
  runId: number;
  fileId: string;
}

/** What the auditor sees: outcome, per-condition evidence and its source, the document with the quote marked. */
export function FileDetail({ runId, fileId }: Props) {
  const [result, setResult] = useState<FileResult | null>(null);
  const [file, setFile] = useState<FileView | null>(null);
  const [doc, setDoc] = useState<{ d: SourceDocument; quote: string | null } | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setDoc(null);
    setError(null);
    Promise.all([api.result(runId, fileId), api.file(fileId)])
      .then(([r, f]) => { setResult(r); setFile(f); })
      .catch(e => setError(String(e)));
  }, [runId, fileId]);

  async function openDoc(id: number, quote: string | null) {
    setDoc({ d: await api.document(id), quote });
  }

  if (error) return <section className="panel"><p className="err">{error}</p></section>;
  if (!result || !file) return <section className="panel"><p className="muted">Loading…</p></section>;

  return (
    <section className="panel">
      <h2>{file.displayName}</h2>
      <span className={`badge ${result.outcome}`}>{result.outcome}</span>
      {result.needsReview && <span className="review">needs review</span>}

      {result.conditions.map(c => (
        <div className="cond" key={c.id}>
          <span className={`badge ${c.status}`}>{c.status}</span> <b>{c.id}</b> <span className="muted">{c.condition}</span>
          <div>{c.explanation}</div>
          {c.method && (
            <div className="meta">
              evidence: {c.value} · <span className={`badge m-${c.method}`}>{c.method}</span> ·{' '}
              {c.verified ? 'verified' : 'NOT verified'} · source <code>{c.sourceRef}</code>
              {c.documentId != null && <> · <a onClick={() => openDoc(c.documentId!, c.quote)}>open document</a></>}
            </div>
          )}
          {c.quote && <blockquote>{c.quote}</blockquote>}
        </div>
      ))}

      <h3>Structured fields (screens)</h3>
      <table>
        <thead><tr><th>Screen / field</th><th>Value</th><th>Validity</th><th>Verified</th></tr></thead>
        <tbody>
          {file.fields.length === 0 && <tr><td colSpan={4} className="muted">none</td></tr>}
          {file.fields.map(f => (
            <tr key={f.id}>
              <td>{f.screen}/{f.field}</td>
              <td>{f.negated ? <i>none (authoritative)</i> : f.valueNum != null ? money(f.valueNum) : f.valueText}{f.period ? ` (${f.period})` : ''}</td>
              <td>{f.validFrom ?? ''} – {f.validTo ?? ''}</td>
              <td>{f.verified ? 'yes' : 'no'}</td>
            </tr>
          ))}
        </tbody>
      </table>

      <h3>Documents ({file.documents.length})</h3>
      {file.documents.length === 0 && <p className="muted">none</p>}
      {file.documents.map(d => (
        <div key={d.id}><a onClick={() => openDoc(d.id, null)}>{d.title}</a> <span className="muted">{d.docType}</span></div>
      ))}
      {doc && (
        <>
          <h3>{doc.d.title}</h3>
          <pre className="doc">
            {highlight(doc.d.content, doc.quote).map((p, i) => (p.mark ? <mark key={i}>{p.text}</mark> : <span key={i}>{p.text}</span>))}
          </pre>
        </>
      )}

      {result.outcome === 'UNRESOLVED' && <AuditorDecision fileId={fileId} />}
    </section>
  );
}

/** The human closes what the evidence cannot: the decision becomes a verified AUDITOR fact reused by every check. */
function AuditorDecision({ fileId }: { fileId: string }) {
  const [company, setCompany] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [negated, setNegated] = useState(false);
  const [note, setNote] = useState('');
  const [auditor, setAuditor] = useState('auditor-ui');
  const [msg, setMsg] = useState<string | null>(null);

  async function save() {
    try {
      await api.addAuditorFact(fileId, {
        factType: 'INTERESTED_PARTY', valueText: negated ? null : company || null,
        validFrom: from || null, validTo: to || null, negated, auditor, note: note || 'auditor decision',
      });
      setMsg('Saved as a verified fact. Run the check again to see the new outcome.');
    } catch (e) {
      setMsg(e instanceof ApiError ? e.message : String(e));
    }
  }

  return (
    <>
      <h3>Auditor decision</h3>
      <p className="muted">Recorded as a verified AUDITOR fact (provenance: you). Every later run of every check reuses it.</p>
      <div className="row">
        <div><label htmlFor="co">Company</label><input id="co" value={company} onChange={e => setCompany(e.target.value)} /></div>
        <div><label htmlFor="au">Auditor</label><input id="au" value={auditor} onChange={e => setAuditor(e.target.value)} /></div>
      </div>
      <div className="row">
        <div><label htmlFor="vf">Valid from</label><input id="vf" type="date" value={from} onChange={e => setFrom(e.target.value)} /></div>
        <div><label htmlFor="vt">Valid to</label><input id="vt" type="date" value={to} onChange={e => setTo(e.target.value)} /></div>
      </div>
      <label><input type="checkbox" checked={negated} onChange={e => setNegated(e.target.checked)} /> confirmed: NOT an interested party</label>
      <label htmlFor="note">Note / basis</label>
      <input id="note" value={note} placeholder="e.g. confirmed against registry extract" onChange={e => setNote(e.target.value)} />
      <button className="primary" onClick={save}>Save decision</button>
      {msg && <p className="muted">{msg}</p>}
    </>
  );
}
