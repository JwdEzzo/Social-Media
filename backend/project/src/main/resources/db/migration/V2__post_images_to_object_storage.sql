-- Post images move from post_images.image_data (bytea) to object storage; posts keep only the key.
--
-- No bytes are copied: the app has no production data, and the owner reruns
-- backend/seed-data.sql afterwards (its posts get keys that minio-init fills). On a fresh
-- database every DELETE below finds nothing. Avatars follow in V3.

-- Every post goes below, so every notification about a post, comment or reply goes too.
-- entity_id has no FK, so nothing cascades them.
DELETE FROM notification
WHERE notification_type IN ('POST_LIKE', 'COMMENT', 'COMMENT_LIKE', 'REPLY', 'REPLY_LIKE');

-- comments, replies, likes, saves and post_images cascade
DELETE FROM posts;

DROP TABLE post_images;

ALTER TABLE posts ADD COLUMN image_key varchar(255) NOT NULL;
