-- Profile pictures move from profile_pictures.image_data (bytea) to object storage;
-- app_users keeps only the key (NULL = no picture), which replaces has_profile_picture.
--
-- No bytes are copied: the app has no production data, so existing avatars are dropped and
-- every user starts without one. The owner reruns backend/seed-data.sql afterwards.

DROP TABLE profile_pictures;

ALTER TABLE app_users DROP COLUMN has_profile_picture;

ALTER TABLE app_users ADD COLUMN profile_picture_key varchar(255);
