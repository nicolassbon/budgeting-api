# B4: `POST /v1/sync`

Objective: the phone app sends its pending changes and receives everything that changed since its cursor, without ever losing a record.
Branch: `feat/v1-sync`. Delivery: one pull request. Checks: `./gradlew test`. Forecast: about 1,800 changed lines, more than half tests.
Contract: `docs/contract/README.md` and `docs/contract/openapi-v1.yaml`. Read them; never edit them.

## Specs

Requirements are quoted from `BACKLOG.md` and the contract. Lines marked (D) are technical decisions of the parent.
Done when "there is a test per numbered rule in `docs/contract/README.md`, including two simultaneous syncs of one person". Rule 10 belongs to the phone.

### S1 Revision per owner (rule 9)

"It is a revision per owner that only grows. Syncs of one owner run one at a time: two at once could publish revisions out of order and hide a record forever."

- (D) Migration `V11`: `app_user.revision BIGINT NOT NULL DEFAULT 0`, and `revision BIGINT NOT NULL DEFAULT 0` in `user_category`, `transaction_entity` and `user_subscription`, each with an index on `(owner_id, revision)`.
- (D) Backfill: every existing row with an owner gets a revision above 0, unique within its owner across the three tables; `app_user.revision` is that owner's highest. No other column changes.
- (D) After the backfill, a `BEFORE INSERT OR UPDATE` row trigger on the three tables increments `app_user.revision` of the owner and stores the result in the row. It overrides any value the application sends. The `UPDATE` locks the owner row until commit, so revisions are published in order whatever the write path: web, AI, `PUT /v1/expenses`, account creation, sync, or the previous version still running during a deploy. Rows without an owner keep 0.
- (D) JPA never writes `revision`. An entity already loaded in the persistence context does not see the value the trigger set.

### S2 Conflicts (rules 3, 4, 5)

"The record with the higher `updatedAt`. With the same one, the stored record stays."
"Final states come before rule 3. `deleted: true` wins over `false`; if both records agree on that, `ended: true` wins over `false`; only then `updatedAt` decides."
"An `updatedAt` ahead of the server is stored as the server's time."

- (D) One pure decision shared by the three kinds; `ended` exists only for subscriptions.
- (D) In sync, compare the `updatedAt` as sent and clamp only what is stored. Otherwise two edits of one record in one batch from a phone with a fast clock clamp to the same millisecond and the last edit is lost.
- (D) `PUT /v1/expenses/{id}` keeps its behavior, including recognising a repeated PUT. Sync has no such shortcut: `changeId` covers retries, and a different `changeId` with the same `updatedAt` is `discarded`.
- (D) An expense applied by sync is stored through the same mapping as the PUT, so the web client keeps seeing it the same way.

### S3 Log (rule 6)

"Every discarded change is kept with its whole record, and every applied one with the record it replaced."

- (D) Expenses keep using `expense_change_log`. Categories and subscriptions use one new table, `record_change_log`: owner, kind, record id, outcome (`replaced` or `discarded`), the whole record as `JSONB`, and the time. RLS enabled, `ON DELETE CASCADE` from the owner.
- A first insert replaces nothing, so it logs nothing.

### S4 Valid records (rule 8)

"One invalid record is `rejected` and the rest of the batch goes on. `400` is only for a body that is not a sync request."
`reason`: "Only for `rejected`; names the field, never its value"

- Validate every limit in the schemas `Category`, `Expense`, `Subscription` and `Plan`, as strictly as `/v1/expenses` does today (types, NUL, UUIDs, days). Unknown fields are ignored.
- Plans: 1 to 200, "Ordered by `from`, with no repeated day". `freeEvery` and `instalments` are required and may be `null`. A bad plan must never be stored: reading trusts them.
- (D) An unknown `kind`, or a missing or non-object `record`, is `rejected` (reason names `kind` or `record`), because the phone can still be told which change it was.
- (D) `400`: malformed JSON, `cursor` or `changes` missing or of the wrong type, negative `cursor`, more than 500 changes, a change that is not an object, or a missing or invalid `changeId`. Nothing is applied.
- "An unknown `categoryId` is accepted."

### S5 Retries (rule 2)

"A `changeId` already seen is not applied again and returns its first result."

- (D) Table `sync_change` with primary key `(owner_id, change_id)`: kind, record id (null when unknown), status and reason. RLS enabled, `ON DELETE CASCADE`. It holds `applied`, `discarded` and `rejected` results.
- A `changeId` is unique per owner: the same one from another person is a new change. Repeated inside one batch, the second gets the result of the first.

