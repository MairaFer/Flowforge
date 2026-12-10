export type Period = "24h" | "7d" | "30d" | "90d" | "custom";

const elapsedDays = { "24h": 1, "7d": 7, "30d": 30, "90d": 90 };
const dayMs = 86_400_000;

export function dashboardRange(period: Period, now: Date, start: string, end: string) {
  if (period !== "custom") {
    return { from: new Date(now.getTime() - elapsedDays[period] * dayMs).toISOString(), to: now.toISOString() };
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(start) || !/^\d{4}-\d{2}-\d{2}$/.test(end) || start > end) return null;
  const from = new Date(start + "T00:00:00");
  const to = new Date(end + "T00:00:00");
  if (localDateValue(from) !== start || localDateValue(to) !== end) return null;
  to.setDate(to.getDate() + 1);
  const length = to.getTime() - from.getTime();
  if (!(length > 0 && length <= 366 * dayMs)) return null;
  return { from: from.toISOString(), to: to.toISOString() };
}

export function localDateValue(date: Date) {
  return [String(date.getFullYear()).padStart(4, "0"), String(date.getMonth() + 1).padStart(2, "0"),
    String(date.getDate()).padStart(2, "0")].join("-");
}
