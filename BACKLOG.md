# Backlog: Budgeting API

Backend of Finanzas: expenses and subscriptions of each person, by REST (`/v1`) for the phone app and future clients. The phone app has its own backlog in `mvp-habitos`. The contract between both is `docs/contract/`; read it before any task here.

One task is one branch and one pull request, in this order.

## Now

- **B1 Hexagonal (done).** `application/` and `domain/` no longer depend on Spring: use cases are plain Java with inbound/outbound ports, adapters keep Spring, JPA, and AI, and use cases are tested without Spring while existing routes and behavior stayed intact.
- **B2 Accounts and expenses in `/v1` (done).** Supabase Auth issues ES256 bearer tokens (`https://qmyylabjjoygvtevrido.supabase.co`, validated via JWKS); `/v1` is stateless with explicit CORS origins and `application/problem+json` errors. First valid token auto-provisions the Budgeting account by `sub` with the 18 contract categories, rejects email collisions with another `sub` (`401`), and `/auth/register` is closed (`403`). RLS is enabled on all public tables and Postgres SSL is configurable via `POSTGRES_SSLMODE` (`require` in production). `GET /v1/me`, `GET /v1/expenses`, and `PUT /v1/expenses/{id}` implement the v1 contract and conflict/log rules; web `/transactions` and `/dashboard` stay on ARS non-deleted rows while preserving v1 fields.
- **B3 Subscriptions (done).** Migration V10 adds RLS-protected `user_subscription` storage (`(owner_id, id)` with `JSONB` plans); `GET /v1/subscriptions` lists non-deleted subscriptions (ended included) and `GET /v1/subscriptions/charges` computes charges on the fly up to 800 days, passing every case in `docs/contract/charge-cases.json`.
- **B4 `POST /v1/sync` (done).** Migrations V11–V13 add owner-scoped monotonic revisions with triggers, `record_change_log` (JSONB), and `sync_change` (idempotency), all RLS-protected; `POST /v1/sync` serializes per owner, validates the envelope (`400`), enforces the 1 MiB body limit (`413` after `401`) and cursor check (`409`), applies category/expense/subscription changes with conflict resolution, clock clamping, and change logging, deduplicates retries and discarded winners, and pages up to 500 records across all three kinds.

## Next

- Fewer database round trips in a full `POST /v1/sync` batch (done). Bulk pre-loads existing records by ID, resolves conflicts and intra-batch duplicates in memory, and writes record mutations, change logs, and `sync_change` rows with `JdbcTemplate.batchUpdate` (`reWriteBatchedInserts=true`): a 500-new-record batch drops from 1,508 JDBC executions to 11.
- Weekly backup of the database with a GitHub Action (done). `.github/workflows/weekly-db-backup.yml` streams `pg_dump --schema=public` over TLS into `gzip` + `age` encryption and pushes snapshots (pruning working-tree copies older than the latest 12) to a separate private GitHub repo, never as a public artifact.
- Expense draft from text or voice for the app, reusing `POST /transactions/interpret`. Needs a contract change first.

## Later

- Questions about one's expenses by chat, scheduled recommendations, photo of a receipt.
- Hosting: Render's free plan sleeps after 15 minutes; OCI Always Free is an option.
- What to do with the published web client. Until then its routes do not change.
