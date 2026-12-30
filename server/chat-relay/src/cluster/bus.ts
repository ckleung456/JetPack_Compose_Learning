import { Metrics, type Counter } from "../infra/metrics.js";
import { connectDuplicate, type RedisClient, type RedisConnection } from "../infra/redis.js";
import type { MsgFrame } from "../protocol.js";

/** What one instance tells another. Each kind is acted on for the receiving instance's own sockets only. */
export type ClusterEvent =
  /** A stored message for [recipients]' sockets on the receiving instance (a hint instead, in a large room). */
  | { kind: "deliver"; message: MsgFrame; recipients: string[]; large: boolean }
  /** Close the user's sockets: all, those of session [sid], or all but those of [exceptSid]. */
  | { kind: "close_user"; userId: string; sid?: string; exceptSid?: string }
  | { kind: "rename"; userId: string; displayName: string }
  /** Account [userId] was deleted; tell [recipients]' sockets (the members of its rooms). */
  | { kind: "user_deleted"; userId: string; recipients: string[] }
  /** Events sent since [sinceMs] may not have arrived: re-check what the sockets here missed. */
  | { kind: "resync"; sinceMs: number };

interface Envelope {
  v: 1;
  from: string;
  /** "ping": an instance checking its own subscription, not an event. */
  event: ClusterEvent | { kind: "ping" };
}

export interface ClusterBusOptions {
  /** How often the instance pings itself through Redis (0: never; tests call [ClusterBus.check]). */
  pingMs?: number;
  /** No ping back for this long: the subscription is broken and events may have been lost. */
  silentAfterMs?: number;
  /**
   * Taken off the start of a gap: messages are timestamped by the instance that stored them, whose clock can be a
   * little ahead of this one's.
   */
  clockMarginMs?: number;
  now?: () => number;
  /** relay_cluster_publishes_total{kind}, relay_cluster_publish_failures_total, relay_cluster_gaps_total{cause}. */
  metrics?: Metrics;
}

/**
 * Delivery between server instances. Each instance listens on its own channel (events for its sockets) and on one
 * shared by all (rare events every instance acts on). An event is published once per instance that needs it, so a
 * message in a room of 5,000 members on 4 instances is 3 publishes, whatever the member count.
 *
 * Publishing is at most once: an event can be lost, for example while the subscription reconnects. Messages are
 * stored before they are published, so nothing is lost for good; what can be missed is the live copy, and an app
 * that saw a later message may have moved its sync watermark past the missed one. So both ends report a possible
 * gap, and the hub then tells the affected sockets which rooms to sync again (Hub.recover):
 *
 * - the receiving end pings itself through Redis; when its subscription drops (even for a moment: ioredis reconnects
 *   within milliseconds, and what was published meanwhile is gone) or the pings stop coming back, events since the
 *   last ping may be lost, and [onGap] fires once a ping comes back;
 * - the sending end remembers when a publish first failed; at the next one that works, it asks every instance to
 *   check from then ("resync" on the shared channel).
 */
export abstract class ClusterBus {
  abstract readonly kind: "redis" | "memory";
  private handlers: ((event: ClusterEvent) => void)[] = [];
  private gapHandlers: ((sinceMs: number) => void)[] = [];
  private lastPingBack: number;
  /** Set while the subscription is silent: when the last ping came back. */
  private silentSince?: number;
  /** When a publish first failed, until a resync for it went out. */
  private failedSince?: number;
  private timer?: NodeJS.Timeout;
  private stopping = false;
  protected readonly now: () => number;
  private readonly published: Counter;
  private readonly publishFailures: Counter;
  private readonly gaps: Counter;

  constructor(readonly instanceId: string, private readonly options: ClusterBusOptions = {}) {
    this.now = options.now ?? Date.now;
    this.lastPingBack = this.now();
    const metrics = options.metrics ?? new Metrics();
    this.published = metrics.counter("relay_cluster_publishes_total", "Events published to other instances, by kind (pings excluded).");
    this.publishFailures = metrics.counter("relay_cluster_publish_failures_total", "Publishes that failed (a resync follows).");
    this.gaps = metrics.counter("relay_cluster_gaps_total", "Times this instance's subscription may have missed events: dropped, or silent.");
    metrics.gaugeFn("relay_cluster_healthy", "1 while this instance hears its own pings, else 0 (/readyz fails).", () => (this.healthy ? 1 : 0));
  }

