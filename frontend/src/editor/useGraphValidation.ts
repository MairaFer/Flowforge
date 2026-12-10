import { useEffect, useState } from "react";
import { errorMessage, request } from "../api";
import type { Definition, Issue } from "../api";

interface Validation {
  valid: boolean;
  issues: Issue[];
}

export function useGraphValidation(path: string, graph: string, enabled: boolean) {
  const [result, setResult] = useState<{ graph: string; validation?: Validation; error?: string }>();

  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      const definition = JSON.parse(graph) as Definition;
      request<Validation>(path, "POST", definition, controller.signal).then((validation) => {
        if (!controller.signal.aborted) setResult({ graph, validation });
      }).catch((error: unknown) => {
        if (!controller.signal.aborted) setResult({ graph, error: errorMessage(error) });
      });
    }, 550);
    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [enabled, graph, path]);

  return result?.graph === graph ? result : undefined;
}
