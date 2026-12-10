import { useQuery, useQueryClient } from "@tanstack/react-query";
import { addEdge, applyEdgeChanges, applyNodeChanges, Background, Controls, MiniMap, ReactFlow, ReactFlowProvider, useReactFlow } from "@xyflow/react";
import type { Connection, Edge, EdgeChange, NodeChange, XYPosition } from "@xyflow/react";
import { ArrowLeft, Check, CirclePlay, ClipboardPaste, Copy, GitBranch, LayoutGrid, Plus, Redo2, Save, Send, Undo2, Workflow as WorkflowIcon } from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { DragEvent, KeyboardEvent } from "react";
import { useBlocker, useNavigate, useParams, useSearchParams } from "react-router-dom";
import { ApiError, defaultNodePolicy, errorMessage, request, workflowStateLabels } from "../api";
import type { CanvasGroup, Definition, Execution, ExecutionProgress, ExecutionSummary, Issue, Json, NodePolicy,
  Version, VersionSummary, Workflow, Workspace } from "../api";
import { catalog, fromCanvas, isKind, nodeTypes, statusLabels, toCanvas } from "./canvas";
import type { CanvasNode, Kind } from "./canvas";
import { Inspector, Results } from "./EditorPanels";
import { VersionHistory } from "./VersionHistory";
import { draftFrom, serializeDraft, useDraft } from "./useDraft";
import { useDraftSave } from "./useDraftSave";
import { cloneSelection, copySelection, layoutNodes, pruneGroups } from "./graphOperations";
import { GroupControls, GroupFrames } from "./GroupFrames";
import { useGraphValidation } from "./useGraphValidation";
import { isActive, useExecutionStream } from "./useExecutionStream";
import { ExecutionTimeline } from "./ExecutionTimeline";
import { SchedulePanel } from "./SchedulePanel";
import { WebhookPanel } from "./WebhookPanel";

export function EditorPage() {
  const { workflowId } = useParams();
  const [parameters] = useSearchParams();
  const linkedExecution = parameters.get("execution");
  const workflow = useQuery({
    queryKey: ["workflow", workflowId],
    queryFn: () => request<Workflow>("/workflows/" + workflowId),
  });
  const workspace = useQuery({
    queryKey: ["workspace", workflow.data?.workspaceId], enabled: Boolean(workflow.data),
    queryFn: () => request<Workspace>("/workspaces/" + workflow.data?.workspaceId),
  });

  if (workflow.error || workspace.error) return <main className="center" role="alert">
    {errorMessage(workflow.error ?? workspace.error)}
  </main>;
  if (!workflow.data || !workspace.data) return <main className="center" role="status">Carregando editor…</main>;
  return <ReactFlowProvider key={workflow.data.id}>
    <Editor initial={workflow.data} canEdit={workspace.data.role !== "VIEWER"} linkedExecution={linkedExecution} />
  </ReactFlowProvider>;
}

