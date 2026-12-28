import type { MsgFrame } from "../protocol.js";

/**
 * Push work for one message. [mode] "notify": the users have no connection at all, so their devices show a
 * notification. "silent": the users are connected on some devices; their other devices only store the message.
 */
export interface PushJob {
  message: MsgFrame;
  mode: "notify" | "silent";
  recipients: { userId: string; skipDeviceIds?: string[] }[];
}

/** Takes push work off the sender's path. Pushes are best effort: a lost one is made up by the next sync. */
export interface PushQueue {
  enqueue(job: PushJob): void;
  /** Resolves when every job queued so far has run (shutdown, tests). */
  drain(): Promise<void>;
  /** Starts taking jobs, for a queue shared with other instances. */
  start?(): Promise<void>;
  /** Stops taking jobs and waits for those running. */
  stop?(): Promise<void>;
}

export interface MemoryPushQueueOptions {
  /** Jobs running at once. */
  concurrency?: number;
  /** Jobs waiting at most; beyond this the oldest waiting job is dropped. */
  maxQueued?: number;
}

/**
 * In-process queue with a few workers. Not durable: jobs waiting when the process stops are lost, which only costs
 * notifications (messages are already stored). Several server instances would want a Redis-backed queue instead.
 */
export class MemoryPushQueue implements PushQueue {
  private waiting: PushJob[] = [];
  private running = 0;
  private idle: (() => void)[] = [];
  private readonly concurrency: number;
  private readonly maxQueued: number;

  constructor(private readonly run: (job: PushJob) => Promise<void>, options: MemoryPushQueueOptions = {}) {
    this.concurrency = options.concurrency ?? 4;
    this.maxQueued = options.maxQueued ?? 10_000;
  }

  enqueue(job: PushJob): void {
    if (this.waiting.length >= this.maxQueued) {
      const dropped = this.waiting.shift()!;
      console.warn(`push queue full; dropped the push for ${dropped.message.roomId}#${dropped.message.seq}`);
    }
    this.waiting.push(job);
    this.pump();
  }

  drain(): Promise<void> {
    if (this.running === 0 && this.waiting.length === 0) return Promise.resolve();
    return new Promise((resolve) => this.idle.push(resolve));
  }

  private pump() {
    while (this.running < this.concurrency && this.waiting.length > 0) {
      const job = this.waiting.shift()!;
      this.running++;
      this.run(job)
        .catch((e) => console.warn("push job failed", e))
        .finally(() => {
          this.running--;
          this.pump();
          if (this.running === 0 && this.waiting.length === 0) this.idle.splice(0).forEach((resolve) => resolve());
        });
    }
  }
}