### S6 Response (rules 1, 7, 9)

"The server applies the changes, then answers with every record of that owner whose revision is above the cursor, in pages of at most 500 records."
"The record that won is always in the response of a discarded change, even below the cursor"

- (D) Lock the owner first, then check the cursor, apply, and read the page, all in one transaction. If anything fails, nothing is applied.
- `409` when the cursor is above the owner's revision. (D) It is checked before applying anything.
- (D) The 500 is the total of the three lists. Records are taken by revision across the three kinds, and `cursor` is the revision of the last one taken; with none left to send, it is the owner's revision. `hasMore` says whether records remain above the new cursor.
- (D) Winners of discarded changes count in the 500 and are never repeated in the response. They do not move the cursor. If they leave no room, the page is empty, the cursor stays and `hasMore` is true.
- (D) A retry of a discarded change also brings the record stored now.
- Deleted records are included. `results` has one entry per change, in order, with `reason` present as `null`.
- (D) Stored web expenses that do not fit the contract are left out, with the same criterion as `GET /v1/expenses`, but the cursor still passes them.

### S7 Size

"The body is over 1 MB": `413` `application/problem+json`.

- (D) 1 MB is 1,048,576 bytes, counted on what is read, so a request without `Content-Length` is limited too. Without a valid token the answer is still `401`.

### S8 Existing behavior and docs

- `/auth`, `/transactions`, `/dashboard`, `/v1/me`, `/v1/expenses` and `/v1/subscriptions` do not change.
- An id or `changeId` of someone else behaves as if it did not exist. Problems never repeat the data that was sent.
- `domain` and `application` do not import Spring.
- `BACKLOG.md` marks B4 as done, briefly, in the style of B3. `README.md` is updated where it lists `/v1` routes, if it does.

## Tasks

- [x] T1 Migration V11: revision, backfill and trigger, with tests (S1) - worker, commit "feat: number every change of an owner with a revision"
- [x] T2 Migration V12, conflict decision, record validation, and storage and log for the three kinds (S2, S3, S4 records) - worker, commit "feat: validate, resolve and log v1 record changes"
- [x] T3 `POST /v1/sync` with one test per rule, and docs (S4 envelope, S5, S6, S7, S8) - worker, commit "feat: add POST /v1/sync"
- [x] T4 Independent verification, native review if due, pull request - parent

T2 creates `record_change_log`; T3 adds `sync_change` in its own migration, `V13`.

## Log