function Editor({ initial, canEdit, linkedExecution }: { initial: Workflow; canEdit: boolean; linkedExecution: string | null }) {
  const cache = useQueryClient();
  const navigate = useNavigate();
  const flow = useReactFlow<CanvasNode, Edge>();
  const edits = useDraft(initial);
  const { name, description, nodes, edges, groups } = edits.draft;
  const validGroupNames = groups.every((group) => Boolean(group.name.trim()));
  const validMetadata = Boolean(name.trim()) && validGroupNames;
  const body = useMemo(() => serializeDraft(edits.draft), [edits.draft]);
  const [initialSaved] = useState(() => ({ revision: initial.draftRevision, body: serializeDraft(draftFrom(initial)) }));
  const [busy, setBusy] = useState(false);
  const busyRef = useRef(false);
  const [dragging, setDragging] = useState(false);
  const dragActive = useRef(false);
  const [showVersions, setShowVersions] = useState(false);
  const [showSchedules, setShowSchedules] = useState(false);
  const [showWebhooks, setShowWebhooks] = useState(false);
  const [clipboard, setClipboard] = useState<Definition | null>(null);
  const pasteOffset = useRef(0);
  const [notice, setNotice] = useState("");
  const [problem, setProblem] = useState("");
  const [serverConflict, setServerConflict] = useState(false);
  const [issues, setIssues] = useState<Issue[]>([]);
  const [inspected, setOutput] = useState<Execution | null>(null);
  const [historyPage, setHistoryPage] = useState(0);
  const [search, setSearch] = useState("");
  const [trigger, setTrigger] = useState("");
  const [payload, setPayload] = useState('{"body":{}}');
  const base = "/workflows/" + initial.id;
  const canEditDraft = canEdit && initial.state !== "ARCHIVED";
  const canRun = canEdit && initial.state === "ACTIVE" && !busy;
  const linked = useQuery({
    queryKey: ["execution", initial.id, linkedExecution],
    enabled: Boolean(!inspected && linkedExecution),
    queryFn: ({ signal }) => request<Execution>(base + "/executions/" + encodeURIComponent(linkedExecution ?? ""),
      "GET", undefined, signal),
  });
  const output = inspected ?? linked.data ?? null;
  const onSaved = useCallback((workflow: Workflow) => {
    cache.setQueryData(["workflow", workflow.id], workflow);
    void cache.invalidateQueries({ queryKey: ["workflows", workflow.workspaceId] });
  }, [cache]);
  const persistence = useDraftSave(base, initialSaved, body,
    canEditDraft && !busy && !dragging && !serverConflict && validMetadata, onSaved);
  const { dirty, saving, failure } = persistence;
  const conflicted = serverConflict || Boolean(failure?.conflict);
  const revision = persistence.saved.revision;
  const navigation = useBlocker(dirty);
  const latest = useQuery({
    queryKey: ["versions", initial.id],
    queryFn: async () => (await request<VersionSummary[]>(base + "/versions?size=1"))[0] ?? null,
  });
  const version = useQuery({
    queryKey: ["version", initial.id, latest.data?.version], enabled: Boolean(latest.data),
    queryFn: () => request<Version>(base + "/versions/" + latest.data?.version),
  });
  const history = useQuery({
    queryKey: ["executions", initial.id, historyPage],
    queryFn: () => request<ExecutionSummary[]>(base + "/executions?size=10&page=" + historyPage),
    refetchInterval: (query) => query.state.data?.some((run) => isActive(run.status)) ? 2000 : false,
  });
  const executionPath = output && isActive(output.status) ? base + "/executions/" + output.id : undefined;
  const stream = useExecutionStream(executionPath ? executionPath + "/events" : undefined);
  const streamedStatus = stream?.snapshot?.status;
  const progress = useQuery({
    queryKey: ["execution", initial.id, output?.id],
    enabled: Boolean(output && isActive(output.status)),
    queryFn: () => request<Execution>(base + "/executions/" + output?.id),
    refetchInterval: (query) => !stream?.connected && (!query.state.data || isActive(query.state.data.status))
      ? 1500 : false,
  });
  const visibleOutput = output && isActive(output.status) ? progress.data ?? output : output;
  const displayStatus = visibleOutput && (isActive(visibleOutput.status)
    ? streamedStatus ?? visibleOutput.status : visibleOutput.status);
  const running = Boolean(displayStatus && isActive(displayStatus));
  const progressKey = ["execution-progress", initial.id, visibleOutput?.id];
  const nodeProgress = useQuery({
    queryKey: progressKey,
    enabled: running && !stream?.connected,
    queryFn: () => request<ExecutionProgress>(base + "/executions/" + visibleOutput?.id + "/progress"),
    refetchInterval: running && !stream?.connected ? 1000 : false,
  });
  const liveProgress = stream?.connected ? stream.snapshot : nodeProgress.data ?? stream?.snapshot;
  const cancellationRequested = Boolean(nodeProgress.data?.cancellationRequested || stream?.snapshot?.cancellationRequested);
  const liveStatuses = new Map(running ? liveProgress?.nodes.map((entry) => [entry.nodeId, entry.status]) : []);
  const selected = nodes.find((node) => node.selected);
  const triggers = version.data?.definition.nodes.filter((node) => node.type === "manual") ?? [];
  const triggerId = triggers.some((node) => node.id === trigger) ? trigger : triggers[0]?.id;
  const editable = canEditDraft && !busy;
  const definition = useMemo(() => fromCanvas(nodes, edges, groups), [nodes, edges, groups]);
  const graph = useMemo(() => JSON.stringify(definition), [definition]);
  const liveValidation = useGraphValidation(base + "/validate", graph, !dragging && !busy && validGroupNames);
  const selectedIds = nodes.filter((node) => node.selected).map((node) => node.id);
  const hasSelection = selectedIds.length > 0;

  useEffect(() => {
    if (!output || !streamedStatus || isActive(streamedStatus)) return;
    void cache.invalidateQueries({ queryKey: ["execution", initial.id, output.id] });
    void cache.invalidateQueries({ queryKey: ["executions", initial.id] });
  }, [cache, initial.id, output, streamedStatus]);

  useEffect(() => {
    if (!dirty) return;
    function warn(event: BeforeUnloadEvent) {
      event.preventDefault();
      event.returnValue = "";
    }
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [dirty]);

  useEffect(() => {
    if (navigation.state !== "blocked") return;
    if (window.confirm("Sair sem salvar o rascunho?")) navigation.proceed();
    else navigation.reset();
  }, [navigation]);

  function changed() {
    setIssues([]);
    setNotice("");
  }

  function addNode(kind: Kind, position?: XYPosition) {
    if (!editable || nodes.length >= 500) return;
    const id = kind + "-" + crypto.randomUUID();
    edits.edit((draft) => ({ ...draft, nodes: [...draft.nodes.map((node) => ({ ...node, selected: false })), {
      id, type: "automation", position: position ?? { x: 40 + nodes.length % 3 * 210, y: 45 + Math.floor(nodes.length / 3) * 115 },
      data: { kind, config: {} }, selected: true,
    }] }));
    changed();
  }

  function drop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault();
    const kind = event.dataTransfer.getData("application/flowforge-node");
    if (isKind(kind)) addNode(kind, flow.screenToFlowPosition({ x: event.clientX, y: event.clientY }));
  }

  function changeNodes(changes: NodeChange<CanvasNode>[]) {
    const positionChanged = editable && changes.some((change) => change.type === "position" && change.position);
    const allowed = changes.filter((change) => change.type === "select" || change.type === "dimensions"
      || (editable && change.type === "position"));
    if (!allowed.length) return;
    const apply = (draft: typeof edits.draft) => ({ ...draft, nodes: applyNodeChanges(allowed, draft.nodes) });
    if (positionChanged) {
      edits.edit(apply, dragActive.current ? "drag" : undefined);
      changed();
    } else edits.transient(apply);
  }

  function changeEdges(changes: EdgeChange<Edge>[]) {
    const selection = changes.filter((change) => change.type === "select");
    if (selection.length) edits.transient((draft) => ({ ...draft, edges: applyEdgeChanges(selection, draft.edges) }));
  }

  function deleteElements(deleted: { nodes: CanvasNode[]; edges: Edge[] }) {
    if (!editable) return;
    const nodeIds = new Set(deleted.nodes.map((node) => node.id));
    const edgeIds = new Set(deleted.edges.map((edge) => edge.id));
    edits.edit((draft) => ({
      ...draft, nodes: draft.nodes.filter((node) => !nodeIds.has(node.id)),
      edges: draft.edges.filter((edge) => !edgeIds.has(edge.id) && !nodeIds.has(edge.source) && !nodeIds.has(edge.target)),
      groups: pruneGroups(draft.groups, nodeIds),
    }));
    changed();
  }

  function connect(connection: Connection) {
    if (!editable || edges.length >= 2000 || connection.source === connection.target) return;
    edits.edit((draft) => ({ ...draft, edges: addEdge(connection, draft.edges) }));
    changed();
  }

  function editConfig(key: string, value: Json) {
    if (!selected || !editable) return;
    edits.edit((draft) => ({ ...draft, nodes: draft.nodes.map((node) => node.id === selected.id
      ? { ...node, data: { ...node.data, config: { ...node.data.config, [key]: value } } } : node) }),
    selected.id + "/" + key);
    changed();
  }

  function editPolicy(key: keyof NodePolicy, value: number) {
    if (!selected || !editable) return;
    edits.edit((draft) => ({ ...draft, nodes: draft.nodes.map((node) => node.id === selected.id
      ? { ...node, data: { ...node.data, policy: { ...(node.data.policy ?? defaultNodePolicy), [key]: value } } }
      : node) }), selected.id + "/policy/" + key);
    changed();
  }

  async function action(callback: () => Promise<void>, draftConflict = false) {
    if (busyRef.current) return;
    busyRef.current = true;
    setProblem("");
    setNotice("");
    setBusy(true);
    try { await callback(); }
    catch (error) {
      if (draftConflict && error instanceof ApiError && error.status === 409) {
        setServerConflict(true);
        setProblem("O rascunho mudou em outra sessão. Carregue a revisão do servidor para continuar.");
      } else setProblem(errorMessage(error));
    }
    finally { busyRef.current = false; setBusy(false); }
  }

  function applyServerDraft(workflow: Workflow, keepHistory = false) {
    const restored = draftFrom(workflow);
    if (keepHistory) edits.edit(() => restored);
    else edits.reset(restored);
    persistence.accept(workflow, serializeDraft(restored));
    setServerConflict(false);
    setIssues([]);
  }

  function restoreVersion(versionNumber: number) {
    if (dirty && !window.confirm("Substituir as alterações locais por esta versão?")) return;
    void action(async () => {
      const expectedRevision = await persistence.settle();
      const restored = await request<Workflow>(base + "/versions/" + versionNumber + "/restore", "POST", { expectedRevision });
      applyServerDraft(restored, true);
      setNotice("Versão " + versionNumber + " restaurada no rascunho.");
    }, true);
  }

  function inspectExecution(id: string) {
    void action(async () => { setOutput(await request<Execution>(base + "/executions/" + id)); });
  }

  function replayExecution(id: string) {
    void action(async () => {
      const replayed = await request<Execution>(base + "/executions/" + id + "/retry", "POST");
      setHistoryPage(0);
      setOutput(replayed);
      await cache.invalidateQueries({ queryKey: ["executions", initial.id] });
      setNotice("Reexecução adicionada à fila.");
    });
  }

  function reloadDraft() {
    if (dirty && !window.confirm("Descartar as alterações locais e carregar o rascunho do servidor?")) return;
    void action(async () => {
      await persistence.settle();
      applyServerDraft(await request<Workflow>(base));
      setNotice("Rascunho do servidor carregado.");
    });
  }

  function downloadDraft() {
    const url = URL.createObjectURL(new Blob([body], { type: "application/json" }));
    const link = document.createElement("a");
    link.href = url;
    link.download = "flowforge-rascunho-" + initial.id + ".json";
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function startDrag() {
    edits.endGroup();
    dragActive.current = true;
    setDragging(true);
  }

  function stopDrag() {
    dragActive.current = false;
    setDragging(false);
    edits.endGroup();
  }

  function moveHistory(direction: "undo" | "redo") {
    edits[direction]();
    changed();
  }

  function selection() {
    return copySelection(definition, new Set(selectedIds));
  }

  function copyNodes() {
    const copied = selection();
    if (!copied.nodes.length) return;
    pasteOffset.current = 0;
    setClipboard(copied);
    setNotice(copied.nodes.length + " nó(s) copiado(s).");
  }

  function insertNodes(copied: Definition | null, offset: number) {
    if (!editable || dragging || !copied?.nodes.length) return;
    if (nodes.length + copied.nodes.length > 500 || edges.length + copied.edges.length > 2000) {
      setProblem("A cópia excede o limite de nós ou conexões.");
      return;
    }
    const cloned = cloneSelection(copied, () => "canvas-" + crypto.randomUUID(), offset);
    const appended = toCanvas(cloned);
    edits.edit((draft) => ({
      ...draft,
      nodes: [...draft.nodes.map((node) => ({ ...node, selected: false })),
        ...appended.nodes.map((node) => ({ ...node, selected: true }))],
      edges: [...draft.edges, ...appended.edges],
      groups: [...draft.groups, ...(cloned.groups ?? [])],
    }));
    changed();
  }

  function pasteNodes() {
    pasteOffset.current += 30;
    insertNodes(clipboard, pasteOffset.current);
  }

  function organize() {
    const layout = new Map(layoutNodes(definition).map((node) => [node.id, node.position]));
    edits.edit((draft) => ({
      ...draft,
      nodes: draft.nodes.map((node) => ({ ...node, position: layout.get(node.id) ?? node.position })),
    }));
    changed();
    requestAnimationFrame(() => { void flow.fitView({ duration: 0 }); });
  }

  function groupNodes() {
    if (!editable || selectedIds.length < 2) return;
    const group = { id: "group-" + crypto.randomUUID(), name: "Grupo", members: selectedIds };
    edits.edit((draft) => ({ ...draft, groups: [...pruneGroups(draft.groups, new Set(selectedIds)), group] }));
    changed();
  }

  function selectGroup(group: CanvasGroup) {
    const ids = new Set(group.members);
    edits.transient((draft) => ({
      ...draft, nodes: draft.nodes.map((node) => ({ ...node, selected: ids.has(node.id) })),
      edges: draft.edges.map((edge) => ({ ...edge, selected: false })),
    }));
  }

  function renameGroup(id: string, groupName: string) {
    edits.edit((draft) => ({
      ...draft, groups: draft.groups.map((group) => group.id === id ? { ...group, name: groupName } : group),
    }), "group/" + id);
    changed();
  }

  function ungroup(id: string) {
    edits.edit((draft) => ({ ...draft, groups: draft.groups.filter((group) => group.id !== id) }));
    changed();
  }

  function keyboard(event: KeyboardEvent<HTMLElement>) {
    if (!editable || dragging || !(event.ctrlKey || event.metaKey) || event.altKey) return;
    if (event.target instanceof HTMLElement && event.target.closest("input, textarea, select, [contenteditable=true]")) return;
    const key = event.key.toLowerCase();
    if (key === "c" && hasSelection) {
      event.preventDefault();
      copyNodes();
      return;
    }
    if (key === "v" && clipboard) {
      event.preventDefault();
      pasteNodes();
      return;
    }
    if (key === "d" && hasSelection) {
      event.preventDefault();
      insertNodes(selection(), 30);
      return;
    }
    if (key !== "z" && key !== "y") return;
    event.preventDefault();
    moveHistory(key === "y" || event.shiftKey ? "redo" : "undo");
  }

  async function validateDraft() {
    const result = await request<{ valid: boolean; issues: Issue[] }>(base + "/validate", "POST", definition);
    setIssues(result.issues);
    setNotice(result.valid ? "Grafo válido." : "");
    return result.valid;
  }

  return <main className="editor" onKeyDown={keyboard}>
    <header className="editor-bar">
      <button className="icon-button" aria-label="Voltar ao workspace"
        onClick={() => navigate("/workspaces/" + initial.workspaceId)}><ArrowLeft size={19} /></button>
      <span className="workflow-title"><WorkflowIcon size={19} /><strong>{name}</strong></span>
      <span className="tag" role="status">{saving ? "Salvando…" : dirty ? "Alterações não salvas" : "Rascunho r" + revision}</span>
      <span className="tag">{workflowStateLabels[initial.state]}</span>
      <span className="tag published"><GitBranch size={13} />{latest.data ? "Versão " + latest.data.version : "Sem publicação"}</span>
      {liveValidation?.validation && <span className="tag">
        {liveValidation.validation.valid ? "Grafo válido" : liveValidation.validation.issues.length + " problema(s) no grafo"}
      </span>}
      <div className="editor-actions">
        <button className="icon-button" title="Desfazer (Ctrl+Z)" aria-label="Desfazer" disabled={!editable || dragging || !edits.canUndo}
          onClick={() => moveHistory("undo")}><Undo2 size={17} /></button>
        <button className="icon-button" title="Refazer (Ctrl+Shift+Z)" aria-label="Refazer" disabled={!editable || dragging || !edits.canRedo}
          onClick={() => moveHistory("redo")}><Redo2 size={17} /></button>
        <button aria-expanded={showVersions} onClick={() => setShowVersions(!showVersions)}><GitBranch size={16} /> Versões</button>
        <button aria-expanded={showSchedules} onClick={() => setShowSchedules(!showSchedules)}>Agendamentos</button>
        <button aria-expanded={showWebhooks} onClick={() => setShowWebhooks(!showWebhooks)}>Webhooks</button>
        {conflicted && <>
          <button onClick={downloadDraft}>Baixar rascunho local</button>
          <button disabled={busy} onClick={reloadDraft}>Recarregar rascunho</button>
        </>}
        <button disabled={busy || dragging || !validGroupNames} onClick={() => void action(async () => { await validateDraft(); })}>
          <Check size={16} /> Validar</button>
        <button disabled={!editable || !dirty || saving || dragging || !validMetadata || conflicted}
          onClick={() => void action(async () => { await persistence.save(body); setNotice("Rascunho salvo."); }, true)}>
          <Save size={16} /> Salvar</button>
        <button className="primary" disabled={!editable || dragging || !validMetadata || conflicted} onClick={() => void action(async () => {
          const expectedRevision = await persistence.save(body);
          if (!await validateDraft()) return;
          const created = await request<Version>(base + "/publish", "POST", { expectedRevision });
          await Promise.all([
            cache.invalidateQueries({ queryKey: ["versions", initial.id] }),
            cache.invalidateQueries({ queryKey: ["workflow", initial.id] }),
            cache.invalidateQueries({ queryKey: ["workflows", initial.workspaceId] }),
            cache.invalidateQueries({ queryKey: ["dashboard", initial.workspaceId] }),
          ]);
          setNotice("Versão " + created.version + " publicada.");
        }, true)}><Send size={16} /> Publicar</button>
      </div>
    </header>
    {showVersions && <VersionHistory workflowId={initial.id} canRestore={editable && !dragging && !conflicted}
      onRestore={restoreVersion} />}
    {showSchedules && <SchedulePanel workspaceId={initial.workspaceId} workflowId={initial.id}
      published={version.data} canEdit={canEdit} onInspect={inspectExecution} />}
    {showWebhooks && <WebhookPanel workspaceId={initial.workspaceId} workflowId={initial.id}
      published={version.data} canEdit={canEdit} onInspect={inspectExecution} />}
    <div className="editor-layout">
      <aside className="library">
        <h2>Biblioteca de nós</h2>
        <label>Buscar nós<input value={search} onChange={(event) => setSearch(event.target.value)} /></label>
        {Object.entries(catalog).filter(([, item]) => item.title.toLowerCase().includes(search.toLowerCase()))
          .map(([kind, item]) => <button className="library-item" key={kind} disabled={!editable}
            draggable={editable} onDragStart={(event) => {
              event.dataTransfer.setData("application/flowforge-node", kind);
              event.dataTransfer.effectAllowed = "copy";
            }} onClick={() => { if (isKind(kind)) addNode(kind); }}>
            <span className={"node-icon " + item.color}><item.icon size={17} /></span>
            <span>{item.title}</span><Plus size={15} />
          </button>)}
        <div className="canvas-actions" role="group" aria-label="Editar canvas">
          <button disabled={!editable || dragging || !hasSelection} onClick={copyNodes}><Copy size={15} /> Copiar</button>
          <button disabled={!editable || dragging || !clipboard} onClick={pasteNodes}><ClipboardPaste size={15} /> Colar</button>
          <button disabled={!editable || dragging || !hasSelection}
            onClick={() => insertNodes(selection(), 30)}><Copy size={15} /> Duplicar</button>
          <button disabled={!editable || dragging || !nodes.length} onClick={organize}><LayoutGrid size={15} /> Organizar</button>
        </div>
        <GroupControls groups={groups} editable={editable && !dragging} canGroup={selectedIds.length >= 2}
          onGroup={groupNodes} onSelect={selectGroup} onRename={renameGroup} onUngroup={ungroup} onBlur={edits.endGroup} />
      </aside>
      <div className="canvas" onDrop={drop} onDragOver={(event) => event.preventDefault()}>
        <ReactFlow nodes={nodes.map((node) => ({ ...node, data: { ...node.data,
          status: !dirty && version.data?.draftRevision === revision && version.data?.version === visibleOutput?.version
            ? visibleOutput?.report?.nodes[node.id]?.status ?? liveStatuses.get(node.id) : undefined } }))}
          edges={edges} nodeTypes={nodeTypes} onNodesChange={changeNodes} onEdgesChange={changeEdges}
          onDelete={deleteElements}
          onNodeDragStart={startDrag} onSelectionDragStart={startDrag}
          onNodeDragStop={stopDrag} onSelectionDragStop={stopDrag}
          onConnect={connect} nodesDraggable={editable} nodesConnectable={editable}
          edgesReconnectable={false} deleteKeyCode={editable ? ["Backspace", "Delete"] : null}
          colorMode="dark" fitView snapToGrid snapGrid={[15, 15]}>
          <Background gap={20} color="#303046" />
          <GroupFrames groups={groups} nodes={nodes} />
          <Controls showInteractive={false} />
          {nodes.length > 0 && <MiniMap pannable zoomable nodeColor="#6553c0" maskColor="#151522a8" />}
        </ReactFlow>
        {nodes.length === 0 && <div className="canvas-empty">
          <WorkflowIcon size={27} /><strong>Seu fluxo começa aqui</strong>
          <span>{canEditDraft ? "Arraste um nó ou adicione pela biblioteca." : "Este rascunho ainda não possui nós."}</span>
        </div>}
      </div>
      <Inspector key={selected?.id ?? "workflow"} selected={selected} editable={editable}
        name={name} description={description} onConfig={editConfig} onPolicy={editPolicy}
        onName={(value) => { edits.edit((draft) => ({ ...draft, name: value }), "name"); changed(); }}
        onDescription={(value) => { edits.edit((draft) => ({ ...draft, description: value }), "description"); changed(); }}
        onFieldBlur={edits.endGroup} />
    </div>
    <Results notice={notice} problem={failure?.message || problem || liveValidation?.error
      || errorMessageOrEmpty(latest.error ?? version.error ?? history.error ?? progress.error ?? nodeProgress.error ?? linked.error)}
      issues={liveValidation?.validation?.issues ?? issues} output={visibleOutput} selected={selected} history={history.data ?? []}
      onInspect={inspectExecution} historyPage={historyPage} onHistoryPage={setHistoryPage}>
      <form className="run-form" onSubmit={(event) => {
        event.preventDefault();
        const published = version.data;
        if (!canRun || !triggerId || !published) return;
        void action(async () => {
          let body: Json;
          try { body = JSON.parse(payload) as Json; }
          catch { throw new Error("Informe o payload como JSON válido."); }
          setOutput(await request<Execution>(base + "/execute/async", "POST",
            { version: published.version, triggerId, payload: body }));
          setHistoryPage(0);
          await cache.invalidateQueries({ queryKey: ["executions", initial.id] });
        });
      }}>
        <label>Gatilho publicado<select value={triggerId ?? ""} disabled={!canRun || !triggers.length}
          onChange={(event) => setTrigger(event.target.value)}>
          {!triggers.length && <option value="">Publique um gatilho manual</option>}
          {triggers.map((node) => <option key={node.id} value={node.id}>{node.id}</option>)}
        </select></label>
        <label>Payload JSON<input value={payload} onChange={(event) => setPayload(event.target.value)}
          disabled={!canRun || !triggerId} /></label>
        <button className="primary" disabled={!canRun || !triggerId}><CirclePlay size={17} /> Executar versão</button>
        {visibleOutput && displayStatus && <span role="status">{statusLabels[displayStatus]} · v{visibleOutput.version}</span>}
        {visibleOutput && running && canEdit && <button type="button" disabled={busy || cancellationRequested}
          onClick={() => void action(async () => {
            const update = await request<ExecutionProgress>(base + "/executions/" + visibleOutput.id + "/cancel", "POST");
            cache.setQueryData(progressKey, update);
          })}>{cancellationRequested ? "Cancelamento solicitado" : "Cancelar execução"}</button>}
      </form>
      {running && liveProgress?.nodes.length ? <ul className="node-progress" aria-label="Progresso por nó">
        {liveProgress.nodes.map((node) => <li key={node.nodeId}>
          <code>{node.nodeId}</code> · {statusLabels[node.status]} · tentativa {node.nodeAttempt}
          {node.errorCode ? " · " + node.errorCode : ""}
          {node.nextAttemptAt ? " · " + new Date(node.nextAttemptAt).toLocaleTimeString("pt-BR") : ""}
        </li>)}
      </ul> : null}
      {visibleOutput && <ExecutionTimeline key={visibleOutput.id} path={base + "/executions/" + visibleOutput.id}
        execution={visibleOutput} running={running} canEdit={canEdit} busy={busy}
        onReplay={() => replayExecution(visibleOutput.id)} onInspect={inspectExecution} />}
    </Results>
  </main>;
}

function errorMessageOrEmpty(error: unknown) {
  return error ? errorMessage(error) : "";
}

