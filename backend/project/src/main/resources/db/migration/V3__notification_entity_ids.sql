-- COMMENT and REPLY notifications used to store the post id / comment id in entity_id, so two
-- comments by the same person on one post (or two replies to one comment) shared one key and
-- deleting either removed both notifications (B12). The app now stores the comment id / reply id
-- itself. This script rewrites the rows created before that change.
--
-- Each old row is paired with the sender's comment (or reply) on that post (or comment) created
-- within 5 seconds of the notification: both are written by the same request. Rows that already
-- point at their comment / reply are skipped, so the script is safe to re-run.
--
-- Rows that still cannot be paired point at content that no longer exists. Nothing would ever
-- delete them under the new scheme, so step 3 removes them.
--
--   psql -h localhost -U jwd -d instagram -f V3__notification_entity_ids.sql

BEGIN;

-- 1. COMMENT: post id -> comment id
UPDATE notification n
SET entity_id = m.comment_id
FROM (
   SELECT DISTINCT ON (old.id) old.id AS notification_id, c.id AS comment_id
   FROM notification old
   JOIN comment c ON c.post_id = old.entity_id AND c.app_user_id = old.sender_id
   WHERE old.notification_type = 'COMMENT'
     AND abs(extract(epoch FROM c.created_at - old.created_at)) < 5
     AND NOT EXISTS (
        SELECT 1 FROM comment done
        WHERE done.id = old.entity_id AND done.app_user_id = old.sender_id
          AND abs(extract(epoch FROM done.created_at - old.created_at)) < 5)
   ORDER BY old.id, abs(extract(epoch FROM c.created_at - old.created_at))
) m
WHERE n.id = m.notification_id;

-- 2. REPLY: comment id -> reply id
UPDATE notification n
SET entity_id = m.reply_id
FROM (
   SELECT DISTINCT ON (old.id) old.id AS notification_id, r.id AS reply_id
   FROM notification old
   JOIN comment_reply r ON r.comment_id = old.entity_id AND r.app_user_id = old.sender_id
   WHERE old.notification_type = 'REPLY'
     AND abs(extract(epoch FROM r.created_at - old.created_at)) < 5
     AND NOT EXISTS (
        SELECT 1 FROM comment_reply done
        WHERE done.id = old.entity_id AND done.app_user_id = old.sender_id
          AND abs(extract(epoch FROM done.created_at - old.created_at)) < 5)
   ORDER BY old.id, abs(extract(epoch FROM r.created_at - old.created_at))
) m
WHERE n.id = m.notification_id;

-- 3. Drop the rows whose comment / reply is gone
DELETE FROM notification n
WHERE (n.notification_type = 'COMMENT'
       AND NOT EXISTS (SELECT 1 FROM comment c WHERE c.id = n.entity_id AND c.app_user_id = n.sender_id))
   OR (n.notification_type = 'REPLY'
       AND NOT EXISTS (SELECT 1 FROM comment_reply r WHERE r.id = n.entity_id AND r.app_user_id = n.sender_id));

COMMIT;
