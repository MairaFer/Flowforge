import type { CanvasGroup, Definition, DraftNode } from "../api";

export function pruneGroups(groups: CanvasGroup[], removed: Set<string>): CanvasGroup[] {
  return groups.flatMap((group) => {
    const members = group.members.filter((id) => !removed.has(id));
    return members.length < 2 ? [] : [{ ...group, members }];
  });
}

export function copySelection(definition: Definition, ids: Set<string>): Definition {
  return structuredClone({
    nodes: definition.nodes.filter((node) => ids.has(node.id)),
    edges: definition.edges.filter((edge) => ids.has(edge.source) && ids.has(edge.target)),
    groups: definition.groups?.filter((group) => group.members.every((member) => ids.has(member))),
  });
}

export function cloneSelection(selection: Definition, nextId: () => string, offset: number): Definition {
  const ids = new Map<string, string>();
  const nodes = selection.nodes.map((node) => {
    const id = nextId();
    ids.set(node.id, id);
    const position = node.position ?? { x: 0, y: 0 };
    return { ...structuredClone(node), id, position: { x: position.x + offset, y: position.y + offset } };
  });
  const edges = selection.edges.flatMap((edge) => {
    const source = ids.get(edge.source);
    const target = ids.get(edge.target);
    return source && target ? [{ ...edge, source, target }] : [];
  });
  const groups = (selection.groups ?? []).flatMap((group) => {
    const members = group.members.flatMap((member) => {
      const id = ids.get(member);
      return id ? [id] : [];
    });
    return members.length >= 2 ? [{ ...group, id: nextId(), members }] : [];
  });
  return { nodes, edges, groups };
}

export function layoutNodes(definition: Definition): DraftNode[] {
  const degree = new Map(definition.nodes.map((node) => [node.id, 0]));
  const outgoing = new Map<string, string[]>();
  const layer = new Map<string, number>();
  for (const edge of definition.edges) {
    if (!degree.has(edge.source) || !degree.has(edge.target)) continue;
    const targets = outgoing.get(edge.source) ?? [];
    targets.push(edge.target);
    outgoing.set(edge.source, targets);
    degree.set(edge.target, (degree.get(edge.target) ?? 0) + 1);
  }
  const ready = definition.nodes.filter((node) => degree.get(node.id) === 0).map((node) => node.id);
  const ordered = new Set<string>();
  let finalLayer = 0;
  for (let index = 0; index < ready.length; index++) {
    const id = ready[index];
    ordered.add(id);
    const depth = layer.get(id) ?? 0;
    finalLayer = Math.max(finalLayer, depth);
    for (const target of outgoing.get(id) ?? []) {
      layer.set(target, Math.max(layer.get(target) ?? 0, depth + 1));
      const remaining = (degree.get(target) ?? 0) - 1;
      degree.set(target, remaining);
      if (remaining === 0) ready.push(target);
    }
  }
  const rows = new Map<number, number>();
  return definition.nodes.map((node) => {
    const column = ordered.has(node.id) ? layer.get(node.id) ?? 0 : finalLayer + 1;
    const row = rows.get(column) ?? 0;
    rows.set(column, row + 1);
    return { ...node, position: { x: 30 + column * 240, y: 30 + row * 120 } };
  });
}