  protected channel(instanceId: string) {
    return `relay:inst:${instanceId}`;
  }

  protected readonly allChannel = "relay:all";

  /** Sends one envelope; throws when it couldn't be published. */
  protected abstract publish(channel: string, payload: string): Promise<void>;
  protected abstract subscribe(channels: string[]): Promise<void>;
  protected abstract close(): Promise<void>;

  onEvent(handler: (event: ClusterEvent) => void): void {
    this.handlers.push(handler);
  }

  onGap(handler: (sinceMs: number) => void): void {
    this.gapHandlers.push(handler);
  }

  /** False while this instance may be missing events (its subscription stopped answering). For /readyz. */
  get healthy(): boolean {
    return this.silentSince === undefined;
  }

  /**
   * Something meant for other instances couldn't be sent (presence couldn't be read, so nobody was addressed): they
   * are asked to resync once publishing works again, as after a failed publish.
   */
  deliveryFailed(): void {
    this.failedSince ??= this.now();
  }

  /** To one other instance's sockets. Resolves false when it couldn't be published (and a resync will follow). */
  toInstance(instanceId: string, event: ClusterEvent): Promise<boolean> {
    return this.send(this.channel(instanceId), event);
  }

  /** To every other instance. */
  toAll(event: ClusterEvent): Promise<boolean> {
    return this.send(this.allChannel, event);
  }

  async start(): Promise<void> {
    await this.subscribe([this.channel(this.instanceId), this.allChannel]);
    this.lastPingBack = this.now();
    const every = this.options.pingMs ?? 2_000;
    if (every > 0) {
      this.timer = setInterval(() => void this.check(), every);
      this.timer.unref();
    }
  }

  async stop(): Promise<void> {
    this.stopping = true;
    clearInterval(this.timer);
    await this.close();
  }

  /**
   * The subscription's connection closed: whatever was published until it is back is lost. The next ping that comes
   * back ends the gap (and the resync covers from the last ping before the drop).
   */
  protected subscriptionLost(): void {
    if (this.stopping || this.silentSince !== undefined) return;
    this.silentSince = this.lastPingBack;
    this.gaps.inc({ cause: "dropped" });
    console.warn("cluster: subscription dropped; events may be lost until it is back");
  }

  /** Pings this instance's own channel, and notices a subscription that stopped answering. Runs on a timer. */
  async check(): Promise<void> {
    if (this.silentSince === undefined && this.now() - this.lastPingBack > (this.options.silentAfterMs ?? 10_000)) {
      this.silentSince = this.lastPingBack;
      this.gaps.inc({ cause: "silent" });
      console.warn(`cluster: no ping back since ${new Date(this.lastPingBack).toISOString()}; events may be lost`);
    }
    await this.send(this.channel(this.instanceId), { kind: "ping" });
  }

  private async send(channel: string, event: Envelope["event"]): Promise<boolean> {
    const payload = JSON.stringify({ v: 1, from: this.instanceId, event } satisfies Envelope);
    try {
      await this.publish(channel, payload);
      if (event.kind !== "ping") this.published.inc({ kind: event.kind });
    } catch (e) {
      this.publishFailures.inc();
      if (this.failedSince === undefined) {
        this.failedSince = this.now();
        console.warn(`cluster: publish failed (${(e as Error).message}); a resync will follow`);
      }
      return false;
    }
    if (this.failedSince !== undefined) {
      const sinceMs = this.failedSince - this.margin();
      this.failedSince = undefined;
      // Itself best effort: if this one is lost too, the receivers' own gap check is what's left.
      void this.send(this.allChannel, { kind: "resync", sinceMs });
    }
    return true;
  }

  private margin() {
    return this.options.clockMarginMs ?? 5_000;
  }

