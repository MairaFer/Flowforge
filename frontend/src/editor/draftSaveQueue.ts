export interface SavedDraft {
  revision: number;
  body: string;
}

export class DraftSaveQueue {
  private saved: SavedDraft;
  private active: Promise<number> | null = null;

  constructor(initial: SavedDraft) {
    this.saved = initial;
  }

  accept(snapshot: SavedDraft) {
    this.saved = snapshot;
  }

  async save(body: string, write: (expectedRevision: number) => Promise<number>): Promise<number> {
    while (this.active) await this.active;
    if (this.saved.body === body) return this.saved.revision;

    const pending = write(this.saved.revision).then((revision) => {
      this.accept({ revision, body });
      return revision;
    });
    this.active = pending;
    try { return await pending; }
    finally { this.active = null; }
  }

  async settle(): Promise<number> {
    await this.active?.catch(() => undefined);
    return this.saved.revision;
  }
}
