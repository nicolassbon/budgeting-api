# B2: accounts and expenses in `/v1`

Objective: two people load expenses through `/v1` with a Supabase token and neither can read or change the other's.
Branch: `feat/v1-accounts-expenses`. Delivery: one pull request (`BACKLOG.md`: "One task is one branch and one pull request"). Checks: `./gradlew test`.
Contract: `docs/contract/README.md` and `docs/contract/openapi-v1.yaml`. Read both; never edit them.

## Specs

User requirements are quoted. Lines marked (D) are technical decisions of the parent.

### S1 Register is closed

"Cerrá /auth/register. El resto de la web publicada sigue igual."

- (D) `POST /auth/register` always answers `403` with the existing error shape: `{"error":"registration_closed","message":"Registration is closed"}`. It ignores the body and creates nothing. The route stays public and CSRF works as today.
- (D) The register use case is removed, with `DuplicateEmailException` if nothing else uses it. Tests that created users through it use a test helper instead; what they assert does not change.

### S2 RLS

"Activá RLS en todas las tablas con una migración nueva."

- (D) `ENABLE ROW LEVEL SECURITY`, with no policies and no `FORCE`: Spring connects as the owner and keeps working; Supabase's `anon` and `authenticated` roles see and write nothing.
- (D) "Todas" includes `flyway_schema_history`. Flyway may hold a lock on it while migrating: prove that a migration from an empty database and one from V6 both finish. If a versioned migration blocks, use a Flyway callback in the same location, for that table only.
- (D) A test lists every table of `public` from the catalog and fails if one has RLS off, so a future table cannot forget it. Another one connects as a role that is not the owner, with full grants, and can neither read nor insert.

### S3 Mandatory SSL

"Comprobá que la conexión a la base funcione con SSL obligatorio."

