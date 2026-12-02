import type {
  AuditorFactRequest, CheckDefinition, CheckView, FileResult, FileView, ResultPage, RunView, SourceDocument,
  SyntheticSummary,
} from './types';

/** Same-origin API: Vite proxies /api in dev, nginx proxies it in Docker/K8s. */
const BASE = import.meta.env.VITE_API_BASE ?? '';

export class ApiError extends Error {
  constructor(message: string, readonly status: number, readonly errors: string[] = []) {
    super(message);
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(BASE + path, { headers: { 'Content-Type': 'application/json' }, ...init });
  const body = res.status === 204 ? null : await res.json().catch(() => null);
  if (!res.ok) {
    throw new ApiError(body?.detail ?? res.statusText, res.status, body?.errors ?? []);
  }
  return body as T;
}

export const api = {
  checks: () => request<CheckView[]>('/api/checks'),
  saveCheck: (checkKey: string, definition: CheckDefinition, createdBy: string) =>
    request<CheckView>('/api/checks', { method: 'POST', body: JSON.stringify({ checkKey, createdBy, definition }) }),
  run: (checkId: number, maxModelCalls: number, verifySample: number) =>
    request<RunView>(`/api/checks/${checkId}/runs`, { method: 'POST', body: JSON.stringify({ maxModelCalls, verifySample }) }),
  runs: (limit = 1) => request<RunView[]>(`/api/runs?limit=${limit}`),
  results: (runId: number, filter: string, offset: number, limit = 50) => {
    const q = filter === 'review' ? 'needsReview=true' : filter ? `outcome=${filter}` : '';
    return request<ResultPage>(`/api/runs/${runId}/results?${q}&offset=${offset}&limit=${limit}`);
  },
  result: (runId: number, fileId: string) => request<FileResult>(`/api/runs/${runId}/results/${encodeURIComponent(fileId)}`),
  file: (fileId: string) => request<FileView>(`/api/files/${encodeURIComponent(fileId)}`),
  document: (id: number) => request<SourceDocument>(`/api/documents/${id}`),
  addAuditorFact: (fileId: string, body: AuditorFactRequest) =>
    request<unknown>(`/api/files/${encodeURIComponent(fileId)}/auditor-facts`, { method: 'POST', body: JSON.stringify(body) }),
  demoConfig: () => request<{ publicMode: boolean; maxModelCalls: number }>('/api/demo/config'),
  synthetic: (count: number) => request<SyntheticSummary>(`/api/demo/synthetic?count=${count}`, { method: 'POST' }),
};
