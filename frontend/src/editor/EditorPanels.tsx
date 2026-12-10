import { ChevronRight, Terminal } from "lucide-react";
import { useState } from "react";
import type { ReactNode } from "react";
import { defaultNodePolicy } from "../api";
import type { Execution, ExecutionSummary, Issue, Json, NodePolicy } from "../api";
import { catalog, isKind, statusLabels } from "./canvas";
import type { CanvasNode } from "./canvas";

const issueLabels: Record<string, string> = {
  EMPTY_GRAPH: "Adicione um nó ao fluxo.", MISSING_TRIGGER: "Adicione um gatilho.",
  CYCLE: "O fluxo contém um ciclo.", DISCONNECTED_NODE: "Nó sem conexão.",
  UNREACHABLE_NODE: "Nó inalcançável a partir dos gatilhos.",
  INVALID_SOURCE_PORT: "Porta de saída inválida.", INVALID_TARGET_PORT: "Porta de entrada inválida.",
  UNKNOWN_ENDPOINT: "A conexão aponta para um nó ausente.", TRIGGER_INPUT: "Gatilhos não aceitam entradas.",
  DUPLICATE_EDGE: "Conexão duplicada.", UNKNOWN_NODE_TYPE: "Tipo de nó desconhecido.",
  MISSING_NODE_ID: "Identificador de nó ausente.", DUPLICATE_NODE_ID: "Identificador de nó duplicado.",
};

type InspectorProps = {
  selected?: CanvasNode;
  editable: boolean;
  name: string;
  description: string;
  onName: (value: string) => void;
  onDescription: (value: string) => void;
  onConfig: (key: string, value: Json) => void;
  onPolicy: (key: keyof NodePolicy, value: number) => void;
  onFieldBlur: () => void;
};

export function Inspector({ selected, editable, name, description, onName, onDescription, onConfig, onPolicy,
  onFieldBlur }: InspectorProps) {
  const kind = selected?.data.kind;
  const spec = kind && isKind(kind) ? catalog[kind] : undefined;
  const keys = kind === "if" ? ["left", "right"] : kind === "set-variable" ? ["name", "value"]
    : kind === "generate-json" ? ["value"] : [];
  const labels: Record<string, string> = { left: "Valor esquerdo", right: "Valor direito", name: "Nome da variável", value: "Valor" };
  return <aside className="inspector">
    <h2>{selected ? "Configuração do nó" : "Workflow"}</h2>
    {selected ? <>
      <strong>{spec?.title ?? kind}</strong>
      <code className="node-id">{selected.id}</code>
      {keys.length === 0 && <p>Este nó não requer configuração.</p>}
      {keys.map((key) => <ConfigField key={key} label={labels[key]} value={selected.data.config[key]}
        editable={editable} textOnly={key === "name"} onBlur={onFieldBlur} onChange={(value) => onConfig(key, value)} />)}
      {keys.some((key) => key !== "name") && <p>Use JSON ou uma expressão como <code>{"{{trigger.body.order}}"}</code>.</p>}
      <fieldset className="node-policy">
        <legend>Execução assíncrona</legend>
        <PolicyField label="Timeout (ms)" value={(selected.data.policy ?? defaultNodePolicy).timeoutMs}
          min={50} max={10000} disabled={!editable} onBlur={onFieldBlur} onChange={(value) => onPolicy("timeoutMs", value)} />
        <PolicyField label="Máximo de tentativas" value={(selected.data.policy ?? defaultNodePolicy).maxAttempts}
          min={1} max={5} disabled={!editable} onBlur={onFieldBlur} onChange={(value) => onPolicy("maxAttempts", value)} />
        <PolicyField label="Espera inicial do retry (ms)" value={(selected.data.policy ?? defaultNodePolicy).initialDelayMs}
          min={100} max={60000} disabled={!editable} onBlur={onFieldBlur}
          onChange={(value) => onPolicy("initialDelayMs", value)} />
      </fieldset>
    </> : <>
      <label>Nome<input value={name} maxLength={100} disabled={!editable} onBlur={onFieldBlur}
        onChange={(event) => onName(event.target.value)} /></label>
      <label>Descrição<textarea value={description} maxLength={1000} disabled={!editable}
        onBlur={onFieldBlur} onChange={(event) => onDescription(event.target.value)} /></label>
      <p>Selecione um nó no canvas para configurar seus dados.</p>
    </>}
  </aside>;
}

