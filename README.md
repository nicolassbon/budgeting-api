# Budgeting Backend

Backend API for the Budgeting MVP: a Spring Boot service that lets an authenticated user manage expenses manually and use AI-assisted text or voice capture for Spanish personal spending prompts.

The project is intentionally lean. It uses hexagonal architecture (`domain/` and `application/` are plain Java without Spring imports), PostgreSQL persistence, Spring Security (sessions for web, Supabase ES256 bearer tokens for `/v1`), Flyway migrations, and Spring AI/OpenAI for interpretation, transcription, tool calling, and speech output.

## Current MVP surface

| Area | Endpoints | Purpose |
|------|-----------|---------|
| Auth | `POST /auth/login`, `POST /auth/logout`, `GET /auth/me` (`POST /auth/register` returns `403`) | Session login and logout for existing accounts; registration is closed. |
| Password reset | `POST /auth/forgot-password`, `POST /auth/reset-password` | Token-based reset link flow; email delivery uses Resend when configured. |
| Budget | `GET /auth/me/weekly-budget`, `PUT /auth/me/weekly-budget` | Read/update the authenticated user's weekly budget. |
| Transactions | `POST /transactions`, `PUT /transactions/{id}`, `GET /transactions`, `GET /transactions/{category}` | Manual expense creation/update plus owner-scoped history and category lookup. |
| Dashboard | `GET /dashboard/spending` | Current-month spending summary. Accepts optional `Time-Zone` header. |
| API v1 | `GET /v1/me`, `POST /v1/sync`, `GET /v1/expenses`, `PUT /v1/expenses/{id}`, `GET /v1/subscriptions`, `GET /v1/subscriptions/charges` | Stateless Supabase ES256 bearer-token API for the phone app (`docs/contract/openapi-v1.yaml`). |
| AI text capture | `POST /transactions/interpret` | Converts a natural-language expense prompt into a draft response for user review. |
| AI voice capture | `POST /transactions/ai` | Audio upload -> transcription -> LLM tool calling -> MP3 response. |
| AI utilities | `POST /api/transcribe`, `POST /api/sinthesize`, `GET /api/chat-client`, `GET /api/chat-model` | Demo/utility endpoints for individual AI capabilities. `sinthesize` is intentionally spelled this way for compatibility. |

All non-auth endpoints are protected by Spring Security. Login creates an HTTP-only `JSESSIONID`; CSRF protection uses Spring's cookie token repository.

## Stack

| Component | Current choice |
|-----------|----------------|
| Runtime | Java 25 |
| Framework | Spring Boot 4.0.6 |
| AI | Spring AI 2.0.0-M4 with OpenAI chat, Whisper transcription, and TTS models |
| Database | PostgreSQL 16 via Docker Compose |
| Persistence | Spring Data JPA with `ddl-auto=validate` |
| Migrations | Flyway SQL migrations in `src/main/resources/db/migration` |
| Security | Spring Security sessions + BCrypt password hashing |
| Email | Resend REST API for password reset delivery |

## Architecture at a glance

```mermaid
flowchart LR
    Client[Frontend / API client]
    HTTP[HTTP controllers]
    App[Application services]
    Domain[Domain model + repository contracts]
    Infra[Infrastructure adapters]
    DB[(PostgreSQL)]
    OpenAI[OpenAI via Spring AI]
    Email[Resend]

    Client --> HTTP
    HTTP --> App
    App --> Domain
    App --> Infra
    Infra --> DB
    Infra --> OpenAI
    Infra --> Email
```

The backend uses **hexagonal architecture** (replacing the earlier layered decision in `docs/ARCHITECTURE_DECISION.md`):

- `domain/` owns business concepts (transactions, categories, subscriptions, users) and repository/port contracts, with no Spring imports.
- `application/` orchestrates use cases, ownership, and conflict/sync rules in plain Java, with no Spring imports.
- `infraestructure/` contains HTTP, JPA, Spring Security, Spring AI, email, and framework adapters.
- `config/` wires Spring Boot, Flyway, security, and application properties.

`infraestructure` is misspelled in package names on purpose for compatibility. Do not rename it casually.

## Core flows

### Auth and password reset

