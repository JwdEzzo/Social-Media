-- Unique constraints that make the like / save / follow-request toggles safe under concurrent
-- requests (a double-click, two tabs). Without them, two requests can both see "not liked yet"
-- and both insert. The toggles' INSERT ... ON CONFLICT DO NOTHING also needs them: ON CONFLICT
-- fails outright when no matching unique index exists.
--
-- ddl-auto=update would add the three plain constraints from the entity annotations on its own,
-- but it cannot create the partial index, so everything lives here. Every step is guarded, so it
-- is safe to re-run, and safe while the app is running.
--
-- Each ADD CONSTRAINT fails if duplicate rows already exist; remove those first.
--
--   psql -h localhost -U jwd -d instagram -f V2__concurrency_constraints.sql

BEGIN;

-- 1. One like per user per comment.
DO $$
BEGIN
   IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_comment_like') THEN
      ALTER TABLE comment_likes ADD CONSTRAINT uq_comment_like UNIQUE (app_user_id, comment_id);
   END IF;
END $$;

-- 2. One like per user per comment reply.
DO $$
BEGIN
   IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_comment_reply_like') THEN
      ALTER TABLE comment_reply_likes ADD CONSTRAINT uq_comment_reply_like UNIQUE (app_user_id, comment_reply_id);
   END IF;
END $$;

-- 3. One save per user per post.
DO $$
BEGIN
   IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_post_save') THEN
      ALTER TABLE post_saves ADD CONSTRAINT uq_post_save UNIQUE (app_user_id, post_id);
   END IF;
END $$;

-- 4. One PENDING follow request per requester/target pair. Partial, so declined and accepted
--    requests stay as history and never block a new request after an unfollow or a decline.
CREATE UNIQUE INDEX IF NOT EXISTS uq_pending_follow_request
   ON follow_requests (requester_user_id, receiver_user_id)
   WHERE status = 'PENDING';

COMMIT;
