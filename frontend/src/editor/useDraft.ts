import { useCallback, useRef, useState } from "react";
import type { Edge } from "@xyflow/react";
import type { CanvasGroup, Workflow } from "../api";
import { fromCanvas, toCanvas } from "./canvas";
import type { CanvasNode } from "./canvas";
import { createHistory, record, redo, undo } from "./history";

export interface DraftState {
  name: string;
  description: string;
  nodes: CanvasNode[];
  edges: Edge[];
  groups: CanvasGroup[];
}

export function draftFrom(workflow: Workflow): DraftState {
  return { name: workflow.name, description: workflow.description, groups: workflow.draft.groups ?? [],
    ...toCanvas(workflow.draft) };
}

export function serializeDraft(draft: DraftState) {
  return JSON.stringify({ name: draft.name, description: draft.description,
    definition: fromCanvas(draft.nodes, draft.edges, draft.groups) });
}

export function useDraft(initial: Workflow) {
  const [history, setHistory] = useState(() => createHistory(draftFrom(initial)));
  const current = useRef(history);
  const update = useCallback((next: typeof history) => {
    if (next === current.current) return;
    current.current = next;
    setHistory(next);
  }, []);

  return {
    draft: history.present,
    canUndo: history.past.length > 0,
    canRedo: history.future.length > 0,
    edit(transform: (draft: DraftState) => DraftState, group?: string) {
      update(record(current.current, transform(current.current.present), group));
    },
    transient(transform: (draft: DraftState) => DraftState) {
      update({ ...current.current, present: transform(current.current.present) });
    },
    endGroup() {
      if (current.current.group) update({ ...current.current, group: undefined });
    },
    undo() { update(undo(current.current)); },
    redo() { update(redo(current.current)); },
    reset(value: DraftState) { update(createHistory(value)); },
  };
}
