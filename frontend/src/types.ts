// Mirrors the backend REST contract (see backend/README.md → API reference).

export type Truth = 'TRUE' | 'FALSE' | 'UNKNOWN' | 'SKIPPED';
export type Outcome = 'MATCH' | 'NO_MATCH' | 'UNRESOLVED';
export type Method = 'AUDITOR' | 'STRUCTURED' | 'TEXT_RULE' | 'MODEL';

export interface Condition {
  id: string;
  fact: 'TURNOVER' | 'INTERESTED_PARTY';
  period?: string | null;
  op: 'GT' | 'GTE' | 'LT' | 'LTE' | 'EQ' | 'VALID_AT';
  value: string;
  requireVerified: boolean;
}

export interface CheckDefinition {
  name: string;
  asOf: string;
  params: Record<string, unknown>;
  conditions: Condition[];
  logic: 'AND' | 'OR';
  escalation?: { allowText: boolean; allowModel: boolean } | null;
}

export interface CheckDiff {
  changes: string[];
  factsReusable: boolean;
  notes: string[];
}

export interface CheckView {
  id: number;
  checkKey: string;
  version: number;
  name: string;
  definition: CheckDefinition;
  createdBy: string;
  createdAt: string;
  diffFromPrevious?: CheckDiff | null;
}

export interface RunStats {
  files: number;
  outcomes: Partial<Record<Outcome, number>>;
  conditionsDecidedFromStore: number;
  conditionsSkipped: number;
  textRuleRuns: number;
  textRuleCacheHits: number;
  modelNotNecessary: number;
  vectorSearches: number;
  vectorChunksEmbedded: number;
  modelCalls: number;
  modelCacheHits: number;
  modelSkippedBudget: number;
  modelSkippedDisabled: number;
  modelRejected: number;
  promptTokens: number;
  completionTokens: number;
  contextChars: number;
  needsReview: number;
  durationMs: number;
  shadowCompared: number;
  shadowMismatches: number;
  shadowModelCalls: number;
}

export interface RunView {
  id: number;
  checkId: number;
  checkKey: string;
  checkVersion: number;
  status: 'RUNNING' | 'COMPLETED' | 'FAILED';
  startedAt: string;
  finishedAt: string | null;
  stats: RunStats | null;
}

export interface ConditionResult {
  id: string;
  condition: string;
  status: Truth;
  explanation: string;
  factId: number | null;
  method: Method | null;
  verified: boolean | null;
  value: string | null;
  sourceRef: string | null;
  documentId: number | null;
  quote: string | null;
}

export interface FileResult {
  fileId: string;
  outcome: Outcome;
  needsReview: boolean;
  conditions: ConditionResult[];
}

export interface ResultPage {
  total: number;
  offset: number;
  limit: number;
  items: FileResult[];
}

export interface FieldRow {
  id: number;
  screen: string;
  field: string;
  valueNum: number | null;
  valueText: string | null;
  period: string | null;
  validFrom: string | null;
  validTo: string | null;
  negated: boolean;
  verified: boolean;
}

export interface SourceDocument {
  id: number;
  fileId: string;
  title: string;
  docType: string;
  content: string;
  contentHash: string;
  receivedAt: string | null;
}

export interface Fact {
  id: number;
  factType: string;
  valueText: string | null;
  valueNum: number | null;
  validFrom: string | null;
  validTo: string | null;
  negated: boolean;
  method: Method;
  verified: boolean;
  confidence: number;
  sourceRef: string;
  quote: string | null;
}

export interface FileView {
  id: string;
  displayName: string;
  fields: FieldRow[];
  documents: SourceDocument[];
  facts: Fact[];
}

export interface SyntheticSummary {
  files: number;
  structuredFields: number;
  documents: number;
  facts: number;
  millis: number;
}

export interface AuditorFactRequest {
  factType: 'INTERESTED_PARTY';
  valueText: string | null;
  validFrom: string | null;
  validTo: string | null;
  negated: boolean;
  auditor: string;
  note: string;
}
