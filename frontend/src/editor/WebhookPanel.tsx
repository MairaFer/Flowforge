import { useQuery, useQueryClient } from "@tanstack/react-query";
import { KeyRound, Pencil, Plus, Trash2 } from "lucide-react";
import { useState } from "react";
import type { FormEvent } from "react";
import { errorMessage, request } from "../api";
import type { Version } from "../api";

interface WebhookDraft {
  workflowId: string;
  version: number;
  triggerId: string;
  method: string;
  responseStatus: number;
  signingRequired: boolean;
  enabled: boolean;
}
interface Endpoint extends WebhookDraft { id: string }
interface Issued { endpoint: Endpoint; token: string }
interface Call { executionId: string; receivedAt: string }

export function WebhookPanel({ workspaceId, workflowId, published, canEdit, onInspect }: {
  workspaceId: string;
  workflowId: string;
  published?: Version;
  canEdit: boolean;
  onInspect: (id: string) => void;
}) {
  const base = "/workspaces/" + workspaceId + "/webhooks";
  const cache = useQueryClient();
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Endpoint | "new" | null>(null);
  const [issued, setIssued] = useState<Issued | null>(null);
  const [selected, setSelected] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");
  const hooks = useQuery({
    queryKey: ["webhooks", workspaceId, workflowId, page],
    queryFn: () => request<Endpoint[]>(base + "?workflowId=" + workflowId + "&size=10&page=" + page),
  });
  const calls = useQuery({
    queryKey: ["webhook-calls", workspaceId, selected],
    enabled: selected !== undefined,
    queryFn: () => request<Call[]>(base + "/" + selected + "/calls?size=10"),
    refetchInterval: selected ? 10_000 : false,
  });
  const triggers = published?.definition.nodes.filter((node) => node.type === "webhook").map((node) => node.id) ?? [];

  async function mutate(operation: () => Promise<unknown>) {
    setBusy(true);
    setProblem("");
    setIssued(null);
    try {
      await operation();
      setEditing(null);
      await cache.invalidateQueries({ queryKey: ["webhooks", workspaceId, workflowId] });
    } catch (error) {
      setProblem(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const existing = editing && editing !== "new" ? editing : undefined;
    const version = existing?.version ?? published?.version;
    if (!version) return;
    const fields = new FormData(event.currentTarget);
    const body: WebhookDraft = {
      workflowId, version, triggerId: existing?.triggerId ?? String(fields.get("trigger")),
      method: String(fields.get("method")), responseStatus: Number(fields.get("response")),
      signingRequired: fields.has("signing"), enabled: fields.has("enabled"),
    };
    void mutate(async () => {
      if (existing) await request<Endpoint>(base + "/" + existing.id, "PUT", body);
      else setIssued(await request<Issued>(base, "POST", body));
    });
  }

  const existing = editing && editing !== "new" ? editing : undefined;
  return <section className="schedule-panel" aria-labelledby="webhook-title">
    <div className="version-heading">
      <h2 id="webhook-title">Webhooks</h2>
      {canEdit && <button className="primary" disabled={busy || !triggers.length}
        onClick={() => setEditing("new")}><Plus size={16} /> Novo webhook</button>}
    </div>
    {canEdit && !triggers.length && <p>Publique uma versão com um gatilho webhook para criar um endpoint.</p>}
    {problem && <p role="alert" className="error-text">{problem}</p>}
    {hooks.error && <p role="alert">{errorMessage(hooks.error)}</p>}
    {hooks.isPending && <p role="status">Carregando webhooks…</p>}
    {editing && <form className="schedule-form" key={existing?.id ?? "new"} onSubmit={save}>
      <fieldset disabled={busy}>
        {existing ? <p>Versão {existing.version} · <code>{existing.triggerId}</code></p>
          : <label>Gatilho<select name="trigger" required>{triggers.map((id) => <option key={id}>{id}</option>)}</select></label>}
        <label>Método<select name="method" defaultValue={existing?.method ?? "POST"}>
          <option>POST</option><option>PUT</option><option>PATCH</option>
        </select></label>
        <label>Resposta<select name="response" defaultValue={existing?.responseStatus ?? 202}>
          <option value="202">202 · Aceita</option><option value="200">200 · Aceita</option><option value="204">204 · Sem corpo</option>
        </select></label>
        <label className="schedule-enabled"><input type="checkbox" name="signing" defaultChecked={existing?.signingRequired} />
          Exigir assinatura HMAC</label>
        <label className="schedule-enabled"><input type="checkbox" name="enabled" defaultChecked={existing?.enabled ?? true} />
          Ativar webhook</label>
        <button className="primary">Salvar webhook</button>
        <button type="button" onClick={() => setEditing(null)}>Fechar</button>
      </fieldset>
    </form>}
    {issued && <div className="schedule-row" role="status">
      <label>Token exibido uma vez<input readOnly value={issued.token} onFocus={(event) => event.currentTarget.select()} /></label>
      <button onClick={() => setIssued(null)}>Ocultar token</button>
    </div>}
    {hooks.data?.length === 0 && <p>Nenhum webhook nesta página.</p>}
    {hooks.data?.map((hook) => <div className="schedule-row" key={hook.id}>
      <div><strong>{hook.method} · versão {hook.version} · {hook.enabled ? "Ativo" : "Pausado"}</strong>
        <p><code>{window.location.origin + "/api/v1/webhook-inbox/" + hook.id}</code></p></div>
      <div className="timeline-toolbar">
        <button aria-pressed={selected === hook.id} onClick={() => setSelected(selected === hook.id ? undefined : hook.id)}>
          Chamadas
        </button>
        {canEdit && <>
          <button disabled={busy} onClick={() => setEditing(hook)}><Pencil size={15} /> Editar</button>
          <button disabled={busy} onClick={() => {
            if (window.confirm("Rotacionar o token e invalidar o anterior?")) {
              void mutate(async () => setIssued(await request<Issued>(base + "/" + hook.id + "/rotate", "POST")));
            }
          }}><KeyRound size={15} /> Rotacionar token</button>
          <button disabled={busy} aria-label="Excluir webhook" onClick={() => {
            if (window.confirm("Excluir este webhook e o registro das chamadas?")) {
              void mutate(async () => {
                await request<void>(base + "/" + hook.id, "DELETE");
                if (selected === hook.id) setSelected(undefined);
              });
            }
          }}><Trash2 size={15} /></button>
        </>}
      </div>
    </div>)}
    {(page > 0 || hooks.data?.length === 10) && <div className="pagination">
      <button disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</button>
      <button disabled={hooks.data?.length !== 10} onClick={() => setPage(page + 1)}>Próxima</button>
    </div>}
    {selected && <section aria-label="Chamadas do webhook">
      <h3>Chamadas aceitas</h3>
      {calls.error && <p role="alert">{errorMessage(calls.error)}</p>}
      {calls.isPending && <p role="status">Carregando chamadas…</p>}
      {calls.data?.length === 0 && <p>Nenhuma chamada registrada.</p>}
      {calls.data?.map((call) => <button className="history-item" key={call.executionId}
        onClick={() => onInspect(call.executionId)}>{new Date(call.receivedAt).toLocaleString("pt-BR")} · Abrir execução</button>)}
    </section>}
  </section>;
}
