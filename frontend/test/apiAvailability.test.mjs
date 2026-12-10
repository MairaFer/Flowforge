import assert from "node:assert/strict";
import test from "node:test";
import { ApiError, ApiUnavailableError, request, restoreSession } from "../src/api.ts";

test("classifies a disconnected proxy without confusing it with an expired session", async ({ mock }) => {
  const replies = [
    new Response("", { status: 500, headers: { "Content-Type": "text/plain" } }),
    new Response("Bad gateway", { status: 502 }),
    new Response("<html>Fallback</html>", { headers: { "Content-Type": "text/html" } }),
    new Response(null, { status: 401 }),
  ];
  mock.method(globalThis, "fetch", async () => replies.shift());
  await assert.rejects(restoreSession(), ApiUnavailableError);
  await assert.rejects(restoreSession(), ApiUnavailableError);
  await assert.rejects(restoreSession(), ApiUnavailableError);
  assert.equal(await restoreSession(), false);
});

test("preserves server problem details and abort identity", async ({ mock }) => {
  const abort = new DOMException("Request aborted", "AbortError");
  const controller = new AbortController();
  controller.abort(abort);
  mock.method(globalThis, "fetch", async (_path, options) => {
    if (options.signal?.aborted) throw options.signal.reason;
    return Response.json({ detail: "Draft revision changed" }, { status: 409 });
  });
  await assert.rejects(request("/workflows/example"), (error) =>
    error instanceof ApiError && error.status === 409 && error.message === "Draft revision changed");
  await assert.rejects(request("/workflows/example", "GET", undefined, controller.signal), (error) => error === abort);
});
