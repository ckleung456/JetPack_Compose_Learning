-- Deleted accounts. Their messages stay in their rooms under the name they were sent with; the app labels them
-- "Deleted user". Both tables are small (one row per deleted account, and per room it was in), so unpartitioned.

-- Every deleted account: messages fetched later (sync, history) are flagged senderDeleted by looking their sender up here.
CREATE TABLE IF NOT EXISTS deleted_users (
  user_id    uuid   PRIMARY KEY,
  deleted_at bigint NOT NULL
);

-- The rooms the account was in when it was deleted. A sync of such a room lists the deleted senders (sync_done
-- deletedSenders), so an app that was offline at the time labels the copies it already has.
CREATE TABLE IF NOT EXISTS room_deleted_senders (
  room_id text NOT NULL,
  user_id uuid NOT NULL,
  PRIMARY KEY (room_id, user_id)
);
