# User Auth Specification

## Purpose

Define registration, login, logout, session, and auth migration behavior for budgeting-api.

## Requirements

### Requirement: Reject public registration

The system MUST close `POST /auth/register` so public account creation is disabled. The endpoint SHALL remain reachable without authentication (subject to CSRF protection), ignore any request body, create no user, and respond with HTTP `403` and `{"error":"registration_closed","message":"Registration is closed"}`.

#### Scenario: Reject registration attempt
- GIVEN any request to `POST /auth/register` with a valid CSRF token (unused email, existing email, or empty body)
- WHEN the client submits the request
- THEN the response SHALL be `403` with `{"error":"registration_closed","message":"Registration is closed"}`
- AND no user account SHALL be created or modified

### Requirement: Authenticate with a server-side session

The system MUST authenticate valid email/password credentials, MUST store passwords only as encoded values, and SHALL establish an httpOnly session cookie for subsequent requests.

#### Scenario: Login creates a session
- GIVEN a registered user with valid credentials
- WHEN the client logs in
- THEN the response SHALL authenticate the user
- AND subsequent protected requests with the session cookie SHALL be treated as authenticated

#### Scenario: Reject invalid credentials
- GIVEN an unknown email or wrong password
- WHEN the client logs in
- THEN the response SHALL deny authentication

### Requirement: Terminate authenticated sessions

The system MUST provide logout and SHALL invalidate the active session so the prior cookie no longer grants access.

#### Scenario: Logout revokes access
- GIVEN an authenticated session
- WHEN the client logs out
- THEN the session SHALL be invalidated
- AND a later protected request with that prior session SHALL be unauthenticated

### Requirement: Preserve auth migration safety

The system MUST define migrations for user records, encoded password storage, transaction ownership backfill or rollout handling, and any role data used for access decisions.

#### Scenario: Startup after migration
- GIVEN the auth schema migration is applied
- WHEN the application starts with JPA validation enabled
- THEN auth and transaction ownership tables/columns SHALL validate successfully

#### Scenario: Least-privileged role data remains compatible
- GIVEN roles are stored for local users
- WHEN a new user is created or migrated
- THEN the assigned role SHALL be least-privileged by default
