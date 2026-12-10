import assert from "node:assert/strict";
import test from "node:test";
import { DraftSaveQueue } from "../src/editor/draftSaveQueue.ts";
import { createHistory, record, redo, undo } from "../src/editor/history.ts";

test("groups a drag into one undo and restores the final position with redo", () => {
  let history = createHistory({ x: 0 });
  history = record(history, { x: 10 }, "drag");
  history = record(history, { x: 20 }, "drag");

  const undone = undo(history);
  assert.deepEqual(undone.present, { x: 0 });
  assert.equal(undone.past.length, 0);
  assert.deepEqual(redo(undone).present, { x: 20 });
});

test("a new edit after undo discards redo and caps the retained history", () => {
  let history = createHistory(0);
  for (let step = 1; step <= 55; step++) history = record(history, step);
  assert.equal(history.past.length, 50);
  const branch = record(undo(history), 100);
  assert.equal(redo(branch), branch);
  assert.equal(undo(branch).present, 54);
});

test("queues a later draft against the revision acknowledged by the earlier save", async () => {
  const queue = new DraftSaveQueue({ revision: 4, body: "initial" });
  const seen = [];
  const firstResponse = Promise.withResolvers();
  const first = queue.save("first", (revision) => {
    seen.push(revision);
    return firstResponse.promise;
  });
  const second = queue.save("second", async (revision) => {
    seen.push(revision);
    return 6;
  });
  assert.deepEqual(seen, [4]);
  firstResponse.resolve(5);
  assert.deepEqual(await Promise.all([first, second]), [5, 6]);
  assert.deepEqual(seen, [4, 5]);
  assert.equal(await queue.save("second", () => assert.fail("Duplicate write")), 6);
});

test("a conflict rejects queued saves until the caller accepts a new server revision", async () => {
  const queue = new DraftSaveQueue({ revision: 4, body: "initial" });
  const failure = new Error("HTTP 409");
  const firstResponse = Promise.withResolvers();
  const first = queue.save("first", () => firstResponse.promise);
  const second = queue.save("second", () => assert.fail("Stale write"));
  firstResponse.reject(failure);
  await assert.rejects(first, failure);
  await assert.rejects(second, failure);
  assert.equal(await queue.settle(), 4);

  queue.accept({ revision: 8, body: "reloaded" });
  assert.equal(await queue.save("next", async (revision) => {
    assert.equal(revision, 8);
    return 9;
  }), 9);
});
