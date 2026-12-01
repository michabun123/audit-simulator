import { useEffect, useState } from 'react';
import { api, ApiError } from '../api';
import { num, threshold } from '../format';
import type { CheckDiff, CheckView } from '../types';

interface Props {
  checks: CheckView[];
  selected: CheckView | null;
  onSelect: (c: CheckView) => void;
  onSaved: (c: CheckView) => void;
}

/** Checks are data: the auditor edits parameters and saves an immutable new version — no code, no deploy. */
export function ChecksPanel({ checks, selected, onSelect, onSaved }: Props) {
  const [thresholdValue, setThresholdValue] = useState('');
  const [asOf, setAsOf] = useState('');
  const [allowModel, setAllowModel] = useState(true);
  const [diff, setDiff] = useState<{ version: number; diff: CheckDiff } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!selected) return;
    setThresholdValue(String(threshold(selected.definition.params)));
    setAsOf(selected.definition.asOf);
    setAllowModel(!!selected.definition.escalation?.allowModel);
  }, [selected]);

  async function save() {
    if (!selected) return;
    setSaving(true);
    setError(null);
    const def = structuredClone(selected.definition);
    def.params = { ...(def.params ?? {}), turnoverThreshold: Number(thresholdValue) };
    def.asOf = asOf;
    def.escalation = { allowText: def.escalation?.allowText ?? true, allowModel };
    try {
      const saved = await api.saveCheck(selected.checkKey, def, 'auditor-ui');
      setDiff(saved.diffFromPrevious ? { version: saved.version, diff: saved.diffFromPrevious } : null);
      onSaved(saved);
    } catch (e) {
      setError(e instanceof ApiError ? [e.message, ...e.errors].join('\n') : String(e));
    } finally {
      setSaving(false);
    }
  }

  return (
    <>
      <section className="panel">
        <h2>Checks (immutable versions)</h2>
        <div className="versions">
          {checks.map(c => (
            <div key={c.id} className={c.id === selected?.id ? 'sel' : ''} onClick={() => onSelect(c)}>
              <b>{c.checkKey} v{c.version}</b>
              <small>
                threshold {num(threshold(c.definition.params))} ₪ · as of {c.definition.asOf} · AI{' '}
                {c.definition.escalation?.allowModel ? 'allowed' : 'off'}
              </small>
            </div>
          ))}
        </div>
        {selected && (
          <p className="muted" style={{ fontSize: 12 }}>
            {selected.definition.conditions.map(c => `${c.id}: ${c.fact} ${c.op} ${c.value}`).join(' · ')} ({selected.definition.logic})
          </p>
        )}
      </section>

      <section className="panel">
        <h2>New version of selected check</h2>
        <div className="row">
          <div>
            <label htmlFor="threshold">Turnover threshold (₪)</label>
            <input id="threshold" type="number" min={0} step={100000} value={thresholdValue}
                   onChange={e => setThresholdValue(e.target.value)} />
          </div>
          <div>
            <label htmlFor="asof">As of</label>
            <input id="asof" type="date" value={asOf} onChange={e => setAsOf(e.target.value)} />
          </div>
        </div>
        <label>
          <input type="checkbox" checked={allowModel} onChange={e => setAllowModel(e.target.checked)} /> allow local AI
          (only when absolutely necessary)
        </label>
        <button className="primary" onClick={save} disabled={saving || !selected}>Save as new version</button>
        {diff && (
          <div className="diff">
            <b>v{diff.version} saved.</b> Changes: {diff.diff.changes.join('; ') || 'none'}<br />
            Facts reusable: <b>{String(diff.diff.factsReusable)}</b>
            {diff.diff.notes.map(n => <div key={n}>{n}</div>)}
          </div>
        )}
        {error && <p className="err">{error}</p>}
      </section>
    </>
  );
}
