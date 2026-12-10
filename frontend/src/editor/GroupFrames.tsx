import { ViewportPortal } from "@xyflow/react";
import { Group, Ungroup } from "lucide-react";
import type { CanvasGroup } from "../api";
import type { CanvasNode } from "./canvas";

export function GroupFrames({ groups, nodes }: { groups: CanvasGroup[]; nodes: CanvasNode[] }) {
  const index = new Map(nodes.map((node) => [node.id, node]));
  return <ViewportPortal>
    {groups.map((group) => {
      const members = group.members.flatMap((id) => {
        const node = index.get(id);
        return node ? [node] : [];
      });
      if (!members.length) return null;
      const left = Math.min(...members.map((node) => node.position.x)) - 18;
      const top = Math.min(...members.map((node) => node.position.y)) - 32;
      const right = Math.max(...members.map((node) => node.position.x + (node.measured?.width ?? 173))) + 18;
      const bottom = Math.max(...members.map((node) => node.position.y + (node.measured?.height ?? 68))) + 18;
      return <div key={group.id} className="group-frame" aria-hidden="true"
        style={{ left, top, width: right - left, height: bottom - top }}>
        <span>{group.name}</span>
      </div>;
    })}
  </ViewportPortal>;
}

export function GroupControls({ groups, editable, canGroup, onGroup, onSelect, onRename, onUngroup, onBlur }: {
  groups: CanvasGroup[];
  editable: boolean;
  canGroup: boolean;
  onGroup: () => void;
  onSelect: (group: CanvasGroup) => void;
  onRename: (id: string, name: string) => void;
  onUngroup: (id: string) => void;
  onBlur: () => void;
}) {
  return <section className="group-controls" aria-labelledby="groups-title">
    <h2 id="groups-title">Grupos</h2>
    <button disabled={!editable || !canGroup} onClick={onGroup}><Group size={15} /> Agrupar seleção</button>
    {groups.map((group) => <div className="group-list-item" key={group.id}>
      <label>Nome do grupo<input value={group.name} maxLength={80} disabled={!editable}
        onBlur={(event) => {
          if (!event.target.value.trim()) onRename(group.id, "Grupo");
          onBlur();
        }}
        onChange={(event) => onRename(group.id, event.target.value)} /></label>
      <div className="group-item-actions">
        <button onClick={() => onSelect(group)}>Selecionar nós</button>
        <button disabled={!editable} aria-label={"Desagrupar " + group.name} title="Desagrupar"
          onClick={() => onUngroup(group.id)}><Ungroup size={15} /></button>
      </div>
    </div>)}
  </section>;
}
