# Audit Checks Simulator: frontend

React 18 + TypeScript + Vite single-page app for auditors. It talks to the backend **only** through its REST API
(`/api/**`, same origin).

## What it shows
- **Header**: *Data First · Rules First · AI only when it's absolutely necessary*.
- **Checks**: immutable versions, the conditions of the selected version, and a form that saves a new version
  (threshold, as-of date, AI allowed). The response shows the diff and whether stored facts can be reused.
- **Run**: AI-call budget, shadow-verification sample, synthetic-data generator for scale demos.
- **Run summary as a funnel**:
  1. **Data first**: conditions decided from structured facts, conditions skipped.
  2. **Rules first**: text-rule extractions, cache hits.
  3. **AI only when necessary**: calls and share of files, tokens, context characters, calls avoided by the gate,
     cache hits, deferrals, Mongo vector searches, chunks embedded, rejected answers.
- **Results**: filter by outcome or "needs review". Each condition shows its status and evidence method
  (STRUCTURED / TEXT_RULE / MODEL / AUDITOR).
- **File detail**:
  - the explanation for each condition, with its value, method, verified flag and source;
  - the quote, highlighted inside the source document;
  - the screen fields;
  - for UNRESOLVED files, the **auditor decision** form, which stores a verified fact reused by every later run.

## Structure
```
frontend/
├── index.html · vite.config.ts · tsconfig.json · package.json
├── Dockerfile · nginx.conf.template          # build → nginx; /api proxied to BACKEND_URL
├── public/favicon.svg
└── src/
    ├── main.tsx · App.tsx                    # state: checks, selected version, current run, results, selected file
    ├── api.ts                                # typed fetch client (ApiError with ProblemDetail errors)
    ├── types.ts                              # mirrors the backend contract
    ├── format.ts (+ format.test.ts)          # money, threshold, quote highlighting, AI share
    ├── styles.css
    └── components/
        ├── ChecksPanel.tsx                   # versions + new version + diff
        ├── RunPanel.tsx                      # run (budget, shadow sample) + synthetic generator
        ├── RunSummary.tsx                    # Data → Rules → AI funnel
        ├── ResultsTable.tsx                  # paged results with evidence-method badges
        └── FileDetail.tsx                    # evidence, document with highlighted quote, auditor decision
```

## Scripts
| Command | What it does |
|---|---|
| `npm install` | installs dependencies |
| `npm run dev` | Vite on **http://localhost:5176**, proxying `/api` to `http://localhost:8098` (override with `API_URL`) |
| `npm run build` | type-check (`tsc --noEmit`) and production build into `dist/` |
| `npm test` | Vitest unit tests |

## Environment
| Variable | Where | Default | Meaning |
|---|---|---|---|
| `API_URL` | dev (Vite proxy) | `http://localhost:8098` | backend for `/api` during `npm run dev` |
| `VITE_API_BASE` | build time | empty (same origin) | only if the API must be called on another origin |
| `BACKEND_URL` | nginx container | `http://backend:8098` | upstream for `/api/` |

## Docker
```powershell
docker build -t audit-simulator-frontend:1.0.0 .
```
This is a multi-stage build: Node 20 builds the bundle, then nginx 1.27 serves it.
- `/api/` is proxied to `${BACKEND_URL}`, so the browser uses one origin and production needs no CORS.
- Hashed `/assets/` are cached forever. `index.html` is never cached, so new deploys show up immediately.
- gzip is enabled.

In `docker-compose.yml` it is published on **http://localhost:8099**.

## Troubleshooting
| Symptom | Fix |
|---|---|
| "Backend not reachable" banner | Start the backend on 8098 (or set `API_URL`). |
| Port 5176 in use | `strictPort` is on; stop the other process or change `server.port` in `vite.config.ts`. |
| Empty results after a run | Check the run status; FAILED runs are logged by the backend. |
