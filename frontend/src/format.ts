/** Pure helpers (unit-tested). */

export const num = (v: number | null | undefined): string => (v ?? 0).toLocaleString('en-US');

export const money = (v: number | null | undefined): string => (v == null ? '' : `${num(v)} ₪`);

export const threshold = (params: Record<string, unknown> | undefined): number =>
  Number(params?.turnoverThreshold ?? 0);

/** Splits text around every occurrence of `quote` so the UI can <mark> the evidence. */
export function highlight(text: string, quote: string | null | undefined): { text: string; mark: boolean }[] {
  if (!quote) return [{ text, mark: false }];
  const parts: { text: string; mark: boolean }[] = [];
  const norm = (s: string) => s.replace(/\s+/g, ' ');
  const hay = norm(text);
  const needle = norm(quote);
  let from = 0;
  for (let i = hay.indexOf(needle); i >= 0; i = hay.indexOf(needle, from)) {
    if (i > from) parts.push({ text: hay.slice(from, i), mark: false });
    parts.push({ text: needle, mark: true });
    from = i + needle.length;
  }
  if (from < hay.length) parts.push({ text: hay.slice(from), mark: false });
  return parts.length ? parts : [{ text, mark: false }];
}

/** Share of files that needed the model at all — the headline of "AI only when absolutely necessary". */
export function aiShare(files: number, modelCalls: number): string {
  if (!files) return '0%';
  const pct = (100 * modelCalls) / files;
  return pct < 0.1 && modelCalls > 0 ? '<0.1%' : `${pct.toFixed(pct < 10 ? 1 : 0)}%`;
}
