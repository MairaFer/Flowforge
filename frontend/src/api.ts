export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
export type JsonObject = { [key: string]: Json };

export interface Workspace {
  id: string;
  name: string;
  description: string;
  role: "OWNER" | "ADMIN" | "EDITOR" | "VIEWER";
}

export interface WorkflowSummary {
  id: string;
  name: string;
  description: string;
  draftRevision: number;
  updatedAt: string;
  state: WorkflowState;
  published: boolean;
  tags: string[];
}

export type WorkflowState = "ACTIVE" | "INACTIVE" | "ARCHIVED";
export const workflowStateLabels: Record<WorkflowState, string> = {
  ACTIVE: "Ativo", INACTIVE: "Inativo", ARCHIVED: "Arquivado",
};

export interface Workflow extends WorkflowSummary {
  workspaceId: string;
  draft: Definition;
}

export interface Definition {
  nodes: DraftNode[];
  edges: DraftEdge[];
  groups?: CanvasGroup[] | null;
}

export interface CanvasGroup {
  id: string;
  name: string;
  members: string[];
}

export interface DraftNode {
  id: string;
  type: string;
  config?: JsonObject | null;
  position?: { x: number; y: number } | null;
  policy?: NodePolicy | null;
}

export interface NodePolicy {
  timeoutMs: number;
  maxAttempts: number;
  initialDelayMs: number;
}

export const defaultNodePolicy: NodePolicy = { timeoutMs: 5000, maxAttempts: 1, initialDelayMs: 1000 };

export interface DraftEdge {
  source: string;
  sourcePort: string;
  target: string;
  targetPort: string;
}

export interface VersionSummary {
  version: number;
  draftRevision: number;
  publishedAt: string;
  name: string;
}

export interface Version extends VersionSummary {
  description: string;
  definition: Definition;
}

export interface Issue {
  code: string;
  nodeId: string | null;
  edgeIndex: number | null;
}

export interface ExecutionSummary {
  id: string;
  version: number;
  status: "QUEUED" | "RUNNING" | "SUCCESS" | "FAILED" | "CANCELLED";
  startedAt: string;
  requestedAt: string;
  finishedAt: string | null;
}

export interface Execution extends ExecutionSummary {
  report: { nodes: Record<string, NodeRun>; error?: string } | null;
  replayedFrom: string | null;
  canReplay: boolean;
}

export interface NodeRun {
  status: "SUCCESS" | "FAILED" | "SKIPPED" | "CANCELLED";
  duration: string | number;
  inputs: Record<string, Json[]>;
  outputs: JsonObject;
  error: string | null;
}

export interface ExecutionProgress {
  status: ExecutionSummary["status"];
  attempt: number;
  cancellationRequested: boolean;
  nodes: { nodeId: string; status: NodeRun["status"] | "RUNNING" | "RETRYING"; occurredAt: string;
    nodeAttempt: number; errorCode: string | null; nextAttemptAt: string | null }[];
}

export interface ExecutionTimelinePage {
  events: (ExecutionProgress["nodes"][number] & { id: string; executionAttempt: number })[];
  nextBefore: string | null;
}

type Token = { accessToken: string };

export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export class ApiUnavailableError extends Error {
  constructor(options?: ErrorOptions) {
    super("O servidor do FlowForge está indisponível. A galeria de templates continua acessível.", options);
  }
}

let accessToken: string | undefined;
let refreshInFlight: Promise<boolean> | undefined;

async function exchange(path: string, body?: object): Promise<void> {
  const response = await apiFetch("/api/v1/auth/" + path, {
    method: "POST",
    credentials: "same-origin",
    headers: body ? { "Content-Type": "application/json" } : { "X-FlowForge-Session": "1" },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!response.ok) throw await apiError(response);
  accessToken = (await apiJson<Token>(response)).accessToken;
}

export function restoreSession(): Promise<boolean> {
  if (!refreshInFlight) {
    refreshInFlight = exchange("refresh")
      .then(() => true)
      .catch((error: unknown) => {
        if (error instanceof ApiError && error.status === 401) {
          accessToken = undefined;
          return false;
        }
        throw error;
      })
      .finally(() => { refreshInFlight = undefined; });
  }
  return refreshInFlight;
}

export function authenticate(register: boolean, body: { email: string; password: string; displayName?: string }) {
  return exchange(register ? "register" : "login", body);
}

export async function logout() {
  const response = await apiFetch("/api/v1/auth/logout", {
    method: "POST",
    headers: { "X-FlowForge-Session": "1" },
  });
  if (!response.ok) throw await apiError(response);
  accessToken = undefined;
}

async function authorizedFetch(path: string, method: string, body?: object, signal?: AbortSignal, accept?: string) {
  async function send() {
    const headers = new Headers();
    if (accessToken) headers.set("Authorization", "Bearer " + accessToken);
    if (body) headers.set("Content-Type", "application/json");
    if (accept) headers.set("Accept", accept);
    return apiFetch("/api/v1" + path, { method, headers, signal, body: body ? JSON.stringify(body) : undefined });
  }

  const originalToken = accessToken;
  let response = await send();
  if (response.status === 401 && !signal?.aborted && (accessToken !== originalToken || await restoreSession())) {
    response = await send();
  }
  if (!response.ok) throw await apiError(response);
  return response;
}

export async function request<T>(path: string, method = "GET", body?: object, signal?: AbortSignal): Promise<T> {
  const response = await authorizedFetch(path, method, body, signal);
  if (response.status === 204) return undefined as T;
  return apiJson<T>(response);
}

export async function openEventStream(path: string, signal: AbortSignal): Promise<ReadableStream<Uint8Array>> {
  const response = await authorizedFetch(path, "GET", undefined, signal, "text/event-stream");
  if (!response.body || !response.headers.get("Content-Type")?.startsWith("text/event-stream")) {
    throw new Error("Canal de eventos indisponível.");
  }
  return response.body;
}

async function apiError(response: Response): Promise<ApiError> {
  const details = await response.json().catch(() => null) as { detail?: string } | null;
  return new ApiError(response.status, details?.detail ?? "A solicitação falhou (HTTP " + response.status + ").");
}

async function apiFetch(path: string, options: RequestInit): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(path, options);
  } catch (error) {
    if (options.signal?.aborted) throw error;
    throw new ApiUnavailableError({ cause: error });
  }
  const contentType = response.headers.get("Content-Type") ?? "";
  if ([502, 503, 504].includes(response.status) || contentType.includes("text/html")
    || (response.status === 500 && !contentType.includes("json"))) {
    throw new ApiUnavailableError();
  }
  return response;
}

async function apiJson<T>(response: Response): Promise<T> {
  try {
    return (await response.json()) as T;
  } catch (error) {
    if (error instanceof SyntaxError) throw new ApiUnavailableError({ cause: error });
    throw error;
  }
}

export function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : "Erro inesperado.";
}
