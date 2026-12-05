# Hand-run migrations (history only)

These three scripts were run by hand with `psql` on the dev database, on top of
tables that `ddl-auto=update` had created. They can't run on an empty database,
and Flyway never sees them: it reads `src/main/resources/db/migration`, where
`V1__baseline.sql` now creates the whole schema they led to.

| Script | Applied | What it did |
| --- | --- | --- |
| `V1__split_profile_pictures.sql` | before V2 | Moved avatar bytes from `app_users` (oid) to `profile_pictures` (bytea), cascade FK |
| `V2__concurrency_constraints.sql` | 2026-10-15 | Unique constraints for the like/save toggles, partial index `uq_pending_follow_request` |
| `V3__notification_entity_ids.sql` | 2026-11-20 | COMMENT/REPLY notifications point at the comment/reply id (B12) |

Kept for reference. Don't run them again.
