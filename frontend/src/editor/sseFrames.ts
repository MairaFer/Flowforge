export interface SseFrame {
  event: string;
  data: string;
}

export class SseFrames {
  private pending = "";
  private event = "message";
  private data: string[] = [];
  private size = 0;

  push(chunk: string): SseFrame[] {
    const frames: SseFrame[] = [];
    const text = this.pending + chunk;
    let offset = 0;
    let end = text.indexOf("\n");
    while (end !== -1) {
      const line = text.slice(offset, end).replace(/\r$/, "");
      if (line === "") {
        if (this.data.length) frames.push({ event: this.event, data: this.data.join("\n") });
        this.event = "message";
        this.data = [];
        this.size = 0;
      } else if (line.startsWith("event:")) {
        this.event = line.slice(6).trimStart();
      } else if (line.startsWith("data:")) {
        const value = line.slice(5).replace(/^ /, "");
        this.size += value.length + 1;
        if (this.size > 256 * 1024) throw new Error("Frame de eventos muito grande.");
        this.data.push(value);
      }
      offset = end + 1;
      end = text.indexOf("\n", offset);
    }
    this.pending = text.slice(offset);
    if (this.pending.length > 256 * 1024) throw new Error("Linha de eventos muito grande.");
    return frames;
  }
}
