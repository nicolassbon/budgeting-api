# Backlog: Budgeting API

Backend of Finanzas: expenses and subscriptions of each person, by REST for the phone app and by MCP for Claude. The phone app has its own backlog in `mvp-habitos`. The contract between both is `docs/contract/`; read it before any task here.

One task is one branch and one pull request, in this order.

## Now

- **B1 Hexagonal.** `application/` stops depending on Spring: use cases are plain Java, with ports in and out, and adapters keep Spring, JPA and AI. No behavior or route changes. Done when the use cases are tested without Spring and the existing tests pass untouched, except for imports and wiring.
- **B2 Accounts and expenses in `/v1` (done).** Supabase Auth issues ES256 bearer tokens (`https://qmyylabjjoygvtevrido.supabase.co`, validated via JWKS); `/v1` is stateless with explicit CORS origins and `application/problem+json` errors. First valid token auto-provisions the Budgeting account by `sub` with the 18 contract categories, rejects email collisions with another `sub` (`401`), and `/auth/register` is closed (`403`). RLS is enabled on all public tables and Postgres SSL is configurable via `POSTGRES_SSLMODE` (`require` in production). `GET /v1/me`, `GET /v1/expenses`, and `PUT /v1/expenses/{id}` implement the v1 contract and conflict/log rules; web `/transactions` and `/dashboard` stay on ARS non-deleted rows while preserving v1 fields.
- **B3 Subscriptions (done).** Migration V10 adds RLS-protected `user_subscription` storage (`(owner_id, id)` with `JSONB` plans); `GET /v1/subscriptions` lists non-deleted subscriptions (ended included) and `GET /v1/subscriptions/charges` computes charges on the fly up to 800 days, passing every case in `docs/contract/charge-cases.json`.
- **B4 `POST /v1/sync`.** Done when there is a test per numbered rule in `docs/contract/README.md`, including two simultaneous syncs of one person.

## Next

- Weekly backup of the database with a GitHub Action. The dump holds personal data, so it is encrypted and never a public artifact.
- MCP server with Spring AI: add an expense, list expenses, month summary, next charges.
- Expense draft from text or voice for the app, reusing `POST /transactions/interpret`. Needs a contract change first.

## Later

- Questions about one's expenses by chat, scheduled recommendations, photo of a receipt.
- Hosting: Render's free plan sleeps after 15 minutes; OCI Always Free is an option.
- What to do with the published web client. Until then its routes do not change.
