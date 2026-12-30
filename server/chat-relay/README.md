# chat-relay

The server behind the app's accounts and chat (`features/feature-auth`, `features/feature-chat`). It:

- registers and signs in accounts (email + password) and issues access and refresh tokens (`/v1/auth/*`);
- runs the WebSocket the app connects to while it's in the foreground (`/ws`). The socket opens only with a valid
  access token;
- keeps users, rooms, members and messages, so apps catch up after being offline and room search / "name already
  taken" are answered authoritatively. Every message gets a per-room sequence number (`seq`), and that number is the
  sync cursor;
- sends a push (FCM, HMS Push Kit for Huawei phones without Google Play services, or JPush for
  Xiaomi/OPPO/vivo/Honor/Meizu phones in mainland China) to every device of members who have no open connection;
- rate-limits REST calls and chat sends;
- in production, serves only over TLS (its own certificate, or behind a TLS proxy) and refuses plain HTTP; see
  [TLS](#tls). The app pins the server's public key.

The wire protocol (v5) is documented in `src/protocol.ts` and mirrored by the app's `ChatFrames.kt`. Older apps keep
working: v2 apps just don't get the v3 frames (`sync_done`, `history_result`, `room_hint`), only a hello that says
v >= 4 gets the v4 `welcome` (see [Retries](#retries-and-idempotency)), and only v5 apps get `resync` (older ones are
resynced with hints or a reconnect, see [Several instances](#several-instances)).

## Fan-out

A message is stored once, in its room's log (read fan-out): members catch up with `sync`, reading from their own
cursor. Live delivery happens right after the message is stored, and depends on each member's state:

| Member | Room of ≤ `LARGE_ROOM_MEMBERS` | Larger room |
|---|---|---|
| Connected on some device | `msg` to each socket; a **silent** push (stored, no notification) to their installs without a socket | `msg` to sockets showing the room (`focus`), a `room_hint` to the other v3 sockets (the app syncs on it); no push |
| Not connected | Notification push to every install | Notification push, at most one per room per `PUSH_COALESCE_MS` |

The sender's other sockets get the message too. Silent pushes go to FCM and HMS installs only (JPush always shows a
notification), and only when every socket of the user said which install it is (`hello.deviceId`).

Pushes leave the sender's path: they go to a queue (a Redis stream shared by the instances, else in-process), so a
slow push service doesn't hold up the sender's next frame. A push is best effort; anything it doesn't deliver arrives
with the next sync. Room membership for fan-out
comes from a cache (a Redis set per room, else memory) kept in step on join, leave and hello.

A sync answers each room with at most 200 messages, the newest, followed by `sync_done {upToSeq, truncated,
oldestSeq}`. The app resumes from `upToSeq` and loads what a truncated sync left out with `history {beforeSeq}` when
the user scrolls back. A socket that stops reading (over 1 MiB unsent) is dropped; the app reconnects and syncs.

## Several instances

With `REDIS_URL` set, any number of server processes can run behind a load balancer that passes WebSockets through.
No sticky sessions: any instance takes any socket. Each instance holds its own sockets; Redis connects them.

**Which mode am I in?** The mode follows from whether Redis is configured, not from the environment: the same code
runs locally, on staging and in production, and the startup log says which (`Modes: ... cluster=single|redis`).

| How it runs | Mode | What runs |
|---|---|---|
| `npm run dev`, no `REDIS_URL` | `cluster=single` | One process delivers to its own sockets. No pub/sub, presence, resync or Redis reconnects: none of this section applies |
| One instance with Redis (`docker compose --profile relay`) | `cluster=redis`, alone | Sessions and the push stream in Redis, so [persistence](#redis-restarts-and-failover) matters. Presence and pings run but cost little, and a gap with no other instance in sight resyncs nothing |
| Several instances (`--profile cluster`, production) | `cluster=redis` | All of it |

There is deliberately no switch to turn the cluster parts off while using Redis: an instance scaled out with them off
wouldn't fail, it would just not forward messages to the others' sockets, and their users would get pushes instead.

| Redis | What for |
|---|---|

| Redis | What for |
|---|---|
| `relay:instances` sorted set | Each instance's heartbeat (every 5 s, Redis server time). Silent for 20 s: dead, and its sockets stop counting |
| `presence:{userId}` hash | The user's sockets: `{instanceId}\|{connId}` → install id. Read once per message for all the room's members |
| `relay:inst:{instanceId}` channel | Messages for the sockets on that instance |
| `relay:all` channel | Sign out (one session, everywhere, all but one), rename, account deleted, resync: every instance acts on its own sockets |
| `relay:push` stream, group `pushers` | Push jobs, run once by any instance; `relay:push:dead` keeps the ones that failed 5 times |

**A message.** The instance that took the `send` stores it, acks it, and delivers it to its own sockets. It then reads
presence for the room's members and publishes one `deliver` event per *other* instance holding any of their sockets,
with the list of those users. That instance sends each of its sockets the message, or a `room_hint` in a large room
it isn't showing: the same rule as for a single process, applied where the socket's state is. A 5,000-member room on
4 instances is 3 publishes. Push decisions count sockets on every live instance ("connected somewhere").

**Lost events.** Pub/sub is at most once, and the app moves a room's sync watermark on live messages, so a message
lost between instances could stay missing even after the next sync. The message itself is always stored first, so
the instances find out what may have been missed and tell the sockets:

- each instance pings its own channel every 2 s. When its subscription connection drops (even for a moment: it
  reconnects within milliseconds, and what was published meanwhile is gone) or the pings stop coming back for 10 s,
  events may be lost (`/readyz` fails meanwhile); at the next ping that comes back it resyncs its sockets from the
  last good one;
- an instance whose publish fails (or that couldn't read presence) asks every instance, at its next publish that
  works, to resync from the time of the failure;
- a resync reads which of its sockets' rooms got messages since then (minus 5 s for clock skew) and tells each socket
  in the form its app understands: v5 apps get one `resync {rooms: [{roomId, fromSeq}]}` and sync those rooms from
  before `fromSeq`; v3/v4 apps get a `room_hint` per message (at most 50 per room); older apps have their socket
  closed (1012) and sync when they reconnect.

**Pushes.** Jobs go to the `relay:push` stream; each instance reads it as one consumer of the `pushers` group and
acknowledges a job once sent. A job an instance took and never acknowledged (it died) is taken over by another after
60 s, so a push can go out twice, never zero times; a job that failed 5 times moves to `relay:push:dead`. If the stream
can't be written, the job runs on the instance that queued it.

Needs Redis 6.2 or later, one node (or Sentinel): the Lua scripts use several keys at once, which Redis Cluster
only allows within one hash slot.

### Redis restarts and failover

**Run Redis with persistence:** `appendonly yes` with `appendfsync everysec` (loses at most about a second), or a
managed Redis with persistence and a replica. Redis holds the refresh-token sessions: restarting it empty signs
everyone out, and also clears rate-limit windows and idempotency keys. The rest recovers by itself:

| After Redis comes back | What happens |
|---|---|
| Connections | Every connection (main, subscriber, push reader) reconnects after a random wait between 0 and min(3 s, 100 ms × 2^attempt): exponential so a long outage costs a few attempts a minute, random over the whole range ("full jitter") so the instances don't retry in step. Meanwhile commands fail at once instead of queueing |
| Failover | An old primary that became a replica answers writes with `READONLY`; that reconnects the connection, which then reaches the new primary |
| Subscriptions | ioredis subscribes again; the drop counts as a gap (see Lost events) |
| Presence | Each instance's heartbeat (every 5 s) returns the previous one. If that is missing (Redis restarted empty) or older than 20 s (this instance stalled, and the others may have deleted its sockets as dead), the instance writes all its sockets again. Every 10 min it does so anyway, renewing their 24 h TTL. Until then, messages for those users are pushed instead of forwarded |
| Seq counters | A missing counter is seeded from the database's highest seq: seqs never repeat |
| Push stream | A missing consumer group is created again, from the start of the stream |
| Resync | Every instance resyncs at about the same moment, and each socket told syncs right away. Up to 200 sockets per instance are told at once; more are spread at random over count / 200 seconds, at most 30 s, so the database sees a steady load rather than everyone in the same second. An instance that had no other instance in sight since the gap (checked again after one heartbeat, in case theirs aren't back yet) resyncs nothing: its own sockets never go through Redis |

**High availability.** Run a primary with at least one replica and automatic failover:

- **Managed Redis** (ElastiCache, Memorystore, Azure Cache): one endpoint that moves to the new primary. Set
  `REDIS_URL` to it (`rediss://` for TLS); the `READONLY` reconnect above covers the moment it moves.
- **Self-hosted, with Sentinel:** set `REDIS_SENTINELS` (e.g. three sentinels on separate hosts, quorum 2) and
  `REDIS_SENTINEL_NAME` instead of `REDIS_URL`. Every connection asks the sentinels for the primary, listens to them
  for a failover and moves at once (tested against a real failover: writes and pub/sub carried on within about a
  second, and no presence was lost, since the replica had it). Sentinel connections don't use TLS here: keep them on a
  private network.

Redis Cluster isn't supported, on purpose: one node has headroom well beyond this server's load (see [Metrics](#metrics)
for when that changes), and the Lua scripts keep several keys together, which Cluster only allows within one slot.

**Probes.** Use `/readyz` for readiness only, never for liveness. It fails while this instance's subscription is
silent or Redis is down; as readiness that only stops new traffic, which couldn't sign in meanwhile anyway. As a
liveness probe, one Redis blip would restart every instance at once and reconnect every client, the worst herd there
is. `/healthz` answers as long as the process runs: use that for liveness.

Try it: `JWT_SECRET=$(openssl rand -base64 48) docker compose --profile cluster up --build` runs two instances behind
nginx on `:8080`.

### Metrics

`GET /metrics` in the Prometheus text format, per instance. With `METRICS_PORT` they are served on a listener of
their own (plain HTTP, nothing else on it: expose it to the cluster's network only, e.g. a pod port the Service
doesn't publish); without it, on `PORT`, open in development and in production only with `METRICS_TOKEN`
(`Authorization: Bearer <token>`, also wanted on `METRICS_PORT` when set). Scrapes skip the rate limit and touch
neither Redis nor the database, so they keep working while those are down.

| Metric | What it tells |
|---|---|
| `relay_messages_total` | Messages stored here |
| `relay_presence_lookup_seconds`, `relay_presence_lookup_users` | Per message: how long reading where its recipients are took, and how many members that read covered. **The first scaling limit**: in big rooms each message reads every member |
| `relay_cluster_publishes_total{kind}` | Events sent to other instances; `kind="deliver"` / `relay_messages_total` is publishes per message |
| `relay_cluster_publish_failures_total`, `relay_cluster_gaps_total{cause}`, `relay_cluster_healthy` | Lost-event risk: failed publishes, subscription drops or silences, and whether this instance hears its own pings |
| `relay_resyncs_total{trigger}`, `relay_resyncs_skipped_total`, `relay_resync_sockets_total{form}` | Resyncs after gaps, the ones skipped (instance alone), and sockets told, by app version |
| `relay_presence_rewrites_total{reason}`, `relay_presence_rewritten_sockets_total` | Presence written again: `lost` (Redis came back empty), `stale` (this instance stalled), `renew` (TTL) |
| `relay_redis_command_seconds{command}`, `relay_redis_command_errors_total{command,error}`, `relay_redis_up` | Redis as this instance sees it: latency per command (EVAL = the Lua scripts), errors by Redis's code (`BUSYGROUP` at startup is expected; `connection` means no answer) |
| `relay_sockets`, `relay_users_connected` | Load on this instance |
| `relay_event_loop_delay_seconds{quantile}`, `relay_process_resident_memory_bytes` | The process: everything shares one thread, so a slow Lua call or a blocking query shows up here as delay for every socket. Delay is since the previous scrape (one scraper per instance) |

**When to take the next step** (see the scaling path in Limitations), on Redis's side too: CPU of the Redis process
above ~60% sustained (it runs commands on one core), `SLOWLOG GET` showing scripts over 5 ms (`CONFIG SET
slowlog-log-slower-than 5000`), or memory above ~70% of `maxmemory`. A Redis exporter (e.g. `oliver006/redis_exporter`)
puts those in Prometheus. Here: `histogram_quantile(0.99, rate(relay_presence_lookup_seconds_bucket[5m]))` above a
few ms, or `relay_presence_lookup_users` in the thousands, means big rooms are what to fix first.

## Modes: production services when present, local stand-ins otherwise

Each piece of infrastructure is used only when it is configured **and** its npm package loaded (they are
`optionalDependencies`). Otherwise the server falls back to a local stand-in, so `npm run dev` works with nothing
installed. The startup log says which mode each piece runs in, e.g. `Modes: db=sqlite redis=memory cluster=single jwt=mock push=disabled auth=required`.
`/readyz` reports the same and pings Postgres and Redis.

| Piece | Production (when set) | Fallback | What the fallback can't do |
|---|---|---|---|
| Database | Postgres (`DATABASE_URL`, `pg`): hash-partitioned tables | SQLite file (`DB_PATH`, built-in `node:sqlite`); keeps the last 500 messages per room | Run more than one server process; hold large history |
| Sessions | Redis (`REDIS_URL`, `ioredis`): refresh tokens in hashes, a SET of sessions per user, rotation and "sign out everywhere" as atomic Lua scripts | In-memory maps, swept every 1,000 writes for what Redis would have expired (tokens, sessions, token versions after a day) | Survive a restart (everyone signs in again) |
| Rate limits | Redis sliding window (Lua) | In-memory; each key keeps its own window, so cleaning up idle keys never cuts a 15-minute or 1-hour count short | Limits shared across processes |
| Message `seq` | Redis `INCR` per room, seeded from the database's `last_seq`; the database keeps the final value | In-memory counter seeded the same way | Several processes |
| Room members (fan-out cache) | A Redis set per room, updated on join and leave, expiring after 5 minutes | In-memory cache; expired rooms are dropped every 1,000 reads | Several processes |
| Delivery between instances | Redis pub/sub and presence, see [Several instances](#several-instances) | This process's sockets only | Several processes |
| Push queue | A Redis stream with a consumer group: durable, shared, at least once | In-process queue with 4 workers | Survive a restart (queued pushes are lost; messages aren't) |
| Access tokens | HS256 JWT (`JWT_SECRET` of at least 32 bytes, `jose`) | Unsigned mock tokens (`mock.<payload>.unsigned`): anyone can forge one | Anything real. **Refused when `NODE_ENV=production`** |

Every process also caches token versions for 30 s in front of Redis or the memory store, holding at most 10,000 users
and dropping expired entries as it goes.

Passwords are always hashed for real (scrypt, from `node:crypto`). In production (`NODE_ENV=production`) the server
refuses to start if Postgres or Redis is configured but unreachable, if the JWT secret is missing, or if the schema
hasn't been migrated.

## Run locally

Requires Node 22.13+ (for the built-in `node:sqlite`).

```sh
npm install
cp .env.example .env    # optional: port, database path, tokens, push credentials
npm run dev             # REST on http://localhost:8080/v1, WebSocket on ws://localhost:8080/ws
npm test                # with REDIS_URL set, also the Redis tests (sessions, presence, pub/sub, push stream)

# In another terminal: a second chat user that signs in (or registers), joins a room and sends what you type
npm run peer -- --room "Test" --name Alex
```

`npm run dev`, `npm start`, `npm run peer` and `npm run db:migrate` read `.env` when it exists
(`--env-file-if-exists`).

The Android emulator reaches the server at `10.0.2.2:8080`. These are the app's defaults: `AUTH_API_BASE_URL=http://10.0.2.2:8080/`
and `CHAT_RELAY_WS_URL=ws://10.0.2.2:8080/ws`. For a phone:
- **On USB:** run `adb reverse tcp:8080 tcp:8080`, then set `AUTH_API_BASE_URL=http://localhost:8080/` and
  `CHAT_RELAY_WS_URL=ws://localhost:8080/ws` in the app's `local.properties`.
- **On the same Wi-Fi:** set both URLs to your computer's local IP (e.g. `http://192.168.1.20:8080/` and
  `ws://192.168.1.20:8080/ws`); the server listens on every interface. The debug build allows plain HTTP only to local
  addresses like this one, and won't build with a public host over `http://`.

### Over TLS, for the app's staging build

```sh
npm run tls:dev                                   # once: a test CA, a certificate for 10.0.2.2/127.0.0.1/localhost and a spare key in certs/
TLS_CERT_PATH=certs/server.crt TLS_KEY_PATH=certs/server.key PORT=8443 npm run dev
```

`tls:dev` prints the `STAGING_SERVER_PINS` and `STAGING_CA_CERT` lines for the app's `local.properties`; then
`./gradlew :app:installStaging`. See [TLS and certificate pinning](../../docs/features/auth.md#tls-and-certificate-pinning).

The full step-by-step guide is in [docs/features/chat.md](../../docs/features/chat.md#testing-locally-with-the-relay-server).

### With Postgres and Redis

```sh
docker compose up -d                       # postgres:17 and redis:7
# then in .env:
#   DATABASE_URL=postgres://chat:chat@localhost:5432/chat
#   REDIS_URL=redis://localhost:6379
#   JWT_SECRET=<openssl rand -base64 48>
npm run db:migrate                         # schema + partitions; safe to run again
npm run dev                                # Modes: db=postgres redis=redis jwt=jose ...
REDIS_URL=redis://localhost:6379 npm test  # also runs the session and cluster tests against Redis
REDIS_SENTINELS=localhost:26379 npx vitest run test/sentinel.redis.test.ts  # a real failover (test setups only!)
```

## Schema and partitions

`migrations/001_init.sql` creates the tables (`002_deleted_users.sql` adds two small ones for deleted accounts) and
`npm run db:migrate` creates their hash partitions. The migration
script is idempotent and holds an advisory lock, so concurrent deploys don't race. Partition counts can be changed
when the tables are first created: `npm run db:migrate -- --messages 64 --room-members 32 --users 16 --rooms 16 --devices 16`.

| Table | Partitioned by | Partitions | Notes |
|---|---|---|---|
| `users` | `HASH (id)` | 16 | UUIDv7 ids (time-ordered, so inserts stay index-friendly); `token_version` is bumped by "sign out everywhere" |
| `user_emails` | none | — | Global unique email → user id. A unique index on a partitioned table must include the partition key, so email uniqueness lives here |
| `rooms` | `HASH (room_id)` | 16 | `last_seq` is the room's latest message number |
| `room_members` | `HASH (room_id)` | 32 | Fan-out reads members by room (one partition); "my rooms" uses a per-partition index on `user_id` |
| `messages` | `HASH (room_id)` | 64 | PK `(room_id, seq)`; `UNIQUE (room_id, client_msg_id)` makes resends idempotent |
| `devices` | `HASH (user_id)` | 16 | One row per signed-in install: push provider and token |
| `deleted_users` | none | — | One row per deleted account; messages fetched later from it carry `senderDeleted` |
| `room_deleted_senders` | none | — | The rooms each deleted account was in, so a sync of the room lists it (`sync_done.deletedSenders`) |

Hash partitioning on `room_id` keeps a room's messages and members together, so the hot paths (send, fan-out, sync)
each touch one partition. 64 message partitions put a few billion rows within reach before any single partition grows
unwieldy. Changing a count later means a new table and a data copy, so the migration warns if existing partitions use
a different modulus.

## API

All bodies are JSON. Errors are `{"error": {"code", "message"}}`, and a 429 carries `Retry-After`.

| Route | Auth | |
|---|---|---|
| `POST /v1/auth/register` `{email, password, displayName, deviceId}`, optional `Idempotency-Key` header | — | 201 + token bundle; 409 `email_taken`. See [Retries](#retries-and-idempotency) for the key |
| `POST /v1/auth/login` `{email, password, deviceId}` | — | Token bundle; 401 `invalid_credentials` (same answer and timing for unknown emails). Replaces any session this device already had |
| `POST /v1/auth/refresh` `{refreshToken}` | — | A new pair; the old refresh token stops working. Reusing a rotated token revokes that session (401), forgets its device's push token and closes its socket, except for a retry within the grace period |
| `POST /v1/auth/logout` `{deviceId?}` | Bearer | Ends this session, removes the device's push token, closes its socket |
| `POST /v1/auth/logout-all` | Bearer | Ends every session of the account; its access tokens stop working at once, and every push token of the account is forgotten |
| `POST /v1/auth/password` `{currentPassword, newPassword, deviceId}` | Bearer | A new token bundle for this device. Every other device is signed out: sessions, already issued access tokens, push registrations and sockets. 403 `wrong_password` (not 401, which apps take for an expired session); wrong passwords count against the account like logins |
| `GET /v1/auth/session` | Bearer | The session the token belongs to |
| `GET /v1/me`, `PATCH /v1/me {displayName}` | Bearer | The account; a new display name is used for the next messages |
| `DELETE /v1/me` `{password}` → 204 | Bearer | Deletes the account: user, email (free to register again), sessions, push registrations and memberships. Its messages stay under the name they were sent with and are flagged as from a deleted account (see below). 403 `wrong_password` |
| `PUT /v1/devices/:deviceId {provider, token, appVersion?}` | Bearer | Where to push for this install (`fcm`, `hms`, `jpush`) |
| `DELETE /v1/devices/:deviceId` | Bearer | |
| `PUT /v1/rooms/:roomId/membership {roomName}` → `{room}` | Bearer | Joins the room, creating it if needed (as the socket's `join`); `roomName` must match the id (`400 invalid_room`). 30 joins and leaves a minute per user. 429 over the room creation limit, 409 `too_many_rooms` over the membership cap |
| `DELETE /v1/rooms/:roomId/membership` → 204 | Bearer | Leaves the room. The app uses these two to finish a pending join or leave in the background, without a socket |
| `GET /healthz`, `GET /readyz` | — | Liveness; readiness and modes |
| `GET /ws` (upgrade) | Bearer header (in development also `?access_token=`, which production refuses because URLs end up in access logs) | 401 before the upgrade if the token is bad. When the token expires the socket is closed with code 4401, and the app reconnects with a refreshed one |

"Bearer" means a valid access token **whose session still exists**: every route checks it, so a token stops working
the moment its device signs out (or is signed out by a password change), not when it expires.

A token bundle is `{tokenType, accessToken, accessExpiresAt, refreshToken, refreshExpiresAt, user, yelp}`, with times
in epoch milliseconds. The access token lives 15 minutes (`ACCESS_TTL_S`) and the refresh token 30 days
(`REFRESH_TTL_S`). `yelp` is `{apiKey, expiresAt}` when `YELP_API_KEY` is set, or null. Handing a third-party key to
clients is a demo shortcut. In production, proxy Yelp through the server or mint short-lived credentials.

**Pushes go only to signed-in installs.** A push registration counts while its device still has a session: a device
signed out by `logout-all`, by refresh-token reuse or by its session expiring gets no more pushes (they carry the
message text), and its registration is deleted when the next push finds it. The app registers again after every
sign-in and app start. Anonymous mode, which has no sessions, pushes to every registered install as before.

Rate limits: 60 requests/min per IP overall; login 5/min per IP and email (and 20/min per IP); register 3/min per IP;
refresh 10/min; WebSocket connects 30/min per IP; chat sends 20 per user and 200 per room every 10 s. An over-limit
send is answered with an `error` frame (`rate_limited`, `retryAfterMs`) and the socket stays open. A client that
floods frames is still disconnected (1008).

**Wrong passwords per account:** 5 in 15 minutes, from any IP, across login, password change and account deletion.
Only failures count, so the owner signing in doesn't use it up; past the limit even the right password gets 429 until
the oldest failure is 15 minutes old. An unknown email is limited the same way, so answers don't tell which emails
exist. The trade-off: someone can lock an account for 15 minutes by guessing on purpose. Concurrent guesses can pass
the limit by a few, within the per-IP limits.

**Rooms:** rooms are public (see Limitations), so creating them is what's limited: 20 new rooms per user per hour,
whichever way they are made (`create`, `join`, `send`, `hello`, REST join). Joining a room that exists is free. A user
can be in at most 500 rooms. Over the limits, `create` / `join` get an `error` frame with their `reqId` (`rate_limited`
with `retryAfterMs`, or `too_many_rooms`), a `send` to a new room gets `rate_limited` with its `id`, and a `hello`
keeps every existing room but only as many new ones as the hour allows.

**Names:** room and display names lose invisible characters (control characters, text-direction overrides, zero-width
space, word joiner, soft hyphen, BOM...), whitespace runs become one space, and they are trimmed. Emoji are kept,
including the joiners, variation selectors and tag characters they are built from. The app applies the identical rule
(`core/domain/Names.kt`); `test/fixtures/names.json` runs against both.

**Deleted accounts:** messages from a deleted account keep their name. Connected members of its rooms get
`{"type":"user_deleted","userId"}`; a later `sync` or `history` flags its messages `senderDeleted: true`, and the
room's `sync_done` lists `deletedSenders`, so an app that was offline labels the copies it has. The app shows
"Deleted user" with the name.

### Retries and idempotency

A request can succeed on the server while its response is lost (a timeout, a dropped connection, the app killed).
The client then retries, and each endpoint is built so the retry does no harm:

| Request | What a retry does |
|---|---|
| Chat `send` | Deduplicated by the message id: the retry is re-acked with the same seq, never stored twice |
| `POST /v1/auth/refresh` | The just-rotated token is accepted again for `REFRESH_REUSE_GRACE_S` (60 s), as long as its successor was never used. The retry gets a fresh pair and the lost one is retired; showing the lost one later counts as reuse. Reuse after the successor was used, or after the grace period, still revokes the session |
| `POST /v1/auth/register` | With an `Idempotency-Key` (8-128 of `A-Z a-z 0-9 - _`), a retry of the same request answers 201 with the account the first attempt created, after checking the password. The same key with other data is 422 `idempotency_key_reused`; while the first attempt still runs, 409 `request_in_progress`. A failed attempt frees the key. Keys are kept 10 minutes (Redis, else memory) and never store tokens. Without a key a retry is 409 `email_taken`, as before |
| `POST /v1/auth/login` (and register) | One session per device and account: signing in again replaces the device's previous session, so retries don't pile up sessions |
| `create` (WebSocket) | Re-creating a room you created answers `created: true`; only someone else's room is `created: false` |
| `join` / `leave` (WebSocket) | A hello that says v >= 4 is answered with `{"type":"welcome","v":4}`, which tells the app it may send a `reqId`. With a `reqId`, answered by `join_result` / `leave_result` once the membership is stored or removed; joining a room you're in, or leaving one you're not in, answers the same. Without a `reqId` they stay unanswered, as for older apps. The app keeps an unconfirmed join or leave as pending and retries it on every reconnect (or when the user taps Retry), and in the background over `/v1/rooms/:id/membership`; the next `hello` (which replaces the server's memberships) also settles one whose answer was lost |
| Any WebSocket frame that fails on the server | Answered with `{"type":"error","code":"internal"}` carrying the frame's `reqId`, or the message `id` for a `send`, so the app fails the request (or marks the message for resend) at once instead of waiting for a timeout |
| `logout`, `DELETE /v1/devices/:id`, `PUT /v1/devices/:id`, `PATCH /v1/me`, `PUT` / `DELETE /v1/rooms/:id/membership` | Already idempotent |

Room seq numbers can have gaps: a seq taken by an attempt that lost a race, or that failed to store, is never reused.
Clients sync with `seq > cursor`, so a gap is harmless.

## Environment

| Variable | Default | |
|---|---|---|
| `PORT` | `8080` | |
| `DB_PATH` | `./data/chat.db` | SQLite file, used when `DATABASE_URL` is blank |
| `DATABASE_URL`, `REDIS_URL` | blank | See the modes table |
| `REDIS_SENTINELS`, `REDIS_SENTINEL_NAME`, `REDIS_PASSWORD`, `REDIS_SENTINEL_PASSWORD` | blank, `mymaster` | Redis through Sentinel instead of `REDIS_URL` (never both): sentinels as `host:port,host:port`, the primary's name in them, the passwords. See [Redis restarts and failover](#redis-restarts-and-failover) |
| `METRICS_PORT`, `METRICS_TOKEN` | blank | Prometheus metrics: on a port of their own, or on `PORT` (open in development; in production only with the token). See [Metrics](#metrics) |
| `JWT_SECRET`, `JWT_ISSUER` | blank, `chat-relay` | |
| `ACCESS_TTL_S`, `REFRESH_TTL_S` | `900`, `2592000` | |
| `REFRESH_REUSE_GRACE_S` | `60` | How long a just-rotated refresh token may be sent again (a retry after a lost response). `0` turns it off |
| `YELP_API_KEY` | blank | Sent to signed-in apps for the Business tab |
| `AUTH_REQUIRED` | `true` | `false` restores the old anonymous mode (the user id comes from `hello`). SQLite only, never in production |
| `TRUST_PROXY` | `false` | Behind a reverse proxy: which proxies to believe about the client IP (`X-Forwarded-For`) and whether the client used TLS (`X-Forwarded-Proto`). Their count (`1`), or their addresses and ranges (`10.0.0.0/8,127.0.0.1`). `true` trusts every hop, so clients can fake their IP: development only, refused in production. See [Behind a proxy](#behind-a-proxy) |
| `TLS_CERT_PATH`, `TLS_KEY_PATH` | blank | PEM certificate chain and key: serve `https://` and `wss://` from this process. Set both or neither |
| `HSTS_MAX_AGE_S` | `15552000` (180 days) | `Strict-Transport-Security` max-age on every response over TLS. `0` sends none |
| `SCRYPT_COST` | `32768` | scrypt N |
| `LARGE_ROOM_MEMBERS` | `200` | Rooms with more members get `room_hint` frames instead of messages, and coalesced notifications. See [Fan-out](#fan-out) |
| `PUSH_COALESCE_MS` | `60000` | In a large room, offline members get at most one notification per this many ms |
| `INSTANCE_ID` | random | This process's name among the instances sharing Redis: the prefix of its presence and channel id (which gets a new random part on every start, so a crashed process's sockets never come back to life) and its push consumer name |

## TLS

In production (`NODE_ENV=production`) the server **refuses to start on plain HTTP**: it needs either its own
certificate (`TLS_CERT_PATH` + `TLS_KEY_PATH`) or `TRUST_PROXY` set to a reverse proxy that terminates TLS (the
recommended setup: the proxy renews certificates). It then also **refuses any request or WebSocket upgrade that didn't
come over TLS** (`403 https_required`), judged by its own socket or, for a request that came from the trusted proxy,
by the `X-Forwarded-Proto` value that proxy set, so a proxy that forwards plain traffic by mistake fails loudly. `/healthz` and `/readyz`
are exempt, for load balancers that probe over plain HTTP. Every response over TLS carries
`Strict-Transport-Security`. Development keeps plain HTTP.

### Behind a proxy

Set `TRUST_PROXY` to the proxies in front, so per-IP rate limits see the real client and the TLS check believes the
proxy, and nobody else:

| Setup | `TRUST_PROXY` |
|---|---|
| One proxy (nginx, Caddy, a load balancer) | `1`, or its address, e.g. `10.0.0.4` |
| A CDN in front of a load balancer | `2` |
| Proxies in a private network | their range, e.g. `10.0.0.0/8` |

The server walks `X-Forwarded-For` from the right, believing only the entries the trusted proxies added: a client
that sends its own `X-Forwarded-For: 1.2.3.4` still counts as its real address. A request that reaches the port
directly, not through a listed proxy, can't claim https with `X-Forwarded-Proto`. Prefer addresses over a count when
the port can be reached from outside the proxy, and keep it firewalled to the proxy either way. nginx:

```nginx
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header Upgrade $http_upgrade;     # the WebSocket
proxy_set_header Connection "upgrade";
proxy_read_timeout 60s;                     # above the app's 20 s ping
```

The app pins the server's **public key**, so renew certificates with the same key (`certbot --reuse-key`; Caddy keeps
its key), and see the app's [TLS and certificate pinning](../../docs/features/auth.md#tls-and-certificate-pinning) for
the pins, the spare key and rotation. `npm run tls:pin -- <cert or key>` prints a pin; `npm run tls:dev` makes a local
test CA and certificate for the app's staging build.

A Caddy front (certificates from Let's Encrypt, WebSocket upgrades and `X-Forwarded-*` handled for you):

```
chat.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

With nginx, pass the upgrade and the scheme, and keep idle connections past the app's 20 s ping:

```nginx
location / {
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_read_timeout 75s;
}
```

Keep the Node port reachable only from the proxy, since it trusts the proxy's headers.

## Deploy

```sh
docker build -t chat-relay .
docker run --rm --env-file .env chat-relay node dist/db/migrate-cli.js   # once per schema change
docker run -p 8080:8080 -v chat-data:/data --env-file .env -e NODE_ENV=production chat-relay
```

`docker compose --profile relay up` does the same against the compose Postgres and Redis.

Put it behind TLS (see [TLS](#tls); with `NODE_ENV=production` it won't start otherwise) and build the app's release
with `RELEASE_API_BASE_URL=https://your-host/`, `RELEASE_CHAT_RELAY_WS_URL=wss://your-host/ws` and
`RELEASE_SERVER_PINS=<live key>,<spare key>`. Set `TRUST_PROXY` to that proxy (see [Behind a proxy](#behind-a-proxy)), so
the server sees client IPs and schemes. The proxy must allow WebSocket upgrades and an idle timeout above the app's 20 s ping interval.

**Mainland China:** FCM is not reachable from devices in mainland China; those Huawei phones use HMS Push Kit, which
this server calls. The app's WebSocket must also be reachable from China, so host the server where it is (for example
Hong Kong, or a mainland region with an ICP filing). Other Chinese brands (Xiaomi, OPPO, vivo, Honor, Meizu) are reached
through JPush, which routes each push through that brand's own channel; see
[Push in mainland China](../../docs/features/chat.md#push-in-mainland-china-jpush).

## Push credentials

| Variable | Where it comes from |
|---|---|
| `GOOGLE_APPLICATION_CREDENTIALS` | Firebase console → Project settings → Service accounts → generate a private key (JSON file path) |
| `HMS_APP_ID`, `HMS_CLIENT_SECRET` | AppGallery Connect → Project settings → App information (OAuth 2.0 client) |
| `JPUSH_APP_KEY`, `JPUSH_MASTER_SECRET` | JPush console → the app → Settings. Vendor keys are entered in the JPush console, not here |
| `ANDROID_PACKAGE` | The app's applicationId (default `com.example.myapplication`), for the notification's open-room intent |
| `JPUSH_XIAOMI_CHANNEL_ID`, `JPUSH_OPPO_CHANNEL_ID` | Optional: IM/private-message channel ids approved in the Xiaomi / OPPO consoles |

## Limitations

- Rooms are public by design (the name is the id): anyone signed in can find and join one, and only their creation is
  limited. Private rooms are a planned feature of their own: an owner per room, invites (a link or code) as the only
  way in, private rooms left out of search, and owners able to remove members. Room ids would then stop being the
  name, so two private rooms could share one.
- Several instances share one Redis primary with a replica and automatic failover (managed, or Sentinel), not Redis
  Cluster: one node has headroom far beyond this server's load. The first limit is per-message presence reads in very
  large rooms (`relay_presence_lookup_*` in [Metrics](#metrics)); the scaling path is presence per room, then one
  Redis per job (sessions, realtime, pushes), and only then Redis Cluster. Redis should persist (AOF): restarting it
  empty signs everyone out; see [Redis restarts](#redis-restarts-and-failover).
  Without Redis, one process holds every connection.
- `sentAt` is increasing per instance, not across them (clock skew). Order is by `seq`; apps before v2, which sync by
  time, could miss a message stored by another instance.
- No email verification or password reset ("forgot password"): both need an email provider. Signed-in users can change
  their password and delete their account. A real deployment adds both, plus breached-password checks.
