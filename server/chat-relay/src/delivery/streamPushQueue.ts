import { connectDuplicate, type RedisClient, type RedisConnection } from "../infra/redis.js";
import { MemoryPushQueue, type PushJob, type PushQueue } from "./pushQueue.js";

export interface StreamPushQueueOptions {
  /** This instance's name in the consumer group. */
  consumer: string;
  stream?: string;
  group?: string;
  /** Jobs this instance runs at once. */
  concurrency?: number;
  /** About how many entries the stream keeps (trimmed approximately on each add). */
  maxLen?: number;
  /** A job taken by an instance that hasn't acknowledged it for this long is taken over (that instance died). */
  claimIdleMs?: number;
  /** After this many tries a job is moved to the dead-letter stream instead of being tried again. */
  maxDeliveries?: number;
  /** How long one read waits for new jobs. */
  blockMs?: number;
}

/**
 * Push work in a Redis stream, shared by every instance through one consumer group: each job is run by one instance,
 * and survives the instance that queued it or took it.
 *
 *   relay:push        STREAM  { job: JSON }               the queue (trimmed to about [maxLen] entries)
 *   relay:push:dead   STREAM  { job, id, deliveries }     jobs that failed [maxDeliveries] times
 *   group "pushers"           one consumer per instance
 *
 * At least once: a job is acknowledged after it ran, so an instance that dies mid-job leaves it pending and another
 * instance takes it over after [claimIdleMs]. Such a job can then run twice (a duplicate notification); the app
 * stores messages by id, so it never shows a message twice. If the stream can't be written, the job runs here.
 */
export class StreamPushQueue implements PushQueue {
  private readonly stream: string;
  private readonly group: string;
  private readonly consumer: string;
  private readonly concurrency: number;
  private readonly fallback: MemoryPushQueue;
  private reader?: RedisConnection;
  private running = 0;
  private stopped = false;
  private loop?: Promise<void>;
  private claimTimer?: NodeJS.Timeout;
  private idle: (() => void)[] = [];
  private slot?: () => void;
  /** Jobs being written to the stream; drain() waits for them (once written, any instance may run them). */
  private adding = new Set<Promise<unknown>>();

  constructor(
    private readonly redis: RedisClient,
    private readonly run: (job: PushJob) => Promise<void>,
    private readonly options: StreamPushQueueOptions
  ) {
    this.stream = options.stream ?? "relay:push";
    this.group = options.group ?? "pushers";
    this.consumer = options.consumer;
    this.concurrency = options.concurrency ?? 4;
    this.fallback = new MemoryPushQueue(run, { concurrency: this.concurrency });
  }

  enqueue(job: PushJob): void {
    const adding = this.redis
      .call("XADD", this.stream, "MAXLEN", "~", this.options.maxLen ?? 100_000, "*", "job", JSON.stringify(job))
      .catch((e) => {
        console.warn(`push stream unavailable (${(e as Error).message}); sending from this instance`);
        this.fallback.enqueue(job);
      })
      .finally(() => this.adding.delete(adding));
    this.adding.add(adding);
  }

  async start(): Promise<void> {
    await this.createGroup();
    this.reader = await connectDuplicate(this.redis, "push reader");
    this.loop = this.readLoop();
    const every = Math.max(1_000, Math.floor((this.options.claimIdleMs ?? 60_000) / 2));
    this.claimTimer = setInterval(() => void this.claimStale().catch((e) => console.warn(`push claim failed: ${(e as Error).message}`)), every);
    this.claimTimer.unref();
  }

  /**
   * Resolves when the jobs queued so far are in the stream (or, if it couldn't be written, sent from here) and the
   * jobs this instance took have run. Jobs in the stream are durable: any instance runs them.
   */
  async drain(): Promise<void> {
    await Promise.allSettled([...this.adding]);
    await this.fallback.drain();
    if (this.running > 0) await new Promise<void>((resolve) => this.idle.push(resolve));
  }

  /** Stops taking jobs and waits for the ones running; jobs left in the stream are run by the other instances. */
  async stop(): Promise<void> {
    this.stopped = true;
    clearInterval(this.claimTimer);
    this.reader?.disconnect();
    await this.loop?.catch(() => {});
    await this.drain();
  }

