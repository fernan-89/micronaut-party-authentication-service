# Thinklab Party Authentication Service

**Version:** v1.0.0-BIAN

**Status:** Reference implementation (ThinkLab portfolio project)

## Overview

The Thinklab Party Authentication Service is the platform's authoritative IAM record for tenant
operators. It implements the BIAN-aligned `party-authentication` Service Domain (ADR-013): the
`User` is the Control Record, always scoped to an Organisation from the Party Reference Data
Directory (`X-Tenant-Id`), and every route follows the `/{control-record-id}/{behavior-qualifier}`
convention (`initiate`, `retrieve`, `update`, `control`) instead of ad-hoc REST verbs. It
consolidates the four competing user-model prototypes of the original Postman blueprint into one
contract (ADR-016).

Built with Java 25 and Micronaut 5 on a strict Hexagonal Architecture and a fully reactive
stack (Project Reactor, Micronaut Data MongoDB).

## Technology Stack

* **Runtime:** Java 25 LTS
* **Framework:** Micronaut 5 (AOT optimized, reflection-free DI and Serde)
* **Reactive Engine:** Project Reactor (Mono / Flux)
* **Persistence:** Micronaut Data MongoDB (`thinklab_party_authentication_db`, collection `users`) with optimistic locking (`@Version`)
* **Observability:** W3C Trace Context, SLF4J/Logback, Reactor MDC bridge
* **Containerization:** Google Distroless (nonroot), read-only root filesystem
* **Testing:** JUnit 5, Mockito, Reactor Test (exhaustive FSM matrix, use cases, controller, adapter, entity, handler)
* **Documentation:** OpenAPI 3.0 / Swagger generated at compile time

## Domain Model

```text
User { id, organisationId, fullName, email, role, status, createdAt, updatedAt }
role:   ADMIN | OPERATOR | VIEWER | REQUESTER
status: PENDING | ACTIVE | SUSPENDED | DEACTIVATED
```

### Lifecycle (ADR-016)

```text
PENDING -> ACTIVE <-> SUSPENDED
PENDING | ACTIVE | SUSPENDED -> DEACTIVATED (terminal, no exit, no DELETE)
```

* Every control operation loads the aggregate and lets the domain validate the transition before
  persisting — never a blind partial write.
* A `DEACTIVATED` user cannot be updated.
* Email is unique per Organisation (checked explicitly before creation).
* Credentials are never stored or logged by this service; hashing is delegated to the Hash Token Registry.

## BIAN Behavior Qualifier Contract (`/party-authentication/v1`)