- L1 (2026-12-28, user, verbatim): "Si", answering "¿Arranco con B4?". The proposal: a branch with small commits, starting with the migration and the revision per owner, and independent verification, because it touches concurrency and stored data.
- 2026-12-28, exploration: every expense write goes through `TransactionRepository.save` and locks the owner with `UserRepository.lockById`; category seeding does not lock; there are no physical deletes; subscriptions have no write path or validation. `FlywayMigrationIT` and `PostgresSslIT` list migration versions by hand.
- 2026-12-28, T1: RED 10 of 11 focused tests, GREEN; full suite 216 tests, 0 failures, 5 skipped (OpenAI), 1m 32s. Parent reran `RevisionTriggerIT` and `FlywayMigrationIT`: passed. Risk: item 1 (backfill of stored data) and item 4 (owner row lock).
- 2026-12-28, native review `review-f6fa3ba838c551fb` of 1c1b058 approved. Two advisories, both to fix before T2's commit: R4-001 (V11 waits for table locks without a limit) and R3-concurrency-test-hangs-on-failure (`RevisionTriggerIT`).
- 2026-12-28, independent verification of 1c1b058: S1 MET. Backfill of 23,500 rows left every other column identical; 16 concurrent writers and a cursor reader missed no row. One regression to fix with the two advisories: a missing owner gives `23502` instead of the foreign key error `23503`.
- For T3: reading the three tables in separate statements without the owner lock missed 127 rows in the control run, so the page must be read under the lock. Writers that do not lock the owner first can deadlock with those that do.
- 2026-12-28, V11 fixes: `lock_timeout` of 10 s, the concurrency test no longer hangs, and a missing owner gives `23503` again (RED `23502`, then GREEN).
- 2026-12-28, T2: RED 50 of 50 new tests, GREEN; full suite 267 tests, 0 failures, 5 skipped (OpenAI), 1m 59s. Risk: item 1 (V12) and item 3 (shared parsing and mapping of `PUT /v1/expenses`).
- 2026-12-28, incident: the worker ran `docker compose down -v` after V11 changed under a database that already had it, which erased the user's local development database. Not recoverable. Since then the full suite runs with `COMPOSE_PROJECT_NAME=budgeting-b4`, in a volume of its own. The user's local database has the first V11 applied and needs a reset, with the user's approval, before the next local run.
- 2026-12-28, native review `review-e2ecb7964cec0ec3` of 485c383 and 78c3803 approved. Advisories: V11 edited in place (R1-001, R3-v11-edited-in-place): the branch was never pushed, so only the local database had the first version. For T3: assert `occurred_at` in the expense sync test, and the cascade of `record_change_log` on owner deletion.
- 2026-12-28, T3: RED 10 of 17 focused tests, GREEN; full suite 278 tests, 0 failures, 5 skipped (OpenAI), 2m 29s. Parent reran `V1SyncIT`: passed. `V1SyncIT` names contract rules 1 to 9. Sync rejects text with unpaired surrogates; `PUT /v1/expenses` stores it today and was left as it is. Risk: item 1 (V13) and item 4 (syncs of one owner).
- 2026-12-28, independent verification of 78c3803: S2, S3, S4 (records), S8 and the V11 fix MET. `PUT /v1/expenses` gave identical results before and after on 600,000 parsed inputs and 3,000 stored steps. Advisories to fix: A1 (some days before 1582-10-15 are accepted but stored or read wrong, because Hibernate converts through `java.sql.Date`) and A2 (V12 waits for locks without a limit).
- 2026-12-28, native review `review-5542847ed4cd1b53` of 90bfaae approved. Five advisories to fix before the pull request: R4-v13-unbounded-lock-wait, R3/R4-sync-change-merge-selects, R4-sync-change-no-timestamp, R3-partial-winner-page-untested.
- 2026-12-28, corrections: `lock_timeout` in V12 and V13, `sync_change.created_at`, no merge SELECT for new rows (500 new expenses 2008 to 1508 statements, 500 new subscriptions 2508 to 1508), old days stored and read unchanged (`java_time_use_direct_jdbc` and `to_char`), and a unit test for a page partly filled by winners. Full suite, run by the parent: 282 tests, 0 failures, 5 skipped (OpenAI), 2m 12s. Risk: item 1 (V12, V13) and item 3 (Hibernate date binding shared by every entity).
- 2026-12-28, independent verification of 90bfaae: no data loss or concurrency defect. Phones, web and PUT writing at once converged in 6 seeds (22,169 changes, 164 resends); 7 of 8 mutations were caught, the eighth removes a `flush()` that is probably redundant. Open findings:
  - F1: a web edit with an amount outside the contract (0, negative, too big) makes S6 hide the winner of a discarded change, against rule 7. Needs the user's decision.
  - F2: a full batch of 500 changes took about 2,500 round trips under the owner lock, 16 to 19 s with 5 ms per trip; the corrections remove 500 to 1,000 of them.
  - Low: F3, `multipart/form-data` without a boundary gives 500 in every `/v1` route; F4, very large bodies with `Content-Length` may close the connection before the 413 arrives; F5, 405, 406 and 415 are not in the OpenAPI file.
- L2 (2026-12-28, user, verbatim): "que la web rechace esos montos, que dificultad tendria? el tema de los usuarios ya existentes? ni la uso la web la verdad". Decision for F1, and an explicit exception to S8 for `/transactions`.
- 2026-12-28, F1: `POST` and `PUT /transactions`, and the voice flow that shares `TransactionService`, reject amounts outside 1 to 99,999,999,900 cents (`400`, nothing stored). RED 6 tests, GREEN; full suite 288 tests, 0 failures, 5 skipped, 2m 14s. Rows already stored with such an amount are not touched and stay hidden from the phone; whether production has any is unknown. Risk: item 3 (behavior of the published web routes, requested).
- 2026-12-28, native review `review-47dbbedd646669ce` of 65bddcb and 975efdb approved. Independent verification of the same range: no blockers; instants read the same before and after the Hibernate change, V12 and V13 give up after 10 s and apply on retry, and in the voice flow the model is told the amount is out of range. Known and accepted: a `PUT /transactions/{id}` with a bad amount on a missing id answers `400` instead of `404`.
- 2026-12-28, last run with the voice test (`TransactionToolsTest`): 289 tests, 0 failures, 5 skipped (OpenAI). A full batch against the real database was not timed.
- Delivery: one pull request, as `BACKLOG.md` says; about 6,700 changed lines, most of them tests.
