-- Chat relay schema v2: accounts, rooms, members, messages, devices.
--
-- Sized for millions of users and billions of messages. Every big table is HASH-partitioned on the key its hot queries
-- filter by, so each lookup touches one partition (one smaller B-tree) and VACUUM/REINDEX work partition by partition.
-- The partitions themselves (users_p0 ... messages_p63) are created by `npm run db:migrate` (src/db/migrate.ts),
-- because their count is a deployment choice:
--
--   users         HASH(id)       16   point lookups by id (token refresh, /me)
--   rooms         HASH(room_id)  16   point lookups by id, last_seq bookkeeping
--   room_members  HASH(room_id)  32   fan-out "who is in this room" on every message
--   messages      HASH(room_id)  64   the big one: append + "since seq" range scans within a room
--   devices       HASH(user_id)  16   push tokens of the offline members of a room
--
-- The modulus can't change once rows exist, so pick it for the expected size up front (re-partitioning means copying
-- into a new table). 64 messages partitions of ~50M rows each is comfortably billions of rows.
--
-- Note on uniqueness: a UNIQUE index on a partitioned table must include the partition key. That is why email lives
-- in the unpartitioned user_emails table, and why message idempotency is UNIQUE (room_id, client_msg_id).

CREATE TABLE IF NOT EXISTS users (
  id            uuid    NOT NULL,
  email         text    NOT NULL,
  display_name  text    NOT NULL,
  password_hash text    NOT NULL,
  token_version integer NOT NULL DEFAULT 0,
  created_at    bigint  NOT NULL,
  PRIMARY KEY (id)
) PARTITION BY HASH (id);

-- Global unique index on the login identifier; register writes this row and the users row in one transaction.
CREATE TABLE IF NOT EXISTS user_emails (
  email_lower text PRIMARY KEY,
  user_id     uuid NOT NULL
);

CREATE TABLE IF NOT EXISTS rooms (
  room_id    text   NOT NULL,
  room_name  text   NOT NULL,
  created_by uuid,
  created_at bigint NOT NULL,
  -- Highest sequence number persisted in the room. Seeds the Redis counter if Redis loses it.
  last_seq   bigint NOT NULL DEFAULT 0,
  PRIMARY KEY (room_id)
) PARTITION BY HASH (room_id);

CREATE TABLE IF NOT EXISTS room_members (
  room_id       text   NOT NULL,
  user_id       uuid   NOT NULL,
  joined_at     bigint NOT NULL,
  last_read_seq bigint NOT NULL DEFAULT 0,
  PRIMARY KEY (room_id, user_id)
) PARTITION BY HASH (room_id);
-- "Which rooms is this user in" (once per connection): scans every partition's small local index.
CREATE INDEX IF NOT EXISTS room_members_user ON room_members (user_id);

CREATE TABLE IF NOT EXISTS messages (
  room_id       text   NOT NULL,
  seq           bigint NOT NULL,
  client_msg_id text   NOT NULL,
  sender_id     uuid   NOT NULL,
  sender_name   text   NOT NULL,
  text          text   NOT NULL,
  sent_at       bigint NOT NULL,
  PRIMARY KEY (room_id, seq),
  UNIQUE (room_id, client_msg_id)
) PARTITION BY HASH (room_id);
-- Protocol v1 clients sync by server time instead of seq.
CREATE INDEX IF NOT EXISTS messages_room_sent ON messages (room_id, sent_at);

CREATE TABLE IF NOT EXISTS devices (
  user_id     uuid   NOT NULL,
  device_id   text   NOT NULL,
  provider    text   NOT NULL,
  push_token  text   NOT NULL,
  app_version text,
  updated_at  bigint NOT NULL,
  PRIMARY KEY (user_id, device_id)
) PARTITION BY HASH (user_id);
CREATE INDEX IF NOT EXISTS devices_token ON devices (push_token);
