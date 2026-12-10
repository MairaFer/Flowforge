import assert from "node:assert/strict";
import test from "node:test";
import { dashboardRange, localDateValue } from "../src/dashboard/range.ts";

test("presets use the requested elapsed window", () => {
  const now = new Date("2026-12-07T16:30:00Z");
  assert.deepEqual(dashboardRange("24h", now, "", ""), {
    from: "2026-12-06T16:30:00.000Z", to: "2026-12-07T16:30:00.000Z",
  });
  assert.equal(dashboardRange("90d", now, "", "").from, "2026-09-08T16:30:00.000Z");
});

test("custom range uses local midnight and includes the last selected date", () => {
  const local = new Date(2026, 11, 7);
  assert.equal(localDateValue(local), "2026-12-07");
  assert.deepEqual(dashboardRange("custom", local, "2026-12-07", "2026-12-07"), {
    from: local.toISOString(), to: new Date(2026, 11, 8).toISOString(),
  });
});

test("custom range rejects missing, reversed, impossible and overly long dates", () => {
  const now = new Date();
  assert.equal(dashboardRange("custom", now, "", "2026-12-07"), null);
  assert.equal(dashboardRange("custom", now, "2026-12-08", "2026-12-07"), null);
  assert.equal(dashboardRange("custom", now, "2026-02-30", "2026-03-04"), null);
  assert.equal(dashboardRange("custom", now, "2025-01-01", "2026-12-07"), null);
});
