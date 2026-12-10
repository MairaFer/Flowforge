import assert from "node:assert/strict";
import test from "node:test";
import { SseFrames } from "../src/editor/sseFrames.ts";

test("reassembles a progress event split across network chunks", () => {
  const frames = new SseFrames();
  assert.deepEqual(frames.push("event: pro"), []);
  assert.deepEqual(frames.push("gress\r\ndata: {\"status\":\"RUN"), []);
  assert.deepEqual(frames.push("NING\"}\r\n\r"), []);
  assert.deepEqual(frames.push("\n"), [{ event: "progress", data: '{"status":"RUNNING"}' }]);
});

test("ignores heartbeats and dispatches multiple complete frames", () => {
  const frames = new SseFrames();
  assert.deepEqual(frames.push(":keepalive\n\nevent: progress\ndata: first\ndata: second\n\ndata: third\n\n"), [
    { event: "progress", data: "first\nsecond" },
    { event: "message", data: "third" },
  ]);
});

test("bounds malformed partial lines and oversized event payloads", () => {
  assert.throws(() => new SseFrames().push("x".repeat(256 * 1024 + 1)), /Linha/);
  assert.throws(() => new SseFrames().push("data: " + "x".repeat(256 * 1024) + "\n\n"), /Frame/);
});
