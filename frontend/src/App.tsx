import { useCallback, useEffect, useState } from 'react';
import { api } from './api';
import { ChecksPanel } from './components/ChecksPanel';
import { FileDetail } from './components/FileDetail';
import { ResultsTable } from './components/ResultsTable';
import { RunPanel } from './components/RunPanel';
import { RunSummary } from './components/RunSummary';
import type { CheckView, FileResult, RunView } from './types';

const PAGE = 50;

export default function App() {
  const [checks, setChecks] = useState<CheckView[]>([]);
  const [selected, setSelected] = useState<CheckView | null>(null);
  const [run, setRun] = useState<RunView | null>(null);
  const [items, setItems] = useState<FileResult[]>([]);
  const [total, setTotal] = useState(0);
  const [filter, setFilter] = useState('');
  const [selectedFile, setSelectedFile] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [publicMode, setPublicMode] = useState<{ maxModelCalls: number } | null>(null);

  const loadChecks = useCallback(async (selectId?: number) => {
    const list = await api.checks();
    setChecks(list);
    setSelected(prev => list.find(c => c.id === (selectId ?? prev?.id)) ?? list[0] ?? null);
  }, []);

  const loadResults = useCallback(async (r: RunView, f: string, offset: number) => {
    const page = await api.results(r.id, f, offset, PAGE);
    setTotal(page.total);
    setItems(prev => (offset === 0 ? page.items : [...prev, ...page.items]));
  }, []);

  useEffect(() => {
    (async () => {
      try {
        await loadChecks();
        const cfg = await api.demoConfig();
        setPublicMode(cfg.publicMode ? { maxModelCalls: cfg.maxModelCalls } : null);
        const [last] = await api.runs(1);
        if (last) {
          setRun(last);
          await loadResults(last, '', 0);
        }
      } catch (e) {
        setError(`Backend not reachable: ${String(e)}`);
      }
    })();
  }, [loadChecks, loadResults]);

  function onRun(r: RunView) {
    setRun(r);
    setSelectedFile(null);
    setFilter('');
    loadResults(r, '', 0);
  }

  function onFilter(f: string) {
    setFilter(f);
    if (run) loadResults(run, f, 0);
  }

  return (
    <>
      <header className="app">
        <h1>Audit Checks Simulator</h1>
        <div className="motto">
          <span className="pill data">Data First</span>
          <span className="pill rules">Rules First</span>
          <span className="pill ai">AI Only When Necessary</span>
          <span className="pill">fictional data</span>
          <a className="pill code-link" href="https://github.com/michabun123/audit-simulator" target="_blank" rel="noopener noreferrer">
            View the code on GitHub ↗
          </a>
          {/* The submission page: the 2-page answer, the Java appendix, and links back to the demo and the code. */}
          <a className="pill code-link" href="https://audit-simulator-submission-876762733422.s3.amazonaws.com/index.html" target="_blank" rel="noopener noreferrer">
            Submission documents ↗
          </a>
        </div>
      </header>
      <main className="layout">
        <aside>
          <ChecksPanel checks={checks} selected={selected} onSelect={setSelected} onSaved={c => loadChecks(c.id)} />
          <RunPanel selected={selected} onRun={onRun} publicMode={publicMode} />
        </aside>
        <section>
          {error && <section className="panel"><p className="err">{error}</p></section>}
          <RunSummary run={run} />
          {run && (
            <ResultsTable items={items} total={total} filter={filter} selectedFile={selectedFile} onFilter={onFilter}
                          onMore={() => loadResults(run, filter, items.length)} onSelect={setSelectedFile} />
          )}
          {run && selectedFile && <FileDetail runId={run.id} fileId={selectedFile} />}
        </section>
      </main>
    </>
  );
}
