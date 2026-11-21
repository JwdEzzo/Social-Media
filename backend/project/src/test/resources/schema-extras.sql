-- Schema pieces Hibernate's ddl-auto cannot create from the entity annotations. Runs after
-- Hibernate builds the tables (see RepositoryTestBase).
--
-- Copied verbatim from src/main/resources/db/migration/V2__concurrency_constraints.sql, step 4,
-- so the two can be compared. Keep them in sync. V2's other three steps are plain unique
-- constraints that the entities already declare by the same names.
--
-- Not under a db/ folder on purpose: backend/project/.gitignore ignores "db".

CREATE UNIQUE INDEX IF NOT EXISTS uq_pending_follow_request
   ON follow_requests (requester_user_id, receiver_user_id)
   WHERE status = 'PENDING';
