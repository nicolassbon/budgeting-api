# Finanzas: contract v1

Objective: agree on what the phone app (`mvp-habitos`) and this API exchange, so both can be built in parallel.
Branch: `docs/contract-v1`. Delivery: `ask-on-risk`. Checks: OpenAPI lint, and charge cases produced by the app's own code.

## Specs

- S1 One session writes the contract first: "si comencemos con el contrato y despues paralelizamos, gemini neon solamente para backend (no me gusta para UI ni front) y si trabajamos aca con esta app".
- S2 Owned data: "cada gasto, suscripción y categoría pertenece a un usuario, en Budgeting y en la app".
- S3 No duplicates: "ids generados en el celu (UUID), para que un reintento no duplique gastos".
- S4 Conflicts: "si el mismo dato cambió en dos lados, gana el cambio más reciente y queda registrado cuál se descartó".
- S5 Sync: "endpoint de sincronización en Budgeting que recibe lotes y devuelve lo que cambió desde la última vez".
- S6 "suscripciones con fecha de próximo pago y un endpoint de próximos vencimientos". Java and TypeScript must compute the same charges.
- S7 "En cada repo (la app del celu y Budgeting) dejá un BACKLOG.md con solo lo suyo."
- S8 The published web client keeps working: `/auth`, `/transactions` and `/dashboard` do not change. New routes live under `/v1`.

## Tasks

- [x] T1 OpenAPI file and rules (S2-S6, S8) - inline
- [x] T2 Charge cases generated from the app (S6) - inline
- [x] T3 `BACKLOG.md` in both repositories and `AGENTS.md` corrected here (S7) - inline

## Log

- L1 (2026-12-27, user, verbatim): "Y lo de las claves que me dijiste joya entonces, si comencemos con el contrato y despues paralelizamos, gemini neon solamente para backend (no me gusta para UI ni front) y si trabajamos aca con esta app". On habits: "por ahora si los dejaria en la nueva app pero como secundario [...] y haria principal esto de los gastos, subscripciones etc etc." The quotes in S2-S7 come from the user's backlog of 2026-12-26.
- Open, for the user: who issues the token (Supabase Auth, recommended, or Spring). The contract only needs a bearer token, so it does not wait for this; B2 does.
- 2026-12-27, T1: whole records and last write wins (S4), because the server then needs no copy of the app's edit rules. Assumptions, open to change: subscription charges are not expenses; categories the person adds show as `OTROS` in the web client.
- 2026-12-27, T2: 16 cases produced by `chargesIn` of the app, each compared with days written by hand.
- Next: the user reads the contract and merges this branch; then B1 starts.
