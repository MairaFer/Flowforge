import { Handle, Position } from "@xyflow/react";
import type { Edge, Node, NodeProps } from "@xyflow/react";
import { Braces, Clock, GitPullRequest, Merge, Play, Variable, Webhook } from "lucide-react";
import type { CanvasGroup, Definition, ExecutionProgress, ExecutionSummary, JsonObject, NodePolicy } from "../api";

export const catalog = {
  manual: { title: "Gatilho manual", icon: Play, inputs: [], outputs: ["out"], color: "violet" },
  schedule: { title: "Gatilho agendado", icon: Clock, inputs: [], outputs: ["out"], color: "violet" },
  webhook: { title: "Gatilho webhook", icon: Webhook, inputs: [], outputs: ["out"], color: "violet" },
  "generate-json": { title: "Gerar JSON", icon: Braces, inputs: ["in"], outputs: ["out"], color: "blue" },
  if: { title: "Condição", icon: GitPullRequest, inputs: ["in"], outputs: ["true", "false"], color: "orange" },
  "set-variable": { title: "Definir variável", icon: Variable, inputs: ["in"], outputs: ["out"], color: "pink" },
  merge: { title: "Combinar ramos", icon: Merge, inputs: ["left", "right"], outputs: ["out"], color: "green" },
};

export type Kind = keyof typeof catalog;
export type CanvasNode = Node<{ kind: string; config: JsonObject; policy?: NodePolicy;
  status?: ExecutionProgress["nodes"][number]["status"] },
  "automation">;

export function isKind(value: string): value is Kind {
  return Object.prototype.hasOwnProperty.call(catalog, value);
}

export function toCanvas(definition: Definition): { nodes: CanvasNode[]; edges: Edge[] } {
  return {
    nodes: definition.nodes.map((node, index) => ({
      id: node.id, type: "automation",
      position: node.position ?? { x: 40 + index % 3 * 215, y: 50 + Math.floor(index / 3) * 120 },
      data: { kind: node.type, config: node.config ?? {}, policy: node.policy ?? undefined },
    })),
    edges: definition.edges.map((edge) => ({
      id: JSON.stringify([edge.source, edge.sourcePort, edge.target, edge.targetPort]),
      source: edge.source, sourceHandle: edge.sourcePort, target: edge.target, targetHandle: edge.targetPort,
    })),
  };
}

export function fromCanvas(nodes: CanvasNode[], edges: Edge[], groups: CanvasGroup[]): Definition {
  return {
    nodes: nodes.map((node) => ({ id: node.id, type: node.data.kind, config: node.data.config, position: node.position,
      policy: node.data.policy })),
    edges: edges.map((edge) => ({
      source: edge.source, sourcePort: edge.sourceHandle ?? "out",
      target: edge.target, targetPort: edge.targetHandle ?? "in",
    })),
    groups,
  };
}

export const statusLabels: Record<ExecutionProgress["nodes"][number]["status"] | ExecutionSummary["status"], string> = {
  QUEUED: "Na fila", RUNNING: "Em execução", SUCCESS: "Concluído", FAILED: "Falhou", SKIPPED: "Ignorado",
  CANCELLED: "Cancelado",
  RETRYING: "Aguardando nova tentativa",
};

export function AutomationNode({ data, selected }: NodeProps<CanvasNode>) {
  const spec = isKind(data.kind) ? catalog[data.kind] : undefined;
  const Icon = spec?.icon ?? Braces;
  return <div className={"automation-node" + (selected ? " selected" : "")} data-status={data.status}>
    {spec?.inputs.map((name, index) => <Handle key={name} type="target" position={Position.Left} id={name}
      title={name} aria-label={"Entrada " + name} style={{ top: 19 + index * 30 }} />)}
    <span className={"node-icon " + (spec?.color ?? "blue")}><Icon size={18} /></span>
    <span>{spec?.title ?? data.kind}<small>{data.status ? statusLabels[data.status] : data.kind}</small></span>
    {spec?.outputs.map((name, index) => <Handle key={name} type="source" position={Position.Right} id={name}
      title={name} aria-label={"Saída " + name} style={{ top: 19 + index * 30 }} />)}
    {spec?.outputs.length === 2 && <span className="port-key"><span>V</span><span>F</span></span>}
  </div>;
}

export const nodeTypes = { automation: AutomationNode };
