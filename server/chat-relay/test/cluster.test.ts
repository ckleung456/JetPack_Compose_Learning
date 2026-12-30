import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MemoryBroker, type MemoryClusterBus } from "../src/cluster/bus.js";
import type { Presence, RemoteSocket } from "../src/cluster/presence.js";
import { CLOSE_RESYNC, CLOSE_UNAUTHORIZED, Hub, type Connection, type HubOptions } from "../src/hub.js";
import { Metrics } from "../src/infra/metrics.js";
import { MemoryMembers } from "../src/members/index.js";
import type { MsgFrame, ServerFrame } from "../src/protocol.js";
import type { PushOptions, PushSender } from "../src/push.js";
import { MemoryRateLimiter } from "../src/ratelimit/index.js";
import { MemorySeq } from "../src/seq/index.js";
import { SqliteStores } from "../src/store/sqlite.js";
import type { Device } from "../src/store/types.js";

/*
 * Two or three hubs in one process, standing in for server instances: one database, one seq counter and member
 * cache (what Redis shares), a MemoryBroker for pub/sub and a shared presence table. RedisPresence's own rules (dead
 * instances, Redis time) are tested against a real Redis in cluster.redis.test.ts.
 */

class FakeConn implements Connection {
  frames: ServerFrame[] = [];
  closed?: { code: number; reason: string };
  id?: string;
  userId?: string;
  auth?: { sid: string; displayName: string };
  deviceId?: string;
  v?: number;
  focusedRoom?: string | null;
  send(frame: ServerFrame) {
    this.frames.push(frame);
  }
  close(code: number, reason: string) {
    this.closed = { code, reason };
  }
  of<T extends ServerFrame["type"]>(type: T) {
    return this.frames.filter((f) => f.type === type) as Extract<ServerFrame, { type: T }>[];
  }
}

class FakePush implements PushSender {
  sent: { devices: Device[]; message: MsgFrame; silent: boolean }[] = [];
  async send(devices: Device[], message: MsgFrame, options: PushOptions = {}) {
    this.sent.push({ devices, message, silent: !!options.silent });
    return [];
  }
}

/** What RedisPresence keeps, in memory: every instance's sockets, and which instances are dead. */
class SharedPresence {
  sockets = new Map<string, { instanceId: string; userId: string; deviceId: string | null }>();
  dead = new Set<string>();
  instances = new Set<string>();
  failing = false;

  for(instanceId: string): Presence {
    const table = this;
    table.instances.add(instanceId);
    return {
      kind: "redis",
      async connected(connId, userId, deviceId) {
        table.sockets.set(`${instanceId}|${connId}`, { instanceId, userId, deviceId });
      },
      async disconnected(connId) {
        table.sockets.delete(`${instanceId}|${connId}`);
      },
      async remote(userIds) {
        if (table.failing) throw new Error("redis down");
        const result = new Map<string, RemoteSocket[]>();
        for (const s of table.sockets.values()) {
          if (s.instanceId === instanceId || table.dead.has(s.instanceId) || !userIds.includes(s.userId)) continue;
          result.set(s.userId, [...(result.get(s.userId) ?? []), { instanceId: s.instanceId, deviceId: s.deviceId }]);
        }
        return result;
      },
      async othersLiveSince() {
        if (table.failing) throw new Error("redis down");
        return [...table.instances].some((id) => id !== instanceId && !table.dead.has(id));
      },
      async start() {},
      async stop() {
        for (const [key, s] of table.sockets) if (s.instanceId === instanceId) table.sockets.delete(key);
      },
    };
  }
}

const hiking = { roomId: "hiking", roomName: "Hiking" };
/** Lets the work a bus event started (a resync reads the database) finish. */
const settle = () => new Promise((resolve) => setImmediate(resolve));

