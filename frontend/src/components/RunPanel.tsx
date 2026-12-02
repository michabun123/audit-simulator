import { useState } from 'react';
import { api, ApiError } from '../api';
import { num } from '../format';
import type { CheckView, RunView } from '../types';

interface Props {
  selected: CheckView | null;
  onRun: (run: RunView) => void;
  /** Internet-facing demo: generator hidden, AI budget capped by the server. */
  publicMode: { maxModelCalls: number } | null;
}

export function RunPanel({ selected, onRun, publicMode }: Props) {
  const [maxModel, setMaxModel] = useState(20);
  const [verify, setVerify] = useState(0);
  const [running, setRunning] = useState(false);
  const [synthCount, setSynthCount] = useState(10000);
  const [synthBusy, setSynthBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  async function run() {
    if (!selected) return;
    setRunning(true);
    setMessage(null);
    try {
      onRun(await api.run(selected.id, maxModel, verify));
    } catch (e) {
      setMessage(e instanceof ApiError ? e.message : String(e));
    } finally {
      setRunning(false);
    }
  }

  async function synth() {
    setSynthBusy(true);
    setMessage(null);
    try {
      const s = await api.synthetic(synthCount);
      setMessage(`Added ${num(s.files)} files, ${num(s.documents)} documents in ${num(s.millis)} ms.`);
    } catch (e) {
      setMessage(e instanceof ApiError ? e.message : String(e));
    } finally {
      setSynthBusy(false);
    }
  }

  return (
    <>
      <section className="panel">
        <h2>Run selected version</h2>
        <div className="row">
          <div>
            <label htmlFor="maxModel">Max AI calls (budget)</label>
            <input id="maxModel" type="number" min={0} value={maxModel} onChange={e => setMaxModel(Number(e.target.value))} />
          </div>
          <div>
            <label htmlFor="verify">Shadow-verify sample</label>
            <input id="verify" type="number" min={0} value={verify} onChange={e => setVerify(Number(e.target.value))} />
          </div>
        </div>
        <button className="primary" onClick={run} disabled={running || !selected}>
          {running ? 'Running…' : 'Run over all files'}
        </button>
        {publicMode && (
          <p className="muted" style={{ fontSize: 12 }}>
            Public demo: at most {publicMode.maxModelCalls} AI calls per run. A run with AI takes about a minute on this CPU server.
          </p>
        )}
      </section>
      {!publicMode && <section className="panel">
        <h2>Scale demo</h2>
        <label htmlFor="synth">Add synthetic files (fictional)</label>
        <input id="synth" type="number" min={1} value={synthCount} onChange={e => setSynthCount(Number(e.target.value))} />
        <button className="secondary" onClick={synth} disabled={synthBusy}>{synthBusy ? 'Generating…' : 'Generate'}</button>
        {message && <p className="muted">{message}</p>}
      </section>}
      {publicMode && message && <p className="err">{message}</p>}
    </>
  );
}
