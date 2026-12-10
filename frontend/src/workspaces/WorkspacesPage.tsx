import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowRight, Boxes, Plus, Workflow as WorkflowIcon } from "lucide-react";
import { lazy, Suspense, useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { errorMessage, request, workflowStateLabels } from "../api";
import type { Workflow, WorkflowState, WorkflowSummary, Workspace } from "../api";
import { AuditPanel } from "../AuditPanel";
import { CredentialPanel } from "../CredentialPanel";
import { TemplateGallery } from "../TemplateGallery";
import { downloadWorkflowFile } from "../workflowTemplates";
import type { WorkflowFile } from "../workflowTemplates";

const DashboardPanel = lazy(() => import("../dashboard/DashboardPanel"));

export function WorkspacesPage() {
  const { workspaceId } = useParams();
  const navigate = useNavigate();
  const cache = useQueryClient();
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState(false);
  const actionInFlight = useRef(false);
  const [workspacePage, setWorkspacePage] = useState(0);
  const [workflowPage, setWorkflowPage] = useState(0);
  const [workflowSearch, setWorkflowSearch] = useState("");
  const [stateFilter, setStateFilter] = useState<WorkflowState | "">("");
  const [tagFilter, setTagFilter] = useState("");
  const [workflowSort, setWorkflowSort] = useState("UPDATED");
  const [tagEditor, setTagEditor] = useState<WorkflowSummary>();
  const [showTemplates, setShowTemplates] = useState(false);
  const [duplicate, setDuplicate] = useState<WorkflowSummary>();
  const [management, setManagement] = useState<{ workspace: string; panel: "credentials" | "audit" }>();
  const workspaces = useQuery({
    queryKey: ["workspaces", workspacePage],
    queryFn: () => request<Workspace[]>("/workspaces?page=" + workspacePage),
  });
  const workflows = useQuery({
    queryKey: ["workflows", workspaceId, workflowPage, workflowSearch, stateFilter, tagFilter, workflowSort],
    enabled: Boolean(workspaceId),
    queryFn: ({ signal }) => {
      const parameters = new URLSearchParams({ page: String(workflowPage), q: workflowSearch,
        tag: tagFilter, sort: workflowSort });
      if (stateFilter) parameters.set("state", stateFilter);
      return request<WorkflowSummary[]>("/workspaces/" + workspaceId + "/workflows?" + parameters,
        "GET", undefined, signal);
    },
  });
  const workspace = useQuery({
    queryKey: ["workspace", workspaceId], enabled: Boolean(workspaceId),
    queryFn: () => request<Workspace>("/workspaces/" + workspaceId),
  });
  const selected = workspace.data ?? workspaces.data?.find((item) => item.id === workspaceId);
  const canManageVault = selected?.role === "OWNER" || selected?.role === "ADMIN";
  const activePanel = canManageVault && management?.workspace === workspaceId ? management?.panel : undefined;

  useEffect(() => {
    setDuplicate(undefined);
    setTagEditor(undefined);
    setTagFilter("");
    setWorkflowPage(0);
  }, [workspaceId]);

  async function runAction(action: () => Promise<void>) {
    if (actionInFlight.current) return;
    actionInFlight.current = true;
    setBusy(true);
    setProblem("");
    try {
      await action();
    } catch (error) {
      setProblem(errorMessage(error));
    } finally {
      actionInFlight.current = false;
      setBusy(false);
    }
  }

  function updateWorkflow(id: string, state: WorkflowState) {
    return runAction(async () => {
      const updated = await request<Workflow>("/workflows/" + id + "/state", "PUT", { state });
      cache.setQueryData(["workflow", id], updated);
      await refreshWorkflows(updated.workspaceId);
    });
  }

  function duplicateWorkflow(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!duplicate) return;
    const name = String(new FormData(event.currentTarget).get("name"));
    return runAction(async () => {
      const copied = await request<Workflow>("/workflows/" + duplicate.id + "/duplicate", "POST", { name });
      await refreshWorkflows(copied.workspaceId);
      setDuplicate(undefined);
      navigate("/workflows/" + copied.id);
    });
  }

  async function refreshWorkflows(workspaceId: string) {
    await Promise.all([
      cache.invalidateQueries({ queryKey: ["workflows", workspaceId] }),
      cache.invalidateQueries({ queryKey: ["dashboard", workspaceId] }),
    ]);
  }

  function saveTags(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!tagEditor) return;
    const tags = String(new FormData(event.currentTarget).get("tags")).split(",").map((tag) => tag.trim()).filter(Boolean);
    return runAction(async () => {
      const updated = await request<Workflow>("/workflows/" + tagEditor.id + "/tags", "PUT", { tags });
      cache.setQueryData(["workflow", updated.id], updated);
      await refreshWorkflows(updated.workspaceId);
      setTagEditor(undefined);
    });
  }

  function importWorkflow(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!workspaceId) return;
    const file = new FormData(event.currentTarget).get("file");
    return runAction(async () => {
      if (!(file instanceof File) || !file.size || file.size > 256 * 1024) {
        throw new Error("Selecione um arquivo JSON de até 256 KiB.");
      }
      let contents: unknown;
      try {
        contents = JSON.parse(await file.text());
      } catch {
        throw new Error("O arquivo precisa conter JSON válido.");
      }
      if (contents === null || typeof contents !== "object" || Array.isArray(contents)) {
        throw new Error("O arquivo precisa conter um objeto de workflow.");
      }
      await createFromFile(workspaceId, contents);
    });
  }

  async function createFromFile(workspaceId: string, file: object) {
    const imported = await request<Workflow>("/workspaces/" + workspaceId + "/workflows/import", "POST", file);
    await refreshWorkflows(imported.workspaceId);
    navigate("/workflows/" + imported.id);
  }

  function importTemplate(file: WorkflowFile) {
    if (!workspaceId) return;
    return runAction(() => createFromFile(workspaceId, file));
  }

  function exportWorkflow(id: string) {
    return runAction(async () => {
      const file = await request<WorkflowFile>("/workflows/" + id + "/export");
      downloadWorkflowFile(file, "workflow-" + id + ".json");
    });
  }

  function create(event: FormEvent<HTMLFormElement>, kind: "workspace" | "workflow") {
    event.preventDefault();
    const form = event.currentTarget;
    const name = String(new FormData(form).get("name"));
    return runAction(async () => {
      if (kind === "workspace") {
        const created = await request<Workspace>("/workspaces", "POST", { name });
        setWorkspacePage(0);
        setWorkflowPage(0);
        await cache.invalidateQueries({ queryKey: ["workspaces"] });
        navigate("/workspaces/" + created.id);
      } else if (workspaceId) {
        const created = await request<Workflow>("/workspaces/" + workspaceId + "/workflows", "POST", { name });
        await refreshWorkflows(created.workspaceId);
        navigate("/workflows/" + created.id);
      }
      form.reset();
    });
  }

  return <main className="directory">
    <aside className="directory-nav">
      <h2><Boxes size={19} /> Workspaces</h2>
      {workspaces.isPending && <p role="status">Carregando…</p>}
      {workspaces.error && <p role="alert">{errorMessage(workspaces.error)}</p>}
      {workspaces.data?.map((workspace) => <Link key={workspace.id}
        aria-current={workspace.id === workspaceId ? "page" : undefined}
        onClick={() => { setWorkflowPage(0); setDuplicate(undefined); }} to={"/workspaces/" + workspace.id}>{workspace.name}</Link>)}
      <Pages page={workspacePage} hasNext={workspaces.data?.length === 25} onChange={setWorkspacePage} />
      <form onSubmit={(event) => void create(event, "workspace")}>
        <label>Novo workspace<input name="name" required maxLength={100} /></label>
        <button disabled={busy}><Plus size={16} /> Criar workspace</button>
      </form>
    </aside>
    <section className="directory-main">
      <h1>{selected?.name ?? "Workflows"}</h1>
      {problem && <p className="error-text" role="alert">{problem}</p>}
      {!workspaceId && <p>Selecione ou crie um workspace para começar.</p>}
      {workspaceId && <>
        <div className="workspace-tools">
          <button aria-pressed={!activePanel} onClick={() => setManagement(undefined)}>Visão geral</button>
          {canManageVault && <>
          <button aria-expanded={activePanel === "credentials"} onClick={() =>
            setManagement(activePanel === "credentials" ? undefined : { workspace: workspaceId, panel: "credentials" })}>
            Credenciais
          </button>
          <button aria-expanded={activePanel === "audit"} onClick={() =>
            setManagement(activePanel === "audit" ? undefined : { workspace: workspaceId, panel: "audit" })}>Auditoria</button>
          </>}
        </div>
        {!activePanel && <Suspense fallback={<p role="status">Carregando dashboard…</p>}>
          <DashboardPanel key={workspaceId} workspaceId={workspaceId}
            onAudit={() => setManagement({ workspace: workspaceId, panel: "audit" })} />
        </Suspense>}
        {canManageVault && activePanel === "credentials" && <CredentialPanel key={workspaceId} workspaceId={workspaceId} />}
        {canManageVault && activePanel === "audit" && <AuditPanel key={workspaceId} workspaceId={workspaceId} />}
        {selected?.role !== "VIEWER" && <form className="create-workflow"
          onSubmit={(event) => void create(event, "workflow")}>
          <label>Novo workflow<input name="name" required maxLength={100} /></label>
          <button className="primary" disabled={busy}><Plus size={16} /> Criar workflow</button>
        </form>}
        {selected?.role && selected.role !== "VIEWER" && <form className="create-workflow"
          onSubmit={(event) => void importWorkflow(event)}>
          <label>Arquivo do workflow<input name="file" type="file" accept=".json,application/json" required /></label>
          <button disabled={busy}>Importar JSON</button>
        </form>}
        <button aria-expanded={showTemplates} onClick={() => setShowTemplates(!showTemplates)}>
          {showTemplates ? "Ocultar templates" : "Explorar templates"}
        </button>
        {showTemplates && <TemplateGallery busy={busy}
          onImport={selected?.role && selected.role !== "VIEWER" ? (file) => void importTemplate(file) : undefined} />}
        <div className="workflow-filters">
          <label>Buscar workflows<input type="search" maxLength={100} value={workflowSearch} onChange={(event) => {
            setWorkflowSearch(event.target.value); setWorkflowPage(0);
          }} /></label>
          <label>Estado<select value={stateFilter} onChange={(event) => {
            setStateFilter(event.target.value as WorkflowState | ""); setWorkflowPage(0);
          }}>
            <option value="">Todos os estados</option>
            {Object.entries(workflowStateLabels).map(([state, label]) => <option key={state} value={state}>{label}</option>)}
          </select></label>
          <label>Tag<input type="search" maxLength={32} value={tagFilter} onChange={(event) => {
            setTagFilter(event.target.value); setWorkflowPage(0);
          }} /></label>
          <label>Ordenar por<select value={workflowSort} onChange={(event) => {
            setWorkflowSort(event.target.value); setWorkflowPage(0);
          }}><option value="UPDATED">Atualização recente</option><option value="NAME">Nome</option></select></label>
        </div>
        {tagEditor && selected?.role && selected.role !== "VIEWER" && <form className="create-workflow"
          key={tagEditor.id} onSubmit={(event) => void saveTags(event)}>
          <label>Tags de {tagEditor.name}, separadas por vírgula<input name="tags"
            defaultValue={tagEditor.tags.join(", ")} /></label>
          <button className="primary" disabled={busy}>Salvar tags</button>
          <button type="button" disabled={busy} onClick={() => setTagEditor(undefined)}>Fechar</button>
        </form>}
        {duplicate && selected?.role && selected.role !== "VIEWER" && <form className="create-workflow"
          key={duplicate.id} onSubmit={(event) => void duplicateWorkflow(event)}>
          <label>Nome da cópia<input name="name" required maxLength={100}
            defaultValue={duplicate.name.slice(0, 92) + " — cópia"} /></label>
          <button className="primary" disabled={busy}>Criar cópia</button>
          <button type="button" disabled={busy} onClick={() => setDuplicate(undefined)}>Fechar</button>
        </form>}
        {workflows.isPending && <p role="status">Carregando workflows…</p>}
        {workflows.error && <p role="alert">{errorMessage(workflows.error)}</p>}
        {workflows.data?.length === 0 && <p>Nenhum workflow nesta página.</p>}
        <div className="workflow-list">
          {workflows.data?.map((workflow) => <div className="workflow-row" key={workflow.id}>
            <Link to={"/workflows/" + workflow.id}>
              <WorkflowIcon size={19} /><span>{workflow.name}<small>{workflowStateLabels[workflow.state]}
                {" · Rascunho r" + workflow.draftRevision}</small>
                {workflow.tags.length > 0 && <small>{workflow.tags.join(" · ")}</small>}</span><ArrowRight size={16} />
            </Link>
            <div className="workflow-row-actions">
              {selected?.role && selected.role !== "VIEWER" && <>
                {workflow.state === "ARCHIVED" ? <button disabled={busy}
                  onClick={() => void updateWorkflow(workflow.id, "INACTIVE")}>Desarquivar</button> : <>
                  <button disabled={busy || !workflow.published}
                    title={workflow.published ? undefined : "Publique uma versão primeiro"}
                    onClick={() => void updateWorkflow(workflow.id, workflow.state === "ACTIVE" ? "INACTIVE" : "ACTIVE")}>
                    {workflow.state === "ACTIVE" ? "Desativar" : "Ativar"}</button>
                  <button disabled={busy} onClick={() => void updateWorkflow(workflow.id, "ARCHIVED")}>Arquivar</button>
                </>}
                <button disabled={busy} onClick={() => setDuplicate(workflow)}>Duplicar</button>
                <button disabled={busy} onClick={() => setTagEditor(workflow)}>Editar tags</button>
              </>}
              <button disabled={busy} onClick={() => void exportWorkflow(workflow.id)}>Exportar JSON</button>
            </div>
          </div>)}
        </div>
        <Pages page={workflowPage} hasNext={workflows.data?.length === 25} onChange={setWorkflowPage} />
      </>}
    </section>
  </main>;
}

function Pages({ page, hasNext, onChange }: { page: number; hasNext: boolean; onChange: (page: number) => void }) {
  if (page === 0 && !hasNext) return null;
  return <div className="pagination">
    <button disabled={page === 0} onClick={() => onChange(page - 1)}>Anterior</button>
    <button disabled={!hasNext} onClick={() => onChange(page + 1)}>Próxima</button>
  </div>;
}
