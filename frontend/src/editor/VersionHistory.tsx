import { useQuery } from "@tanstack/react-query";
import { Background, Controls, ReactFlow, ReactFlowProvider } from "@xyflow/react";
import { RotateCcw } from "lucide-react";
import { useState } from "react";
import { errorMessage, request } from "../api";
import type { Version, VersionSummary } from "../api";
import { nodeTypes, toCanvas } from "./canvas";
import { GroupFrames } from "./GroupFrames";

const PAGE_SIZE = 10;

export function VersionHistory({ workflowId, canRestore, onRestore }: {
  workflowId: string;
  canRestore: boolean;
  onRestore: (version: number) => void;
}) {
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<number>();
  const base = "/workflows/" + workflowId + "/versions";
  const history = useQuery({
    queryKey: ["versions", workflowId, "history", page],
    queryFn: () => request<VersionSummary[]>(base + "?size=" + PAGE_SIZE + "&page=" + page),
  });
  const version = useQuery({
    queryKey: ["version", workflowId, selected], enabled: selected !== undefined,
    queryFn: () => request<Version>(base + "/" + selected),
  });
  const preview = version.data;
  const canvas = preview ? toCanvas(preview.definition) : undefined;

  return <section className="version-history" aria-labelledby="version-history-title">
    <div>
      <h2 id="version-history-title">Versões publicadas</h2>
      {history.isPending && <p role="status">Carregando versões…</p>}
      {history.error && <p role="alert">{errorMessage(history.error)}</p>}
      {history.data?.length === 0 && <p>Nenhuma versão publicada nesta página.</p>}
      {history.data?.map((entry) => <button className="history-item" key={entry.version}
        aria-pressed={selected === entry.version} onClick={() => setSelected(entry.version)}>
        <span>v{entry.version} · {entry.name}</span><small>{new Date(entry.publishedAt).toLocaleString("pt-BR")}</small>
      </button>)}
      {(page > 0 || history.data?.length === PAGE_SIZE) && <div className="pagination">
        <button disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</button>
        <button disabled={history.data?.length !== PAGE_SIZE} onClick={() => setPage(page + 1)}>Próxima</button>
      </div>}
    </div>
    <div>
      {selected === undefined && <p>Selecione uma versão para visualizar seu grafo.</p>}
      {selected !== undefined && version.isPending && <p role="status">Carregando versão…</p>}
      {version.error && <p role="alert">{errorMessage(version.error)}</p>}
      {preview && canvas && <>
        <div className="version-heading">
          <h3>{preview.name} · versão {preview.version}</h3>
          <button disabled={!canRestore} onClick={() => onRestore(preview.version)}>
            <RotateCcw size={16} /> Restaurar como rascunho
          </button>
        </div>
        {preview.description && <p>{preview.description}</p>}
        <div className="version-preview" aria-label={"Grafo da versão " + preview.version}>
          <ReactFlowProvider key={preview.version}>
            <ReactFlow {...canvas} nodeTypes={nodeTypes} colorMode="dark" fitView
              nodesDraggable={false} nodesConnectable={false} edgesReconnectable={false}
              elementsSelectable={false} deleteKeyCode={null}>
              <Background gap={20} color="#303046" />
              <GroupFrames groups={preview.definition.groups ?? []} nodes={canvas.nodes} />
              <Controls showInteractive={false} />
            </ReactFlow>
          </ReactFlowProvider>
        </div>
      </>}
    </div>
  </section>;
}
