# Contract v1

`openapi-v1.yaml` has the routes and shapes. This page has the rules a schema cannot express. Both sides follow both files.

## Changing it

The contract changes in its own commit, with the user's approval, before the code that needs it. The app copies these files; it never edits them.

## Ownership

- The owner comes from the token. No request carries a user id.
- Records are unique by owner and id. An id that belongs to someone else behaves as if it did not exist.
- `/v1` is stateless: bearer token, no cookie, no CSRF token, CORS only for the app's origin.
- `/auth`, `/transactions` and `/dashboard` serve the published web client and stay as they are.

## Sync

1. The app sends pending changes and its cursor. The server applies the changes, then answers with every record of that owner whose revision is above the cursor, in pages of at most 500 records.
2. **Retries.** A `changeId` already seen is not applied again and returns its first result.
3. **Who wins.** The record with the higher `updatedAt`. With the same one, the stored record stays.
4. **Final states** come before rule 3. `deleted: true` wins over `false`; if both records agree on that, `ended: true` wins over `false`; only then `updatedAt` decides.
5. **Clocks.** An `updatedAt` ahead of the server is stored as the server's time.
6. **Log.** Every discarded change is kept with its whole record, and every applied one with the record it replaced.
7. **Losing.** The record that won is always in the response of a discarded change, even below the cursor, because the phone has already replaced its copy.
8. **Bad records.** One invalid record is `rejected` and the rest of the batch goes on. `400` is only for a body that is not a sync request.
9. **Cursor.** It is a revision per owner that only grows. Syncs of one owner run one at a time: two at once could publish revisions out of order and hide a record forever.
10. **On the phone.** A received record does not replace a local one that still has a change to send.

## Categories

Each account starts with these, with `updatedAt: 0`. The app ships the same list, so it works before the first sync and creates no duplicates.

| Id | Name | Id | Name |
|---|---|---|---|
| `comida` | Comida | `educacion` | Educación |
| `supermercado` | Supermercado | `salud` | Salud |
| `farmacia` | Farmacia | `cuidado-personal` | Cuidado personal |
| `ropa` | Ropa | `mascotas` | Mascotas |
| `transporte` | Transporte | `suscripciones` | Suscripciones |
| `vivienda` | Vivienda | `regalos` | Regalos |
| `hogar` | Hogar | `impuestos` | Impuestos |
| `servicios` | Servicios | `deudas` | Deudas |
| `entretenimiento` | Entretenimiento | `otros` | Otros |

They are the values of the current `Category` enum. The web client only knows those, so it sees an expense of an added category as `OTROS`. An expense keeps its `categoryId` when the category is deleted. An unknown `categoryId` is accepted.

## Charges

Charges are computed from the plans and never stored, and they are not expenses.

- A plan rules from its `from` until the day before the next plan. A paused plan has no charges.
- The first charge is `start`, then one every month or year. A charge that falls on a day the month does not have moves to its last day.
- With `freeEvery: n`, the nth charge of every n is free.
- With `instalments: n`, it ends after n charges, the free ones included.

`charge-cases.json` has examples produced by the app's own code. The Java and the TypeScript tests both run them.

The app decides how an edit becomes a new plan and sends the whole subscription. The server stores it as it comes.

## Existing data

Current expenses are in pesos and keep their numeric id for the web client; each one also gets a UUID. Their `day` is `occurred_at` read in `America/Argentina/Buenos_Aires`.