- (D) `spring.datasource.url` takes `sslmode` from `POSTGRES_SSLMODE`, default `prefer` (the driver's current behavior), so local Docker does not change. `compose.yml` stays on the default.
- (D) Tests: the application starts and migrates with `sslmode=require` against a Postgres that only accepts SSL (`hostssl`), where `pg_stat_ssl` reports the connection as encrypted; `require` against a Postgres without SSL fails instead of falling back.
- (D) README documents the variable, and that production uses `require`.

### S4 The token

"El token lo emite Supabase Auth (email y contraseña, registro cerrado). Spring solo lo valida."
"Proyecto: https://qmyylabjjoygvtevrido.supabase.co, tokens ES256, claves públicas en /auth/v1/.well-known/jwks.json"

- (D) Spring Security resource server, configured by properties. `SUPABASE_URL` has the project above as default. Only ES256; issuer `<project>/auth/v1`; audience `authenticated`; expiry. Startup makes no network call.
- (D) `/v1/**` has its own filter chain: stateless, no session created, no CSRF. A web session cookie does not open `/v1`, and a bearer token does not open the web routes. The web chain keeps its behavior.
- (D) CORS on `/v1` only for the origins in `APP_ALLOWED_ORIGINS` (comma separated, empty by default, which allows none), without credentials. Do not publish a `CorsConfigurationSource` bean: Spring Security would apply it to the web chain.
- Every `401` of `/v1` is `application/problem+json` with `title` and `status`, for a missing, expired, malformed, wrongly signed, wrong issuer, wrong audience or wrong algorithm token.
- (D) An error in `/v1` that is not about the token must never reach the phone as `401`. The `/error` dispatch goes through the web chain, which would answer exactly that; unknown `/v1` route: `404`; unexpected failure: `500`.
- Tests sign their own ES256 tokens against a local JWKS; they never call Supabase.

### S5 The account

"La base está vacía: la cuenta de Budgeting se crea la primera vez que llega un token válido."

- (D) The identity is the `sub` claim, stored as unique in `app_user`. `email` is the top-level claim, normalized like the web's. A token without a UUID `sub` or without `email` gets `401`.
- (D) The new account gets a random password nobody knows, encoded with `PasswordHasher`. The person can set one with the web's existing `/auth/forgot-password`.
- (D) Two first requests at once create one account and both work.
- (D) If the email belongs to an account with another `sub`, or with none, nothing is linked or created: `401`, and a log line without personal data. Linking would hand over the account of whoever had that email.
- (D) Web operations that save the user (weekly budget, password reset) keep the `sub`.
- `GET /v1/me` answers `Me`: `id` is the Budgeting account id as a string.

### S6 Categories per person

- Table per owner with `id`, `name`, `deleted`, `updated_at`; unique by owner and id. The 18 of the contract, with its exact ids and names and `updatedAt: 0`, are created in the same transaction as the account; the migration adds them to accounts that already exist.
- The contract has no route to read them until `POST /v1/sync` (B4). Do not add one.

### S7 Expenses: storage

- (D) App and web share `transaction_entity`. It gains the UUID, `currency`, `category_id`, `day`, `deleted` and `updated_at`, unique by owner and UUID.
- "Current expenses are in pesos and keep their numeric id for the web client; each one also gets a UUID. Their `day` is `occurred_at` read in `America/Argentina/Buenos_Aires`." `category_id` comes from the enum, as in the contract table; a null category is `otros`.
- (D) An expense from the app gets `occurred_at` at 12:00 Buenos Aires of its `day`, which is the same day in UTC, the zone the web filters by. If a PUT does not change the day, `occurred_at` stays.
- An added or unknown category is seen as `OTROS` by the web.

### S8 `GET /v1/expenses` and `PUT /v1/expenses/{id}`

- Exactly the shapes, limits and patterns of `openapi-v1.yaml`. Anything else is `400` `application/problem+json`, naming the field and never repeating its value. That includes: a missing or null field, a number sent as text, a decimal, an enum in lower case, a loose UUID (`1-1-1-1-1`), a day that does not exist, a NUL character in a text (Postgres rejects it), a body id different from the path. Text length counts characters, not UTF-16 units. Unknown fields are ignored.
- The list has both days included, is newest first (`day`, then `updated_at`, then id, so the order is stable), has no deleted ones, and filters by `categoryId`. `from` after `to` is an empty list.
- PUT follows rules 3, 4, 5 and 6 of the contract README, in this order: clamp a future `updatedAt` to the server's clock (5); `deleted` (4); higher `updatedAt`, and the stored one stays on a tie (3). It answers `200` with the record that is stored now. A deleted record for an unknown id is stored as deleted.
- Rule 6: a log table per owner keeps every discarded record whole, and the replaced record of every applied change. Repeating an identical PUT changes nothing and logs nothing.
- An id that belongs to someone else behaves as if it did not exist: PUT creates one's own record and the other person's does not change.
- (D) Writes of one owner run one at a time, by locking the owner's row inside the transaction. The web's update takes the same lock, so it cannot undo a change or a deletion from the app.

### S9 The web with shared expenses

- `/transactions` and `/dashboard` keep their routes, shapes and answers for the web's own data.
- (D) They do not show deleted expenses or expenses that are not in ARS: the web has no currency and would add dollars as pesos. A `PUT /transactions/{id}` on one of those is the existing `404`.
- (D) A web create fills the new fields (random UUID, ARS, category, day in Buenos Aires, `updated_at`). A web update raises `updated_at` above the stored one; if it does not send `occurredAt` or sends the same one, `day` stays; if it sends the category the web already saw, `category_id` stays, so an added category is not lost.
- (D) The web does not validate, so a stored record can break the contract. When read by `/v1`: a null or empty description is `Sin descripción`, one over 200 characters is cut, and an amount out of the contract's range is left out.

### S10 Backlog

"Actualizá BACKLOG.md con estas decisiones."

- B2 is marked as done, without "Waits for the user", with the decisions of S1 to S5 and S9 in short. Style of the file: plain and brief.

## Tasks

- [x] T1 Close register (S1) - worker, commit "feat: close registration"
- [x] T2 RLS and SSL (S2, S3) - worker, commit "feat: enable RLS and mandatory Postgres SSL"
- [x] T3 Token, accounts, categories, `GET /v1/me` (S4, S5, S6) - worker, commit "feat: add /v1 Supabase JWT auth, account provisioning, and categories"
- [x] T4 Expenses and backlog (S7, S8, S9, S10) - worker, commit "feat: add /v1 expenses shared with the web"
- [x] T5 Independent verification, TLS probe of the real database, pull request - parent (PR #2)

## Log

- L1 (2026-12-27, user, verbatim): "Hacé la tarea B2 de BACKLOG.md. Leé antes docs/contract/. - El token lo emite Supabase Auth (email y contraseña, registro cerrado). Spring solo lo valida. - Proyecto: https://qmyylabjjoygvtevrido.supabase.co, tokens ES256, claves públicas en /auth/v1/.well-known/jwks.json - La base está vacía: la cuenta de Budgeting se crea la primera vez que llega un token válido. - Activá RLS en todas las tablas con una migración nueva. - Cerrá /auth/register. El resto de la web publicada sigue igual. - Comprobá que la conexión a la base funcione con SSL obligatorio. - Actualizá BACKLOG.md con estas decisiones."
- 2026-12-27: the project's JWKS answers with one ES256 key; its discovery document gives the issuer `https://qmyylabjjoygvtevrido.supabase.co/auth/v1`.
- Forecast: about 1500 changed lines, half of them tests. One pull request, as the backlog says; one commit per task.
- `.env` and `.env.example` cannot be read or edited by agents (local policy). New variables are documented in the README.
- 2026-12-27, T1: RED 3 of 8 in `AuthControllerTest`, GREEN; full suite 140 tests, 0 failures, 5 skipped (OpenAI), 53 s.
- 2026-12-27, T2: RED 9 of 12 in persistence ITs, PROBE SQL State 55P03 on V7 locking `flyway_schema_history` -> `afterMigrate.sql`, GREEN 12/12; full suite 146 tests, 0 failures, 5 skipped (OpenAI). Spot check `dio.budgeting.infraestructure.persistence.*` passed (38 s). Independent verify: S2 MET, S3 MET, 0 blockers; native review `review-cef9a6445a81f306` approved.
- 2026-12-27, T3: RED 14/14 in `FlywayMigrationIT` + `V1AuthAndAccountIT`, GREEN; full suite 161 tests, 0 failures, 5 skipped (OpenAI), 1m 7s. Spot check `V1AuthAndAccountIT` + `V1AccountServiceTest` passed (19 s).
- 2026-12-27, T3 native review `review-a6ebd2144b39081b`: 3 defects (JWKS outage -> 401, concurrent first request -> 401, unsupported method -> 401) fixed in 3fe53a3 (also rejects a token without `exp`); 164 tests, 0 failures, 5 skipped (OpenAI); approved. Commits: T1 ea05cf7, T2 404c127, T3 20ee4f3 + 3fe53a3. Risk: item 2; T5 verifies S4-S5 again, correction included.
- 2026-12-27, to do with T4 (advisory findings of that review): `JpaUserRepository.save` must translate only the unique violations on email and sub, and no log may carry the email or sub of a unique violation (S5).
- 2026-12-27, independent verification of the T3 correction (31ec89c): S4 MET, S5 MET, 0 blockers. Native review `review-da81992c70a51cc0` of 404c127..31ec89c approved. Left for later: a request blocked by Spring's firewall before the chain (`TRACE`, `;` or `//` in the path) answers an empty 401 through `/error`, also before the correction (keep in mind for B4's 413); a JWKS with an untagged P-384/P-521 key would turn a token without `kid` into 500 (Supabase tags `alg`).
- 2026-12-27, T4: RED 3/3 `JpaUserRepositoryIT` + 7/7 `FlywayMigrationIT` and 6/6 `V1ExpensesIT`, GREEN; full suite 175 tests, 0 failures, 5 skipped (OpenAI). Spot check `V1ExpensesIT` passed. Includes the two follow-ups (narrowed unique translation, `logServerErrorDetail=false`). Risk: item 1 (V9 rewrites stored expenses), item 3, item 4. Commit slice boundary: T4 is its own commit.
- 2026-12-27, T4 native review `review-80d689fba21b330f` of 5a8b21a approved. To fix before the pull request: a repeated PUT with a phone clock ahead is not idempotent (S8, R3-clamped-retry-not-idempotent, R4-001); V9 can give a future-dated expense a future `updated_at`, so phone edits lose until that date (S7, R3-future-backfill-updated-at); echoing a sanitized web description is logged as discarded (S9, R3-sanitized-echo-logged). Noted, not planned: rows written by the old version after V9 keep default v1 values (R4-002); readability R2-001..R2-006.
- 2026-12-27, independent verification of 5a8b21a: S7-S10 MET, no regression in S1-S6, 0 blockers. Fixing now with the review items: clamped retry, sanitized echo, V9 `updated_at` cap, day in year 0000 (answered as 0001). Left: a losing PUT on an out-of-range web row answers its raw amount.
- 2026-12-27, gaps fixed (RED then GREEN in `V1ExpenseServiceTest`, `FlywayMigrationIT`, `V1ExpensesIT`): full suite 177 tests, 0 failures, 5 skipped, on a throwaway Compose project. V9 was edited before any deploy, so a local volume migrated with the old V9 fails validation until it is reset.
- 2026-12-27, verification of ce827d2: cap, sanitized echo and year MET; clamped retry NOT MET (a retry after the server clock reaches the phone's time still logs `replaced`; the guard also swallows a newer save with equal content). Cause: the phone's original `updatedAt` is dropped. Decision: store it and treat a PUT as a repeat only when content and original time both match.
- 2026-12-27, original `updatedAt` stored in `client_updated_at` (V9). The writer stopped on an Antigravity quota limit before reporting; the parent ran the full suite on its tree: 181 tests, 0 failures, 5 skipped. RED for these cases is the verifier's run on ce827d2 (p1, p2, p5, h1).
- 2026-12-27, verification of 8b50396: MET (S7-S9 as touched), 0 blockers; native review `review-84a86e7d5d89bb82` approved. Accepted as contract-literal: a repeated losing PUT logs `discarded` each time (the S8 "logs nothing" line covers repeats of the stored record); a late retry from a fast clock can replace a newer edit, which stays in the log (rules 5 and 3).
- Pending in T5: TLS probe of the real database (needs the user's connection) and the pull request.
- 2026-12-27, TLS probe of the real database, run by the user: `psql sslmode=require` to the Supabase session pooler (aws-1-sa-east-1, port 5432) connected with TLSv1.3, TLS_AES_256_GCM_SHA384. Checked with psql, not with the application.
- 2026-12-27, production: with PR #2 deployed, `GET /v1/me` answered 500 for a valid token: the JWKS download timed out at Spring Security's 500 ms default. Fixed with 5 s connect and read timeouts (`supabase.jwks.*`), RED 500 then GREEN 200 with a JWKS answering after 1.5 s; 182 tests, 0 failures, 5 skipped.
- 2026-12-27, user, verbatim: "Aprovechemos arreglemos los flaky tests". Seen in CI on ea8ab36: `SecurityEndpointIntegrationTest.shouldNotResetInterpretRateLimitWhenSameUserGetsNewSession` expects `Retry-After: 60` and got another value once a second passed between the two requests. Fix in the same pull request, as its own commit, without weakening what the tests check.
- 2026-12-27, flaky tests: six wall-clock, month-boundary and sleep dependencies replaced by a controlled `Clock` in `SecurityEndpointIntegrationTest`, `V1ExpensesIT` and `TransactionServiceTest`; no production change. Full suite three times: 182 tests, 0 failures, 5 skipped.