function PolicyField({ label, value, min, max, disabled, onChange, onBlur }: {
  label: string; value: number; min: number; max: number; disabled: boolean;
  onChange: (value: number) => void; onBlur: () => void;
}) {
  const [entry, setEntry] = useState<{ text: string; savedValue: number; valid: boolean }>();
  const current = entry?.savedValue === value ? entry : undefined;
  return <label>{label}
    <input type="number" min={min} max={max} step={1} aria-invalid={current?.valid === false}
      value={current?.text ?? value} disabled={disabled} onBlur={() => { setEntry(undefined); onBlur(); }}
      onChange={(event) => {
        const next = event.target.valueAsNumber;
        const valid = Number.isInteger(next) && next >= min && next <= max;
        setEntry({ text: event.target.value, savedValue: valid ? next : value, valid });
        if (valid && next !== value) onChange(next);
      }} />
    {current?.valid === false && <span className="error-text">Informe um inteiro de {min} a {max}.</span>}
  </label>;
}

function ConfigField({ label, value, editable, textOnly, onChange, onBlur }: {
  label: string; value: Json | undefined; editable: boolean; textOnly: boolean;
  onChange: (value: Json) => void; onBlur: () => void;
}) {
  const [entry, setEntry] = useState<{ text: string; value: Json }>();
  const text = entry && entry.value === value ? entry.text
    : value === undefined ? "" : textOnly && typeof value === "string" ? value : JSON.stringify(value);
  return <label>{label}<textarea value={text} disabled={!editable} spellCheck={false} onBlur={onBlur} onChange={(event) => {
    const input = event.target.value;
    let parsed: Json = input;
    if (!textOnly) {
      try { parsed = JSON.parse(input) as Json; }
      catch { /* An unquoted expression is a string. */ }
    }
    setEntry({ text: input, value: parsed });
    onChange(parsed);
  }} /></label>;
}

export function Results({ notice, problem, issues, output, selected, history, onInspect, historyPage,
  onHistoryPage, children }: {
  notice: string; problem: string; issues: Issue[]; output: Execution | null; selected?: CanvasNode;
  history: ExecutionSummary[]; onInspect: (id: string) => void; children: ReactNode;
  historyPage: number; onHistoryPage: (page: number) => void;
}) {
  const nodeResult = selected ? output?.report?.nodes[selected.id] : undefined;
  return <section className="results" aria-labelledby="results-title">
    <h2 id="results-title"><Terminal size={17} /> Execução e resultados</h2>
    {children}
    {notice && <p role="status">{notice}</p>}
    {problem && <p className="error-text" role="alert">{problem}</p>}
    {issues.length > 0 && <ul className="validation" aria-label="Erros de validação">
      {issues.map((issue, index) => <li key={index}>{issueLabels[issue.code] ?? issue.code}
        {issue.nodeId ? " Nó: " + issue.nodeId : ""}
        {issue.edgeIndex === null ? "" : " Conexão " + (issue.edgeIndex + 1) + "."}</li>)}
    </ul>}
    <div className="results-grid">
      <div>
        <h3>Execuções recentes</h3>
        {history.length === 0 && <p>Nenhuma execução registrada.</p>}
        {history.map((run) => <button className="history-item" key={run.id} onClick={() => onInspect(run.id)}>
          <span>{statusLabels[run.status]} · v{run.version} · {new Date(run.requestedAt).toLocaleString("pt-BR")}</span>
          <ChevronRight size={15} />
        </button>)}
        {(historyPage > 0 || history.length === 10) && <div className="pagination">
          <button disabled={historyPage === 0} onClick={() => onHistoryPage(historyPage - 1)}>Anterior</button>
          <button disabled={history.length < 10} onClick={() => onHistoryPage(historyPage + 1)}>Próxima</button>
        </div>}
      </div>
      {output?.report && <div>
        <h3>{nodeResult ? "Resultado do nó selecionado" : "Resultados por nó"}</h3>
        <pre>{JSON.stringify(nodeResult ?? (output.report.error ? output.report : output.report.nodes), null, 2)}</pre>
      </div>}
    </div>
  </section>;
}