  /** An envelope arrived on one of this instance's channels. */
  protected received(payload: string): void {
    let envelope: Envelope;
    try {
      envelope = JSON.parse(payload) as Envelope;
    } catch {
      return;
    }
    if (envelope?.v !== 1 || !envelope.event) return;
    if (envelope.event.kind === "ping") {
      if (envelope.from !== this.instanceId) return;
      this.lastPingBack = this.now();
      if (this.silentSince !== undefined) {
        const sinceMs = this.silentSince - this.margin();
        this.silentSince = undefined;
        console.warn("cluster: pings are back; resyncing what may have been missed");
        this.gapHandlers.forEach((h) => h(sinceMs));
      }
      return;
    }
    // The shared channel reaches the sender too.
    if (envelope.from === this.instanceId) return;
    const event = envelope.event;
    this.handlers.forEach((h) => h(event));
  }
}

/** Redis pub/sub. Publishing uses the server's main connection; subscribing needs a connection of its own. */
export class RedisClusterBus extends ClusterBus {
  readonly kind = "redis" as const;
  private subscriber?: RedisConnection;

  constructor(private readonly redis: RedisClient, instanceId: string, options: ClusterBusOptions = {}) {
    super(instanceId, options);
  }

  protected async publish(channel: string, payload: string): Promise<void> {
    await this.redis.call("PUBLISH", channel, payload);
  }

  protected async subscribe(channels: string[]): Promise<void> {
    this.subscriber = await connectDuplicate(this.redis, "subscriber");
    this.subscriber.on("message", (_channel, message) => this.received(message));
    this.subscriber.on("close", () => this.subscriptionLost());
    await this.subscriber.subscribe(...channels);
  }

  protected async close(): Promise<void> {
    await this.subscriber?.quit().catch(() => this.subscriber?.disconnect());
  }
}

/**
 * In-process stand-in: with one bus (no Redis) there is nobody to talk to; tests connect several, one per simulated
 * instance, and can cut one off ([MemoryBroker.cut]) to simulate lost events.
 */
export class MemoryBroker {
  private subscribers = new Map<string, Set<MemoryClusterBus>>();
  /** Buses whose events are dropped, both ways. */
  readonly cutOff = new Set<string>();
  /** Instances whose publishes fail (Redis unreachable from there). */
  readonly failing = new Set<string>();

  bus(instanceId: string, options: ClusterBusOptions = {}): MemoryClusterBus {
    return new MemoryClusterBus(this, instanceId, options);
  }

  cut(instanceId: string, cut = true) {
    if (cut) this.cutOff.add(instanceId);
    else this.cutOff.delete(instanceId);
  }

  /** @internal */
  add(channel: string, bus: MemoryClusterBus) {
    if (!this.subscribers.has(channel)) this.subscribers.set(channel, new Set());
    this.subscribers.get(channel)!.add(bus);
  }

  /** @internal */
  remove(bus: MemoryClusterBus) {
    this.subscribers.forEach((set) => set.delete(bus));
  }

  /** @internal */
  publish(from: string, channel: string, payload: string) {
    if (this.failing.has(from)) throw new Error("unreachable");
    if (this.cutOff.has(from)) return;
    for (const bus of this.subscribers.get(channel) ?? []) {
      if (!this.cutOff.has(bus.instanceId)) bus.deliver(payload);
    }
  }
}

export class MemoryClusterBus extends ClusterBus {
  readonly kind = "memory" as const;

  constructor(private readonly broker: MemoryBroker, instanceId: string, options: ClusterBusOptions = {}) {
    super(instanceId, { pingMs: 0, ...options });
  }

  protected async publish(channel: string, payload: string): Promise<void> {
    this.broker.publish(this.instanceId, channel, payload);
  }

  protected async subscribe(channels: string[]): Promise<void> {
    channels.forEach((c) => this.broker.add(c, this));
  }

  protected async close(): Promise<void> {
    this.broker.remove(this);
  }

  /** @internal */
  deliver(payload: string) {
    this.received(payload);
  }

  /** Test hook: the subscription's connection dropped for a moment (and came back at once). */
  dropSubscription() {
    this.subscriptionLost();
  }
}
