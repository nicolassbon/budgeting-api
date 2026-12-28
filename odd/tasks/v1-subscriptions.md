# B3: subscriptions in `/v1`

Objective: a person reads their subscriptions and the charges computed from their plans.
Branch: `feat/v1-subscriptions`. Delivery: one pull request. Checks: `./gradlew test`. Forecast: about 600 changed lines, more than half tests.
Contract: `docs/contract/README.md` (Ownership, Charges), `docs/contract/openapi-v1.yaml` and `docs/contract/charge-cases.json`. Read them; never edit them.

## Specs

Requirements are quoted from `BACKLOG.md` and the contract. Lines marked (D) are technical decisions of the parent.

### S1 Storage

"Storage, `GET /v1/subscriptions` and `GET /v1/subscriptions/charges`."
"Records are unique by owner and id. An id that belongs to someone else behaves as if it did not exist."

- (D) Migration `V10`: table `user_subscription` with primary key `(owner_id, id)`, `owner_id` referencing `app_user` with `ON DELETE CASCADE`, RLS enabled, and every field of `Subscription`. It touches no existing table.
- (D) `plans` is one `JSONB` column: the subscription is always replaced whole and plans are never queried alone.
- (D) Read side only. Writing, the change log and the revision belong to B4 (`POST /v1/sync`); add no write route and no unused write method. Tests seed rows with SQL.
- (D) Same hexagonal layout as `/v1` expenses. `domain` and `application` do not import Spring.

### S2 `GET /v1/subscriptions`

"Every subscription that is not deleted, ended ones included"

- Answers `{"items":[...]}` with exactly the `Subscription` shape, `null` fields present. An account without any gets an empty list.
- (D) Ordered by `created`, then `id`, so the order is stable. Plans keep their stored order.

### S3 Charges

"Charges are computed from the plans and never stored, and they are not expenses."
"A plan rules from its `from` until the day before the next plan. A paused plan has no charges."
"The first charge is `start`, then one every month or year. A charge that falls on a day the month does not have moves to its last day."
"With `freeEvery: n`, the nth charge of every n is free."
"With `instalments: n`, it ends after n charges, the free ones included."

- Done when "every case in `docs/contract/charge-cases.json` passes". The test reads that file, never a copy, and compares whole charges in order.
- (D) The computation is a pure domain class. Every date is derived from `start`, never from the previous charge, so day 31 comes back after February.
- (D) `ended` does not cut anything by itself: the app closes the plans (cases "ended keeps its past" and "ended on the day it was written down has no charges").
- (D) `start` can be centuries before the range: jump to the range instead of walking every month.
- (D) `docs/contract/charge-cases.json` is declared as an input of the Gradle `test` task, so changing it reruns the tests.

### S4 `GET /v1/subscriptions/charges`

"Ordered by day, then by subscription id. At most 800 days."

- `from` and `to` are required days, both included. Missing or invalid: `400` `application/problem+json`, naming the field and never repeating its value, as in `/v1/expenses`.
- (D) 800 days counts both ends: `to = from + 799` is accepted, `from + 800` is `400`. `from` after `to` is an empty list, as in `/v1/expenses`.
- Deleted subscriptions have no charges. `instalmentsLeft` is present as `null` when there is no end.
- (D) Subscription ids are ordered as their lowercase text, the same in both routes. `UUID.compareTo` is signed and gives another order.

### S5 Existing behavior and docs

- Both routes answer only for the token's owner; without a valid token, the existing `401`.
- `/auth`, `/transactions`, `/dashboard`, `/v1/me` and `/v1/expenses` do not change.
- `BACKLOG.md` marks B3 as done, briefly, in the style of B2. `README.md` is updated where it lists or describes `/v1` routes, if it does.

## Tasks

- [x] T1 Storage, both routes, charge computation, tests and docs (S1-S5) - worker, commit "feat: add /v1 subscriptions and their charges"
- [ ] T2 Verification, native review if due, pull request - parent

## Log

- L1 (2026-12-28, user, verbatim): "Perfecto entonces, seguimos con B3"
- 2026-12-28, T1: RED 25/25 unit and 12/12 integration, GREEN; full suite 212 tests, 0 failures, 5 skipped (OpenAI), 1m 30s. `PostgresSslIT` lists the applied migrations by hand and needed V10. Spot check of the calculator, `V1SubscriptionsIT` and `PostgresSslIT` passed. Risk: item 2 (new owner-scoped routes and table with RLS).
- 2026-12-28, native review `review-a1580d3f20f27c31` of 708b825 approved; one advisory (R3-001, weak plan assertions in the list test).
- 2026-12-28, independent verification of 708b825: S1-S5 MET, 0 blockers. The calculator matched a separate brute-force implementation on 600,000 random subscriptions. Its test advisories and R3-001 were fixed in `V1SubscriptionsIT`; swapping `from` and `start` now fails. Full suite 212 tests, 0 failures, 5 skipped.
- For B4: reading trusts the stored `plans`. From the code, a plan without a required field would fail both routes for that owner, so sync must validate plans before storing them.
- Delivery: one pull request, as `BACKLOG.md` says.
