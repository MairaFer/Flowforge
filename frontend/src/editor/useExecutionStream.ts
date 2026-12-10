import { useEffect, useState } from "react";
import { ApiError, openEventStream } from "../api";
import type { ExecutionProgress, ExecutionSummary } from "../api";
import { SseFrames } from "./sseFrames";

export function isActive(status: ExecutionSummary["status"]) {
  return status === "QUEUED" || status === "RUNNING";
}

export function useExecutionStream(path: string | undefined) {
  const [state, setState] = useState<{ path: string; snapshot?: ExecutionProgress; connected: boolean }>();

  useEffect(() => {
    if (!path) return;
    const controller = new AbortController();
    const signal = controller.signal;
    const streamPath = path;
    let reconnectTimer: number | undefined;
    let retryDelay = 1000;

    async function connect() {
      let stopped = false;
      let reader: ReadableStreamDefaultReader<Uint8Array> | undefined;
      try {
        const stream = await openEventStream(streamPath, signal);
        if (signal.aborted) return;
        reader = stream.getReader();
        const decoder = new TextDecoder();
        const frames = new SseFrames();
        while (!signal.aborted) {
          const { done, value } = await reader.read();
          if (done) break;
          for (const frame of frames.push(decoder.decode(new Uint8Array(value), { stream: true }))) {
            if (frame.event !== "progress") continue;
            const snapshot = JSON.parse(frame.data) as ExecutionProgress;
            if (signal.aborted) return;
            retryDelay = 1000;
            setState({ path: streamPath, snapshot, connected: true });
            if (!isActive(snapshot.status)) {
              stopped = true;
              return;
            }
          }
        }
      } catch (error) {
        stopped = error instanceof ApiError && [401, 403, 404].includes(error.status);
      } finally {
        if (reader) {
          void reader.cancel().catch(() => undefined);
          reader.releaseLock();
        }
        if (!signal.aborted) {
          setState((current) => current?.path === streamPath ? { ...current, connected: false }
            : { path: streamPath, connected: false });
          if (!stopped) {
            reconnectTimer = window.setTimeout(() => { void connect(); }, retryDelay);
            retryDelay = Math.min(retryDelay * 2, 10_000);
          }
        }
      }
    }

    void connect();
    return () => {
      controller.abort();
      window.clearTimeout(reconnectTimer);
    };
  }, [path]);

  return path && state?.path === path ? state : undefined;
}