`X-Tenant-Id` (Organisation UUID) is mandatory on every route that takes a user (ADR-023: another tenant's user is a 404) and on `initiate` and the collection `retrieve`;
`X-Executor` is mandatory on every mutation. There is no `DELETE`.

`initiate`, `update` and the three `control` routes require the role `ADMIN` or `SERVICE` (ADR-024); any other role is a 403.
With the security on, the role is the one of the bearer token, never one the client sends.

| Behavior Qualifier | Method & Path |
|---|---|
| initiate | `POST /party-authentication/v1/initiate` |
| retrieve (single) | `GET /party-authentication/v1/{id}/retrieve` |
| retrieve (collection, optional `status`) | `GET /party-authentication/v1/retrieve`: comes in parts, newest first, 100 at a time and at most 500 with `limit`, the address of the next one in the `Link` header (kit ADR-018) |
| update | `PUT /party-authentication/v1/{id}/update` |
| control/activate, suspend, deactivate | `PUT /party-authentication/v1/{id}/control/{action}` |

### Error catalog (RFC 7807, `error_code` field)

| error_code | HTTP | Meaning |
|---|---|---|
| `ERR-USR-00404` | 404 | User not found |
| `ERR-USR-00401` | 401 | Invalid credentials (generic: unknown user, no password, wrong password or inactive user) |
| `ERR-USR-00403` | 403 | The caller's role may not do this: only an administrator or a service creates or changes users (ADR-024); only those or the user themselves change a credential or revoke sessions (ADR-020) |
| `ERR-USR-00409` | 409 | Duplicate email in the Organisation, or illegal/idempotent lifecycle transition |
| `ERR-VALIDATION-00400` | 400 | Payload/header/identifier validation failure (including a malformed `X-Tenant-Id`) |
| `ERR-INTERNAL-00500` | 500 | Unexpected technical failure |

Example:

```bash
curl -X POST http://localhost:8082/party-authentication/v1/initiate \
  -H "Content-Type: application/json" \
  -H "X-Tenant-Id: 6f1c7a52-3d0b-4a44-9c3e-0a7d1f6e2b10" \
  -H "X-Executor: admin-user-01" \
  -d '{"fullName":"Ada Lovelace","email":"ada@thinklab.com","role":"OPERATOR"}'
```

## Operational Procedures

```bash
# Build, run AOT optimizations and test
./gradlew clean build

# Start the service (default port 8082)
./gradlew run

# Container image
docker build -t thinklab-party-authentication-service:latest .
```

* **Health:** `http://localhost:8082/health`
* **Swagger UI:** `http://localhost:8082/swagger-ui`
* **Postman suite:** `docs/postman/` (lifecycle + negative scenarios)

### Configuration

| Variable | Default | Purpose |
|---|---|---|
| `MICRONAUT_SERVER_PORT` | `8082` | HTTP port |
| `MONGODB_URI` | `mongodb://localhost:27017/thinklab_party_authentication_db` | MongoDB connection |
| `HASH_SERVICE_URL` | `http://localhost:8080` | Hash Token Registry base URL |
| `THINKLAB_SECURITY_ENABLED` | `false` | Requires a bearer token outside the public paths |
| `THINKLAB_JWT_PRIVATE_KEY` | *(generated)* | Issuer's EC P-256 signing key, a JWK; unset generates an ephemeral one (dev only) |
| `THINKLAB_BOOTSTRAP_SECRET`, `THINKLAB_CLIENT_SECRET` | *(unset)* | Secrets of the registered `thinklab.security.service-clients` for `token/service` |

## Authentication and sessions (ADR-020, ADR-021)

This service is the platform's sole token **issuer** (every other service only verifies, via
`thinklab-service-kit`'s `JwtVerifier`). Security is off by default; set `THINKLAB_SECURITY_ENABLED=true`.

| Route | Purpose |
|---|---|
| `POST /party-authentication/v1/session/initiate` | Public login: `{organisationId, email, password}` → `{accessToken, tokenType, expiresIn, refreshToken, refreshExpiresIn}` |
| `PUT /party-authentication/v1/{id}/credential/update` | Sets or replaces the password (Argon2id, 12-128 characters); admin or the user themselves |
| `POST /party-authentication/v1/session/refresh` | Exchanges a refresh token for a new access + refresh token pair (single-use; reuse revokes the session) |
| `POST /party-authentication/v1/session/revoke` | Logout: revokes the session of the given refresh token (silent on an unknown one) |
| `PUT /party-authentication/v1/{id}/session/control/revoke` | Forced logout: revokes every session of a user; admin, service or the user themselves |
| `POST /party-authentication/v1/session/federated` | Opens a session for a user the identity-federation service authenticated against an external provider (same tokens as a password login; SERVICE role only, ADR-022) - internal only, denied at the platform gateway |
| `GET /party-authentication/v1/session/revoked` | The revoked-session list other services poll — internal only, denied at the platform gateway |
| `POST /party-authentication/v1/token/service` | Client-credentials token for service-to-service calls — internal only, denied at the platform gateway |
| `GET /party-authentication/v1/.well-known/jwks.json` | This service's public signing key(s), for every verifier |

## Access keys (ADR-025)

A key a person creates so that a program of theirs, such as an assistant, reads the platform in their name. It only reads and lasts 90 days.

| Route | Purpose |
|---|---|
| `POST /party-authentication/v1/access-key/initiate` | Creates a key of the caller: `{name}` → `{id, name, accessKey, createdAt, expiresAt}`. The only answer that shows the key; not for a `REQUESTER` |
| `GET /party-authentication/v1/access-key/retrieve` | The caller's keys, in parts, each `ACTIVE`, `EXPIRED` or `REVOKED`; an administrator asks for those of anyone with `userId` |
| `GET /party-authentication/v1/access-key/{id}/retrieve` | One of them |
| `PUT /party-authentication/v1/access-key/{id}/control/revoke` | Cancels it, and the tokens it yielded; the owner or an administrator |
| `POST /party-authentication/v1/token/access-key` | Exchanges `{accessKey}` for an access token of ten minutes with the role `VIEWER` - internal only, denied at the platform gateway |

## Architecture Decision Records

`docs/adr/`: 001 hexagonal reactive stack · 005 UUID identity sovereignty · 013 BIAN service domain
conventions · 016 party authentication domain model · 020 credentials, sessions and platform security ·
021 asymmetric tokens, refresh rotation and session revocation · 025 access keys that only read.

### Automated Tests

```bash
./gradlew test               # unit suite + 100% line/branch coverage gate (no Docker needed)
./gradlew integrationTest    # Testcontainers suite against a real MongoDB replica set and NATS JetStream (needs Docker)
./gradlew check              # both, as CI runs it
```

The integration suite (`src/integrationTest`, platform
[ADR-025](https://github.com/fernan-89/micronaut-hash-token-registry-service/blob/master/docs/adr/025-integration-tests-with-testcontainers.md))
runs the service against a real MongoDB replica set and NATS JetStream: user creation writing the user and its `user.initiated` outbox event atomically (and rolling both back when the append fails), users, credentials, refresh-token rotation under concurrency (exactly one winner), idempotent revocation under concurrency, and the declared indexes, including the unique ones on `tokenHash` and `sessionId`. Integration tests use `@MicronautTest(packages = "com.thinklab")`: without it Micronaut Data MongoDB stops mapping `@Id` to `_id` for entities outside the test's own package.

## Shared code

The RFC 7807 error answers (`GlobalExceptionHandler`) and the Hash Token Registry client come from
`micronaut-thinklab-service-kit` (its ADR-006). The HTTP status of a business error is the last three digits of its
code, so a new exception needs no mapping here.

## License

Licensed under the [PolyForm Strict License 1.0.0](LICENSE): you may read and use this software for noncommercial purposes only. Modifying it, creating derivative works, redistributing it and any commercial use are not permitted without a separate written license. This software is not open source.