```mermaid
sequenceDiagram
    participant User
    participant AuthController
    participant AuthService
    participant PasswordResetService
    participant Mail as Resend mail adapter
    participant DB as PostgreSQL

    User->>AuthController: POST /auth/login
    AuthController->>AuthService: load authenticated user
    AuthService->>DB: load user
    AuthController-->>User: authenticated user + JSESSIONID

    User->>AuthController: forgot password
    AuthController->>PasswordResetService: requestReset(email)
    PasswordResetService->>DB: store hashed, expiring token
    PasswordResetService->>Mail: send reset link when RESEND_API_KEY exists
    User->>AuthController: reset password(token, newPassword)
    AuthController->>PasswordResetService: validate token + update BCrypt password
```

Defensible choices: email normalization, BCrypt password hashing, hashed reset tokens, token expiry, used-token invalidation, and non-enumerating forgot-password behavior.

### Manual transaction and history

```mermaid
flowchart TD
    A[Authenticated request] --> B[TransactionController]
    B --> C[TransactionService]
    C --> D[AuthenticatedUserProvider]
    C --> E[TransactionRepository]
    E --> F[(transactions table)]

    B -->|POST /transactions| C
    B -->|PUT /transactions/id| C
    B -->|GET /transactions with filters| C
```

Manual capture stays available even when AI is unavailable. Transaction reads and writes are scoped to the current authenticated user; history supports optional `from`, `to`, and `category` filters and returns totals with the item list.

### Text AI interpretation

```mermaid
sequenceDiagram
    participant Client
    participant Controller as TransactionController
    participant RateLimit as AiInterpretRateLimiter
    participant Assistant as TransactionAssistantFacade
    participant OpenAI

    Client->>Controller: POST /transactions/interpret { prompt }
    Controller->>Controller: validate prompt length
    Controller->>RateLimit: check user-scoped limit
    Controller->>Assistant: interpret(prompt)
    Assistant->>OpenAI: structured interpretation request
    OpenAI-->>Assistant: draft payload
    Assistant-->>Controller: OK / INCOMPLETE / OUT_OF_SCOPE
    Controller-->>Client: draft response + rate-limit headers
```

This endpoint returns a draft for review; it does not persist the transaction by itself.

### Voice AI tool-calling flow

```mermaid
sequenceDiagram
    participant Client
    participant Controller as TransactionController
    participant Assistant as TransactionAssistantFacade
    participant STT as OpenAI transcription
    participant LLM as OpenAI chat + Spring AI tools
    participant Service as TransactionService
    participant TTS as OpenAI speech

    Client->>Controller: POST /transactions/ai multipart audio
    Controller->>Assistant: transcribe(file)
    Assistant->>STT: audio -> text
    Assistant->>LLM: user text with transaction tools
    LLM->>Service: persist/list transaction when tool is selected
    Service-->>LLM: tool result
    Assistant->>TTS: assistant text -> MP3
    Assistant-->>Client: audio/mp3 attachment
```

This is the demo voice flow. It intentionally combines transcription, LLM tool calling, application use cases, and TTS into a single endpoint.

## Local setup

1. Copy the local environment template:

   ```bash
   cp .env.example .env
   ```

2. Fill values you need:

   | Variable | Purpose |
   |----------|---------|
   | `OPENAI_API_KEY` | Required for real AI flows and AI integration tests. |
   | `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB` | Optional local database overrides. Defaults match Compose. |
   | `POSTGRES_HOST`, `POSTGRES_PORT` | PostgreSQL host and port (defaults: `localhost`, `5432`). |
   | `POSTGRES_SSLMODE` | PostgreSQL JDBC SSL mode (`prefer` by default for local Docker; set `require` in production). |
   | `SUPABASE_URL` | Supabase project base URL used to validate `/v1` ES256 bearer tokens (issuer `<SUPABASE_URL>/auth/v1`, JWKS `<SUPABASE_URL>/auth/v1/.well-known/jwks.json`). |
   | `SUPABASE_JWKS_CONNECT_TIMEOUT`, `SUPABASE_JWKS_READ_TIMEOUT` | Connect and read timeouts for fetching the Supabase JWKS (defaults: `5s`, `5s`). |
   | `APP_ALLOWED_ORIGINS` | Comma-separated allowed CORS origins for `/v1/**` (empty by default, allowing none, without credentials). |
   | `RESEND_API_KEY`, `RESEND_SENDER` | Optional password reset email delivery. Missing API key skips sending and logs a warning. |
   | `PASSWORD_RESET_BASE_URL`, `PASSWORD_RESET_TOKEN_TTL` | Password reset link base URL and token lifetime. |

   For Supabase in production, connect through the session pooler on port `5432` with `POSTGRES_USER=postgres.<project-ref>` and `POSTGRES_SSLMODE=require`, because the direct database host is IPv6-only.

