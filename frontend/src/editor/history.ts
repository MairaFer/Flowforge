export interface History<T> {
  past: T[];
  present: T;
  future: T[];
  group?: string;
}

const HISTORY_LIMIT = 50;

export function createHistory<T>(present: T): History<T> {
  return { past: [], present, future: [] };
}

export function record<T>(history: History<T>, present: T, group?: string): History<T> {
  if (present === history.present) return history;
  const past = group && group === history.group
    ? history.past
    : [...history.past, history.present].slice(-HISTORY_LIMIT);
  return { past, present, future: [], group };
}

export function undo<T>(history: History<T>): History<T> {
  const previous = history.past.at(-1);
  if (previous === undefined) return history;
  return { past: history.past.slice(0, -1), present: previous, future: [history.present, ...history.future] };
}

export function redo<T>(history: History<T>): History<T> {
  const next = history.future[0];
  if (next === undefined) return history;
  return { past: [...history.past, history.present], present: next, future: history.future.slice(1) };
}