describe("several instances", () => {
  let store: SqliteStores;
  let broker: MemoryBroker;
  let presence: SharedPresence;
  let clock: number;
  let published: { channel: string; kind: string }[];
  const instances = new Map<string, { hub: Hub; bus: MemoryClusterBus; push: FakePush }>();

  const instance = async (id: string, largeRoomMembers?: number, extra: Partial<HubOptions> = {}) => {
    const bus = broker.bus(id, { now: () => clock, silentAfterMs: 10_000, clockMarginMs: 5_000, metrics: extra.metrics });
    const push = new FakePush();
    const seq = shared.seq;
    const hub = new Hub({
      store,
      devices: store,
      push,
      seq,
      limiter: shared.limiter,
      members: shared.members,
      bus,
      presence: presence.for(id),
      authRequired: true,
      largeRoomMembers,
      pushCoalesceMs: 60_000,
      now: () => clock,
      gapRecheckMs: 0,
      ...extra,
    });
    await hub.start();
    instances.set(id, { hub, bus, push });
    return hub;
  };
  let shared: { seq: MemorySeq; limiter: MemoryRateLimiter; members: MemoryMembers };

  const connect = async (hub: Hub, userId: string, deviceId: string | null = `${userId}-phone`, v = 5, rooms = [hiking]) => {
    const conn = new FakeConn();
    hub.attach(conn, userId, `sid-${userId}-${deviceId}`, userId.toUpperCase());
    await hub.receive(conn, JSON.stringify({ type: "hello", rooms, v, ...(deviceId ? { deviceId } : {}) }));
    return conn;
  };
  const send = (hub: Hub, conn: FakeConn, id: string, text = "hi") =>
    hub.receive(conn, JSON.stringify({ type: "send", id, ...hiking, senderName: "x", text, sentAt: 0 }));
  const device = (userId: string, deviceId: string) =>
    store.upsertDevice({ userId, deviceId, provider: "fcm", token: `${userId}-${deviceId}` }, "1.0", 0);
  const pushes = (id: string) => instances.get(id)!.push.sent.map((s) => ({ silent: s.silent, devices: s.devices.map((d) => d.deviceId).sort() }));

  beforeEach(async () => {
    store = new SqliteStores(":memory:");
    broker = new MemoryBroker();
    published = [];
    const publish = broker.publish.bind(broker);
    broker.publish = (from, channel, payload) => {
      published.push({ channel, kind: JSON.parse(payload).event.kind });
      publish(from, channel, payload);
    };
    presence = new SharedPresence();
    clock = 1_000;
    shared = {
      seq: new MemorySeq((roomId) => store.lastSeq(roomId)),
      limiter: new MemoryRateLimiter(() => clock),
      members: new MemoryMembers((roomId) => store.members(roomId), () => clock),
    };
    instances.clear();
  });

  describe("delivery", () => {
    it("reaches a member's socket on another instance, and the sender's sockets there", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alicePhone = await connect(a, "alice", "phone");
      const aliceTablet = await connect(b, "alice", "tablet");
      const bob = await connect(b, "bob");

      await send(a, alicePhone, "m1");

      expect(alicePhone.of("ack")).toHaveLength(1);
      expect(alicePhone.of("msg")).toEqual([]);
      expect(aliceTablet.of("msg").map((m) => m.id)).toEqual(["m1"]);
      expect(bob.of("msg").map((m) => ({ id: m.id, seq: m.seq, senderName: m.senderName }))).toEqual([
        { id: "m1", seq: 1, senderName: "ALICE" },
      ]);
    });

    it("publishes once per instance holding members, however many members are there", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const c = await instance("C");
      const alice = await connect(a, "alice");
      for (const user of ["bob", "carol", "dave"]) await connect(b, user);
      await connect(c, "erin");
      published.length = 0;

      await send(a, alice, "m1");

      expect(published.filter((p) => p.kind === "deliver").map((p) => p.channel).sort()).toEqual([
        "relay:inst:B",
        "relay:inst:C",
      ]);
    });

    it("publishes nothing when every member is on the sending instance", async () => {
      const a = await instance("A");
      await instance("B");
      const alice = await connect(a, "alice");
      const bob = await connect(a, "bob");
      published.length = 0;

      await send(a, alice, "m1");

      expect(published.filter((p) => p.kind === "deliver")).toEqual([]);
      expect(bob.of("msg")).toHaveLength(1);
    });

    it("lets the receiving instance choose message or hint per socket in a large room", async () => {
      const a = await instance("A", 2);
      const b = await instance("B", 2);
      const alice = await connect(a, "alice");
      const showing = await connect(b, "bob");
      await b.receive(showing, JSON.stringify({ type: "focus", roomId: "hiking" }));
      const elsewhere = await connect(b, "carol");
      const old = await connect(b, "dave", null, 2);

      await send(a, alice, "m1");

      expect(showing.of("msg").map((m) => m.id)).toEqual(["m1"]);
      expect(elsewhere.of("msg")).toEqual([]);
      expect(elsewhere.of("room_hint")).toEqual([{ type: "room_hint", roomId: "hiking", seq: 1 }]);
      expect(old.of("msg").map((m) => m.id)).toEqual(["m1"]); // before v3: no hints, the full message
    });

    it("stops reaching a socket once it disconnects", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alice = await connect(a, "alice");
      const bob = await connect(b, "bob");
      b.disconnected(bob);
      published.length = 0;

      await send(a, alice, "m1");

      expect(published.filter((p) => p.kind === "deliver")).toEqual([]);
    });
  });

  describe("push decisions count every instance", () => {
    it("a member connected on another instance gets a silent push to its other devices, not a notification", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alice = await connect(a, "alice");
      await connect(b, "bob", "phone");
      await device("bob", "phone");
      await device("bob", "tablet");

      await send(a, alice, "m1");
      await a.flushPushes();

      expect(pushes("A")).toEqual([{ silent: true, devices: ["tablet"] }]);
      expect(pushes("B")).toEqual([]); // only the instance that stored the message queues its pushes
    });

    it("a member connected nowhere gets a notification", async () => {
      const a = await instance("A");
      await instance("B");
      const alice = await connect(a, "alice");
      await store.addMember("bob", "hiking");
      await shared.members.added("bob", ["hiking"]);
      await device("bob", "phone");

      await send(a, alice, "m1");
      await a.flushPushes();

      expect(pushes("A")).toEqual([{ silent: false, devices: ["phone"] }]);
    });

    it("sockets on a dead instance don't count: the member gets a notification", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alice = await connect(a, "alice");
      await connect(b, "bob", "phone");
      await device("bob", "phone");
      presence.dead.add("B");

      await send(a, alice, "m1");
      await a.flushPushes();

      expect(pushes("A")).toEqual([{ silent: false, devices: ["phone"] }]);
    });

    it("a socket elsewhere that hasn't said which install it is means no silent push", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alice = await connect(a, "alice");
      await connect(b, "bob", null, 2);
      await device("bob", "tablet");

      await send(a, alice, "m1");
      await a.flushPushes();

      expect(pushes("A")).toEqual([]);
    });
  });

  describe("control events reach every instance", () => {
    it("signing out a session closes its socket on another instance, and only that one", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const phone = await connect(b, "bob", "phone");
      const tablet = await connect(b, "bob", "tablet");

      a.closeUser("bob", "sid-bob-phone");

      expect(phone.closed).toEqual({ code: CLOSE_UNAUTHORIZED, reason: "signed out" });
      expect(tablet.closed).toBeUndefined();
    });

    it("signing out everywhere and a password change close sockets on every instance", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const c = await instance("C");
      const here = await connect(a, "bob", "phone");
      const tablet = await connect(b, "bob", "tablet");
      const laptop = await connect(c, "bob", "laptop");

      a.closeUserExcept("bob", "sid-bob-phone");
      expect(here.closed).toBeUndefined();
      expect(tablet.closed?.code).toBe(CLOSE_UNAUTHORIZED);
      expect(laptop.closed?.code).toBe(CLOSE_UNAUTHORIZED);

      a.closeUser("bob");
      expect(here.closed?.code).toBe(CLOSE_UNAUTHORIZED);
    });

    it("a new display name is used by the user's sockets on other instances", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const bob = await connect(b, "bob");
      const alice = await connect(a, "alice");

      a.renameUser("bob", "Robert");
      await send(b, bob, "m1");

      expect(alice.of("msg")[0].senderName).toBe("Robert");
    });

    it("a deleted account's rooms hear about it on every instance", async () => {
      const a = await instance("A");
      const b = await instance("B");
      await connect(a, "alice");
      const bob = await connect(b, "bob");
      const gone = await connect(b, "carol");

      await a.userDeleted("carol", ["hiking"]);

      expect(bob.of("user_deleted")).toEqual([{ type: "user_deleted", userId: "carol" }]);
      expect(gone.closed?.code).toBe(CLOSE_UNAUTHORIZED);
    });
  });

  describe("lost events", () => {
    /** A, B with bob's sockets of every app version on B, and m0 delivered before anything goes wrong. */
    const setUp = async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alice = await connect(a, "alice");
      const sockets = {
        v5: await connect(b, "bob", "phone", 5),
        v4: await connect(b, "bob", "tablet", 4),
        v2: await connect(b, "bob", null, 2),
        noHello: new FakeConn(),
      };
      b.attach(sockets.noHello, "bob", "sid-x", "BOB");
      await send(a, alice, "m0");
      return { a, b, alice, sockets, busA: instances.get("A")!.bus, busB: instances.get("B")!.bus };
    };

    it("when a subscription goes quiet, its instance resyncs each socket the way its app understands", async () => {
      const { a, b, alice, sockets, busB } = await setUp();
      // The timer's pings, every few seconds, each coming back: all good.
      for (clock = 5_000; clock <= 20_000; clock += 5_000) await busB.check();
      expect(b.clusterHealthy).toBe(true);

      broker.cut("B");
      clock = 31_000;
      await busB.check(); // no ping back for 11 s
      expect(b.clusterHealthy).toBe(false);
      clock = 32_000;
      await send(a, alice, "m1");
      await send(a, alice, "m2");
      expect(sockets.v5.of("msg").map((m) => m.id)).toEqual(["m0"]); // lost on the way

      broker.cut("B", false);
      await busB.check();
      await settle();

      expect(b.clusterHealthy).toBe(true);
      // m0 (sent long before the last good ping) isn't included; m1 (seq 2) and m2 (seq 3) are.
      expect(sockets.v5.of("resync")).toEqual([{ type: "resync", rooms: [{ roomId: "hiking", fromSeq: 2 }] }]);
      expect(sockets.v4.of("room_hint")).toEqual([
        { type: "room_hint", roomId: "hiking", seq: 2 },
        { type: "room_hint", roomId: "hiking", seq: 3 },
      ]);
      expect(sockets.v2.closed).toEqual({ code: CLOSE_RESYNC, reason: "resync" });
      expect(sockets.noHello.frames.filter((f) => f.type !== "msg")).toEqual([]); // live messages yes, a resync no
      expect(sockets.noHello.closed).toBeUndefined();
    });

    it("a subscription that drops for a moment resyncs at the next ping, without waiting for a silence", async () => {
      const { a, b, alice, sockets, busB } = await setUp();
      clock = 5_000;
      await busB.check(); // last good ping at 5 s

      clock = 6_000;
      broker.cut("B");
      busB.dropSubscription();
      expect(b.clusterHealthy).toBe(false);
      await send(a, alice, "m1"); // published while B was reconnecting: lost
      broker.cut("B", false); // back right away

      clock = 7_000;
      await busB.check();
      await settle();

      expect(b.clusterHealthy).toBe(true);
      expect(sockets.v5.of("resync")).toEqual([{ type: "resync", rooms: [{ roomId: "hiking", fromSeq: 1 }] }]);
    });

    it("when a publish fails, every instance resyncs once publishing works again", async () => {
      const { a, alice, sockets, busA } = await setUp();
      clock = 50_000;
      broker.failing.add("A");
      await send(a, alice, "m1");
      expect(alice.of("ack")).toHaveLength(2); // stored and acked all the same
      expect(sockets.v5.of("msg").map((m) => m.id)).toEqual(["m0"]);

      broker.failing.delete("A");
      clock = 52_000;
      await busA.check(); // the next publish that works sends the resync
      await settle();

      expect(sockets.v5.of("resync")).toEqual([{ type: "resync", rooms: [{ roomId: "hiking", fromSeq: 2 }] }]);
    });

    it("when presence can't be read, the message stays on this instance and the others resync later", async () => {
      const { a, alice, sockets, busA } = await setUp();
      clock = 50_000;
      presence.failing = true;
      await send(a, alice, "m1");
      expect(sockets.v5.of("msg").map((m) => m.id)).toEqual(["m0"]);

      presence.failing = false;
      await busA.check();
      await settle();

      expect(sockets.v5.of("resync")).toEqual([{ type: "resync", rooms: [{ roomId: "hiking", fromSeq: 2 }] }]);
    });

    it("a resync only lists the rooms that got messages, and leaves out users not in them", async () => {
      const a = await instance("A");
      const b = await instance("B");
      const alice = await connect(a, "alice", "phone", 5, [hiking, { roomId: "chess", roomName: "Chess" }]);
      const bob = await connect(b, "bob", "phone", 5, [hiking, { roomId: "chess", roomName: "Chess" }]);
      const carol = await connect(b, "carol", "phone", 5, [{ roomId: "chess", roomName: "Chess" }]);
      clock = 40_000;
      broker.cut("B");
      await send(a, alice, "m1");
      broker.cut("B", false);

      await b.recover(39_000);

      expect(bob.of("resync")).toEqual([{ type: "resync", rooms: [{ roomId: "hiking", fromSeq: 1 }] }]);
      expect(carol.of("resync")).toEqual([]);
    });
  });

  it("an instance that stops takes its sockets out of presence", async () => {
    const a = await instance("A");
    const b = await instance("B");
    await connect(b, "bob");
    expect([...presence.sockets.values()].map((s) => s.instanceId)).toEqual(["B"]);

    await b.stop();

    expect(presence.sockets.size).toBe(0);
    await a.stop();
  });

  describe("after Redis restarts", () => {
    afterEach(() => {
      vi.useRealTimers();
    });

    /** A gap on [id]'s own subscription: the drop, then a ping that comes back. */
    const gap = async (id: string) => {
      const bus = instances.get(id)!.bus;
      clock += 1_000;
      bus.dropSubscription();
      clock += 1_000;
      await bus.check();
      await settle();
      await settle();
    };

    it("a single instance skips the resync after a gap: its own sockets are reached directly, nothing was lost", async () => {
      const a = await instance("A");
      const alice = await connect(a, "alice");
      const bob = await connect(a, "bob");
      await send(a, alice, "m1");

      await gap("A");

      expect(bob.of("msg").map((m) => m.id)).toEqual(["m1"]);
      expect(bob.of("resync")).toEqual([]);
    });

    it("with no other instance in sight yet, waits a heartbeat for theirs before deciding it's alone", async () => {
      const a = await instance("A", undefined, { gapRecheckMs: 30 });
      const alice = await connect(a, "alice");
      const bob = await connect(a, "bob");
      await send(a, alice, "m1");
      presence.instances.clear(); // Redis restarted empty
      presence.instances.add("A");

      const bus = instances.get("A")!.bus;
      bus.dropSubscription();
      await bus.check();
      presence.instances.add("B"); // B's heartbeat is back within the wait
      await new Promise((r) => setTimeout(r, 60));
      await settle();

      expect(bob.of("resync")).toEqual([{ type: "resync", rooms: [{ roomId: "hiking", fromSeq: 1 }] }]);
    });

    it("resyncs when presence can't be read, the safe side", async () => {
      const a = await instance("A");
      const alice = await connect(a, "alice");
      const bob = await connect(a, "bob");
      await send(a, alice, "m1");
      presence.failing = true;

      await gap("A");

      expect(bob.of("resync")).toHaveLength(1);
    });

    it("resyncs up to resyncPerSecond sockets at once", async () => {
      const a = await instance("A", undefined, { resyncPerSecond: 10 });
      const alice = await connect(a, "alice");
      const others = await Promise.all(["b", "c", "d", "e"].map((u) => connect(a, u)));
      await send(a, alice, "m1");

      await a.recover(0);

      for (const conn of [alice, ...others]) expect(conn.of("resync")).toHaveLength(1);
    });

    it("spreads more than that at random over count / resyncPerSecond seconds, skipping sockets closed meanwhile", async () => {
      vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
      let n = 0;
      const a = await instance("A", undefined, { resyncPerSecond: 10, random: () => (n++ % 30) / 30 });
      const users = Array.from({ length: 30 }, (_, i) => `u${i}`);
      const conns: FakeConn[] = [];
      for (const u of users) conns.push(await connect(a, u, `${u}-phone`, u === "u29" ? 2 : 5));
      await send(a, conns[0], "m1");
      const told = () => conns.filter((c) => c.of("resync").length > 0 || c.closed).length;

      await a.recover(0);
      a.disconnected(conns[28]); // its turn (delay 28/30 of the window) comes after it closed

      expect(told()).toBe(0); // every turn is a timer, even one drawn at 0
      vi.advanceTimersByTime(1_500); // half of the 3 s window: delays 0, 100 ... 1,500 ms (one may be the closed one)
      expect(told()).toBeGreaterThanOrEqual(15);
      expect(told()).toBeLessThanOrEqual(16);
      vi.advanceTimersByTime(1_500);
      expect(told()).toBe(29); // all but the closed one
      expect(conns[28].of("resync")).toEqual([]);
      expect(conns[29].closed?.code).toBe(CLOSE_RESYNC); // a v2 app is spread the same way, then closed
    });

    it("caps the window at resyncMaxSpreadMs, and stop() cancels resyncs still waiting", async () => {
      vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
      const a = await instance("A", undefined, { resyncPerSecond: 1, resyncMaxSpreadMs: 1_000, random: () => 0.99 });
      const conns: FakeConn[] = [];
      for (const u of ["u1", "u2", "u3", "u4"]) conns.push(await connect(a, u));
      await send(a, conns[0], "m1");

      await a.recover(0); // 4 sockets at 1/s would be 4 s; capped to 1 s
      vi.advanceTimersByTime(1_000);
      expect(conns.every((c) => c.of("resync").length === 1)).toBe(true);

      await a.recover(0);
      await a.stop();
      vi.advanceTimersByTime(1_000);
      expect(conns.every((c) => c.of("resync").length === 1)).toBe(true);
    });
  });

  describe("metrics", () => {
    it("count messages, the members looked up per message, and the publishes it took", async () => {
      const metrics = new Metrics();
      const a = await instance("A", undefined, { metrics });
      const b = await instance("B");
      const alice = await connect(a, "alice");
      await connect(b, "bob");
      await connect(b, "carol");

      await send(a, alice, "m1");
      await send(a, alice, "m2");

      expect(metrics.value("relay_messages_total")).toBe(2);
      expect(metrics.value("relay_presence_lookup_users_count")).toBe(2);
      expect(metrics.value("relay_presence_lookup_users_sum")).toBe(6); // 3 members, twice
      expect(metrics.value("relay_presence_lookup_seconds_count")).toBe(2);
      expect(metrics.value("relay_cluster_publishes_total", 'kind="deliver"')).toBe(2); // one per message: B
      expect(metrics.value("relay_sockets")).toBe(1);
      expect(metrics.value("relay_users_connected")).toBe(1);
      expect(metrics.value("relay_cluster_healthy")).toBe(1);
    });

    it("count gaps by cause, resyncs by trigger, and the sockets told by form", async () => {
      const metrics = new Metrics();
      const a = await instance("A");
      const b = await instance("B", undefined, { metrics });
      const alice = await connect(a, "alice");
      await connect(b, "bob", "bob-phone", 5);
      await connect(b, "carol", "carol-phone", 4);
      await connect(b, "dave", "dave-phone", 2);
      await send(a, alice, "m1");

      const busB = instances.get("B")!.bus;
      busB.dropSubscription();
      expect(metrics.value("relay_cluster_healthy")).toBe(0);
      clock += 1_000;
      await busB.check();
      await settle();
      await settle();

      expect(metrics.value("relay_cluster_gaps_total", 'cause="dropped"')).toBe(1);
      expect(metrics.value("relay_resyncs_total", 'trigger="gap"')).toBe(1);
      for (const form of ["resync", "hints", "close"]) expect(metrics.value("relay_resync_sockets_total", `form="${form}"`)).toBe(1);
    });

    it("count a gap skipped because the instance was alone", async () => {
      const metrics = new Metrics();
      const a = await instance("A", undefined, { metrics });
      await connect(a, "alice");

      const bus = instances.get("A")!.bus;
      bus.dropSubscription();
      clock += 1_000;
      await bus.check();
      await settle();
      await settle();

      expect(metrics.value("relay_resyncs_skipped_total")).toBe(1);
      expect(metrics.value("relay_resyncs_total", 'trigger="gap"')).toBeUndefined();
    });
  });
});