  private async readLoop(): Promise<void> {
    while (!this.stopped) {
      if (this.running >= this.concurrency) {
        await new Promise<void>((resolve) => (this.slot = resolve));
        continue;
      }
      let reply: unknown;
      try {
        reply = await this.reader!.call(
          "XREADGROUP", "GROUP", this.group, this.consumer,
          "COUNT", this.concurrency - this.running,
          "BLOCK", this.options.blockMs ?? 2_000,
          "STREAMS", this.stream, ">"
        );
      } catch (e) {
        if (this.stopped) return;
        // The group is gone (Redis restarted without persistence, or was flushed): jobs added since would wait forever.
        if (String((e as Error).message).includes("NOGROUP")) {
          console.warn("push stream group missing; creating it again");
          await this.createGroup().catch((err) => console.warn("push group create failed", err));
          continue;
        }
        console.warn(`push stream read failed (${(e as Error).message}); retrying`);
        await new Promise((r) => setTimeout(r, 1_000));
        continue;
      }
      // [[stream, [[id, [field, value, ...]], ...]]], or null when nothing came.
      const entries = (reply as [string, [string, string[]][]][] | null)?.[0]?.[1] ?? [];
      for (const [id, fields] of entries) this.runEntry(id, fields);
      this.notifyIdle();
    }
  }

  /** Creates the consumer group (and the stream), reading from the start of the stream: jobs added before count. */
  private async createGroup(): Promise<void> {
    try {
      await this.redis.call("XGROUP", "CREATE", this.stream, this.group, "0", "MKSTREAM");
    } catch (e) {
      if (!String((e as Error).message).includes("BUSYGROUP")) throw e;
    }
  }

  private runEntry(id: string, fields: string[]) {
    const raw = fields[fields.indexOf("job") + 1];
    let job: PushJob;
    try {
      job = JSON.parse(raw) as PushJob;
    } catch {
      void this.redis.call("XACK", this.stream, this.group, id);
      return;
    }
    this.running++;
    this.run(job)
      .then(() => this.redis.call("XACK", this.stream, this.group, id))
      // Left pending: claimStale gives it another try after claimIdleMs.
      .catch((e) => console.warn(`push job ${id} failed`, e))
      .finally(() => {
        this.running--;
        const slot = this.slot;
        this.slot = undefined;
        slot?.();
        this.notifyIdle();
      });
  }

  /**
   * Takes over jobs pending too long: their instance died, or their run failed. A job tried [maxDeliveries] times
   * goes to the dead-letter stream instead.
   */
  async claimStale(): Promise<void> {
    if (this.stopped) return;
    const minIdle = this.options.claimIdleMs ?? 60_000;
    const max = this.options.maxDeliveries ?? 5;
    // [[id, consumer, idleMs, deliveries], ...]
    const pending = (await this.redis.call(
      "XPENDING", this.stream, this.group, "IDLE", minIdle, "-", "+", 20
    )) as [string, string, number, number][];
    for (const [id, , , deliveries] of pending ?? []) {
      const claimed = (await this.redis.call(
        "XCLAIM", this.stream, this.group, this.consumer, minIdle, id
      )) as [string, string[]][];
      const entry = claimed?.[0];
      if (!entry) continue; // taken by another instance meanwhile, or trimmed away
      if (Number(deliveries) >= max) {
        const raw = entry[1][entry[1].indexOf("job") + 1] ?? "";
        await this.redis.call("XADD", `${this.stream}:dead`, "MAXLEN", "~", 10_000, "*", "job", raw, "id", id, "deliveries", deliveries);
        await this.redis.call("XACK", this.stream, this.group, id);
        console.warn(`push job ${id} failed ${deliveries} times; moved to ${this.stream}:dead`);
        continue;
      }
      this.runEntry(entry[0], entry[1]);
    }
  }

  private notifyIdle() {
    if (this.running === 0) this.idle.splice(0).forEach((resolve) => resolve());
  }
}