3. Run the full stack:

   ```bash
   docker compose up -d --build
   ```

   The API is exposed at `http://localhost:8080`.

For IDE/JVM runs, start only the database and then run the app locally:

```bash
docker compose up -d database
./gradlew bootRun
```

## Tests and verification

Use the Gradle wrapper:

```bash
./gradlew test
```

Useful focused checks:

```bash
./gradlew test --tests "dio.budgeting.BudgetingApplicationTests"
./gradlew test --tests "dio.budgeting.infraestructure.persistence.FlywayMigrationIT"
./gradlew test --tests "dio.budgeting.infraestructure.ai.ToolCallingIT"
```

Notes for reviewers:

- `OPENAI_API_KEY` is required for real AI flows; OpenAI integration tests are gated by environment and call the real API when enabled.
- `FlywayMigrationIT` is the safest deterministic integration check because it uses Testcontainers PostgreSQL and no OpenAI credentials.
- `spring.jpa.hibernate.ddl-auto=validate` means persistence changes must include matching Flyway migrations.
- `src/main/java/dio/budgeting/config/FlywayConfig.java` is load-bearing for Boot 4 startup ordering; do not remove it without proving startup still works.

## Weekly database backup

`.github/workflows/weekly-db-backup.yml` runs every Sunday at 06:00 UTC (and on `workflow_dispatch`), streams `pg_dump --schema=public` over TLS through `gzip` and [`age`](https://github.com/FiloSottile/age) asymmetric encryption, and pushes the `.sql.gz.age` snapshot to a separate **private** GitHub repository (pruning snapshots older than the latest 12 from the working tree; older snapshots remain in git history). It never uploads a GitHub Actions artifact and refuses to run if the target repository is not private.

Notes:
- Create the private backup repository with an initial commit (e.g. an empty README) so checkout finds a default branch.
- Because `budgeting-api` is public and backup commits go to the private repo, GitHub disables scheduled workflows after 60 days without activity on `budgeting-api`; re-enable the workflow in the Actions tab if it pauses.

Required repository secrets in `budgeting-api`:

| Secret | Value |
|--------|-------|
| `BACKUP_DATABASE_URL` | PostgreSQL connection URI using the Supabase session pooler on port `5432` with `sslmode=require` and a role with `BYPASSRLS` (such as `postgres.<project-ref>`). |
| `BACKUP_AGE_PUBLIC_KEY` | Public key (`age1...`) from `age-keygen -o key.txt`. Keep the private key offline in a password manager; never store it in GitHub. |
| `BACKUP_REPO` | Private destination repository in `owner/repo` format (e.g. `nicolassbon/budgeting-backups`). |
| `BACKUP_REPO_TOKEN` | Fine-grained PAT with `Contents: Read and write` scoped only to `BACKUP_REPO`. |

To restore a backup locally (**warning:** dumps use `--clean --if-exists`, so restoring drops and recreates existing objects in `public` on the target database):

```bash
set -o pipefail
age -d -i key.txt backups/budgeting-YYYY-MM-DDTHHMMSSZ.sql.gz.age | gunzip > restore.sql
psql --single-transaction -v ON_ERROR_STOP=1 "$TARGET_DATABASE_URL" -f restore.sql
rm -f restore.sql
```

## MVP constraints worth preserving

- Keep the documentation set minimal: README plus the architecture/defense note in `docs/ARCHITECTURE_DECISION.md` are enough for the current backend.
- Keep manual transaction paths available even if AI flows fail.
- Preserve `/api/sinthesize` spelling unless a compatibility-breaking API rename is explicitly planned.
- Keep `domain/` and `application/` free of Spring imports (hexagonal boundaries).
