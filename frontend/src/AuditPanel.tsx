import { useInfiniteQuery } from "@tanstack/react-query";
import { ListChecks } from "lucide-react";
import { useState } from "react";
import { errorMessage, request } from "./api";

const categories = {
  workspace: "Workspace", member: "Membros", invitation: "Convites", workflow: "Workflows",
  execution: "Execuções", schedule: "Agendamentos", webhook: "Webhooks", credential: "Credenciais",
};

const actions: Record<string, string> = {
  "workspace.created": "Workspace criado", "workspace.updated": "Workspace atualizado",
  "member.role_changed": "Papel alterado", "member.removed": "Membro removido",
  "invitation.created": "Convite criado", "invitation.revoked": "Convite revogado", "invitation.accepted": "Convite aceito",
  "workflow.created": "Workflow criado", "workflow.updated": "Rascunho atualizado",
  "workflow.published": "Versão publicada", "workflow.restored": "Versão restaurada",
  "workflow.duplicated": "Workflow duplicado", "workflow.activated": "Workflow ativado",
  "workflow.deactivated": "Workflow desativado", "workflow.archived": "Workflow arquivado",
  "workflow.unarchived": "Workflow desarquivado",
  "execution.requested": "Execução solicitada", "execution.replayed": "Reexecução solicitada",
  "execution.cancel_requested": "Cancelamento solicitado",
  "schedule.created": "Agendamento criado", "schedule.updated": "Agendamento atualizado",
  "schedule.deleted": "Agendamento excluído",
  "webhook.created": "Webhook criado", "webhook.updated": "Webhook atualizado",
  "webhook.rotated": "Token de webhook rotacionado", "webhook.deleted": "Webhook excluído",
  "credential.created": "Credencial criada", "credential.renamed": "Credencial renomeada",
  "credential.replaced": "Valores da credencial substituídos", "credential.rekeyed": "Credencial recifrada",
  "credential.deleted": "Credencial excluída",
};

export function auditActionLabel(action: string) {
  return actions[action] ?? action;
}

interface AuditPage {
  events: { id: string; actorId: string | null; actorName: string | null; action: string; resourceId: string;
    createdAt: string; details: { previousRole: string | null; newRole: string | null; version: number | null } }[];
  nextBefore: string | null;
}

export function AuditPanel({ workspaceId }: { workspaceId: string }) {
  const [category, setCategory] = useState("");
  const events = useInfiniteQuery({
    queryKey: ["audit", workspaceId, category],
    initialPageParam: null as string | null,
    queryFn: ({ pageParam, signal }) => {
      const parameters = new URLSearchParams({ size: "25" });
      if (category) parameters.set("category", category);
      if (pageParam) parameters.set("before", pageParam);
      return request<AuditPage>("/workspaces/" + workspaceId + "/audit?" + parameters, "GET", undefined, signal);
    },
    getNextPageParam: (page) => page.nextBefore,
  });
  const entries = events.data?.pages.flatMap((page) => page.events) ?? [];

  return <section className="credential-panel audit-panel" aria-labelledby="audit-title">
    <div className="version-heading">
      <h2 id="audit-title"><ListChecks size={17} /> Auditoria</h2>
      <label>Categoria<select value={category} onChange={(event) => setCategory(event.target.value)}>
        <option value="">Todas as categorias</option>
        {Object.entries(categories).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
      </select></label>
    </div>
    {events.isPending && <p role="status">Carregando eventos…</p>}
    {events.error && <p role="alert" className="error-text">{errorMessage(events.error)}</p>}
    {events.isSuccess && entries.length === 0 && <p>Nenhum evento nesta categoria.</p>}
    {entries.length > 0 && <div className="audit-table">
      <table aria-label="Eventos de auditoria">
        <thead><tr><th scope="col">Data</th><th scope="col">Ação</th><th scope="col">Autor</th><th scope="col">Recurso</th></tr></thead>
        <tbody>{entries.map((event) => <tr key={event.id}>
          <td><time dateTime={event.createdAt}>{new Date(event.createdAt).toLocaleString("pt-BR")}</time></td>
          <td>{auditActionLabel(event.action)}
            {event.details.version ? " · v" + event.details.version : ""}
            {event.details.previousRole && event.details.newRole
              ? " · " + event.details.previousRole + " → " + event.details.newRole : ""}</td>
          <td>{event.actorName ?? event.actorId ?? "Conta indisponível"}</td>
          <td><code>{event.resourceId}</code></td>
        </tr>)}</tbody>
      </table>
    </div>}
    {events.hasNextPage && <button disabled={events.isFetchingNextPage}
      onClick={() => void events.fetchNextPage()}>Carregar eventos anteriores</button>}
  </section>;
}
