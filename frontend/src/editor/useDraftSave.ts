import { useCallback, useEffect, useState } from "react";
import { ApiError, errorMessage, request } from "../api";
import type { Definition, Workflow } from "../api";
import { DraftSaveQueue } from "./draftSaveQueue";
import type { SavedDraft } from "./draftSaveQueue";

export function useDraftSave(base: string, initial: SavedDraft, body: string, auto: boolean,
                             onSaved: (workflow: Workflow) => void) {
  const [saved, setSaved] = useState(initial);
  const [queue] = useState(() => new DraftSaveQueue(initial));
  const [saving, setSaving] = useState(false);
  const [failure, setFailure] = useState<{ body: string; message: string; conflict: boolean } | null>(null);
  const dirty = body !== saved.body;

  const accept = useCallback((workflow: Workflow, content: string) => {
    const next = { revision: workflow.draftRevision, body: content };
    queue.accept(next);
    setSaved(next);
    setFailure(null);
    onSaved(workflow);
  }, [onSaved, queue]);

  const save = useCallback(async (content: string): Promise<number> => {
    return queue.save(content, async (expectedRevision) => {
      setSaving(true);
      try {
        const draft = JSON.parse(content) as { name: string; description: string; definition: Definition };
        const workflow = await request<Workflow>(base + "/draft", "PUT", { ...draft, expectedRevision });
        accept(workflow, content);
        return workflow.draftRevision;
      } catch (error) {
        const conflict = error instanceof ApiError && error.status === 409;
        setFailure({ body: content, conflict, message: conflict
          ? "O rascunho mudou em outra sessão. Recarregue a revisão do servidor para continuar."
          : errorMessage(error) });
        throw error;
      } finally {
        setSaving(false);
      }
    });
  }, [accept, base, queue]);

  useEffect(() => {
    if (!auto || !dirty || saving || failure?.conflict || failure?.body === body) return;
    const timer = window.setTimeout(() => { void save(body).catch(() => undefined); }, 1000);
    return () => window.clearTimeout(timer);
  }, [auto, body, dirty, failure, save, saving]);

  return { saved, dirty, saving, failure, save, accept, settle: () => queue.settle() };
}
