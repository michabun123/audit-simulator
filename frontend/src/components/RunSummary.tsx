import { aiShare, num } from '../format';
import type { RunView } from '../types';

/**
 * The narrative as numbers: Data First → Rules First → AI only when absolutely necessary.
 * Each stage shows how much of the work it absorbed, so the (small) AI share is visible at a glance.
 */
export function RunSummary({ run }: { run: RunView | null }) {
  if (!run?.stats) {
    return <section className="panel"><h2>Run</h2><p className="muted">Select a version and run it.</p></section>;
  }
  const s = run.stats;
  const o = s.outcomes ?? {};
  return (
    <section className="panel">
      <h2>Run #{run.id} — {run.checkKey} v{run.checkVersion} ({run.status}) · {num(s.files)} files · {num(s.durationMs)} ms</h2>
      <div className="funnel">
        <div className="stage data">
          <h4>1 · Data first</h4>
          <div className="big">{num(s.conditionsDecidedFromStore)}</div>
          <span className="muted">conditions decided from structured facts</span>
          <ul>
            <li><b>{num(s.conditionsSkipped)}</b> conditions skipped — outcome already decided</li>
          </ul>
        </div>
        <div className="stage rules">
          <h4>2 · Rules first</h4>
          <div className="big">{num(s.textRuleRuns)}</div>
          <span className="muted">deterministic text-rule extractions</span>
          <ul>
            <li><b>{num(s.textRuleCacheHits)}</b> served from cache</li>
          </ul>
        </div>
        <div className="stage ai">
          <h4>3 · AI only when absolutely necessary</h4>
          <div className="big">{num(s.modelCalls)} <span style={{ fontSize: 14 }}>calls · {aiShare(s.files, s.modelCalls)} of files</span></div>
          <span className="muted">{num(s.promptTokens + s.completionTokens)} tokens · {num(s.contextChars)} context chars</span>
          <ul>
            <li><b>{num(s.modelNotNecessary)}</b> AI calls avoided by the necessity gate</li>
            <li><b>{num(s.modelCacheHits)}</b> served from cache · <b>{num(s.modelSkippedBudget)}</b> deferred (budget)</li>
            <li><b>{num(s.vectorSearches)}</b> Mongo vector searches · <b>{num(s.vectorChunksEmbedded)}</b> chunks embedded</li>
            <li><b>{num(s.modelRejected)}</b> AI answers rejected by the validator</li>
          </ul>
        </div>
      </div>
      <div className="outcomes">
        <span className="badge MATCH">MATCH {num(o.MATCH)}</span>
        <span className="badge NO_MATCH">NO_MATCH {num(o.NO_MATCH)}</span>
        <span className="badge UNRESOLVED">UNRESOLVED {num(o.UNRESOLVED)}</span>
        <span className="badge UNKNOWN">needs review {num(s.needsReview)}</span>
        {s.shadowCompared > 0 && (
          <span className={`badge ${s.shadowMismatches ? 'UNRESOLVED' : 'MATCH'}`}>
            shadow check {s.shadowMismatches}/{s.shadowCompared} mismatches
          </span>
        )}
      </div>
    </section>
  );
}
