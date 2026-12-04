# InfraXen

**AI-powered Unified DevOps and Cloud Engineering Platform**

*Design. Build. Deploy. Monitor. Troubleshoot.*

[![Java](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?style=flat-square&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Spring Security](https://img.shields.io/badge/Spring%20Security-Stateless%20JWT-6DB33F?style=flat-square&logo=springsecurity&logoColor=white)](https://spring.io/projects/spring-security)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=flat-square&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Flyway](https://img.shields.io/badge/Flyway-Migrations-CC0200?style=flat-square&logo=flyway&logoColor=white)](https://flywaydb.org/)
[![RabbitMQ](https://img.shields.io/badge/RabbitMQ-4-FF6600?style=flat-square&logo=rabbitmq&logoColor=white)](https://www.rabbitmq.com/)
[![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=flat-square&logo=docker&logoColor=white)](https://www.docker.com/)

---

## Introduction

**InfraXen** is an actively developed, AWS-first cloud engineering and DevOps platform designed to unify infrastructure design, provisioning workflows, observability, and AI-assisted troubleshooting behind a single multi-tenant control plane.

The repository currently implements a **hardened Spring Boot 4.1.2 backend foundation** featuring stateless JWT authentication, concurrency-safe refresh-token rotation with reuse detection, temporary brute-force lockout protection, and database-backed multi-tenant organization RBAC (`OWNER`, `ADMIN`, `MEMBER`).

---

## Project Vision & Problem Statement

Modern cloud engineering teams routinely split workflows across fragmented consoles, CLI tools, Terraform repositories, monitoring dashboards, and ticketing systems. Investigating an incident or provisioning a new environment requires context-switching across multiple tools with inconsistent access controls.

InfraXen's long-term goal is to unify these workflows into a single platform—providing a visual infrastructure editor, terminal workflows, approval-gated Terraform/OpenTofu execution, CloudWatch observability, and AI-assisted root-cause diagnosis—anchored on strict multi-tenant organization isolation from day one.

> **Note:** InfraXen is designed to orchestrate and integrate with cloud providers and existing IaC ecosystems (such as AWS and Terraform/OpenTofu), not replace them.

---

## Key Capabilities: Implemented vs. Planned

| Area | Implemented Today (Verified in Codebase) | Planned / Roadmap |
| :--- | :--- | :--- |
| **Identity & Auth** | Registration, BCrypt (strength 12), stateless JWT (`HS256`, `kid`), refresh-token rotation, reuse detection, `logout`, `logout-all`, password change, temporary lockout | Email verification, password reset, MFA |
| **Multi-Tenancy & RBAC** | Organizations, `OWNER`/`ADMIN`/`MEMBER` DB-backed RBAC, org switching, privilege-escalation & last-owner guards | Cross-organization audit logs, fine-grained resource policies |
| **Cloud & IaC** | Tenant authorization boundary (`OrganizationAuthorizationService`) designed for future resource scoping | AWS IAM Role + External ID onboarding, resource discovery & graph, Terraform/OpenTofu generation & approval execution |
| **Observability & AI** | Spring Boot Actuator (`/actuator/health`) | CloudWatch metrics/logs, AI-assisted diagnosis, cost intelligence |
| **Frontend & Workers** | Vite + TypeScript starter shell (`frontend/`), `workers/` placeholder | Full React UI, isolated async execution workers over RabbitMQ |

---

## Architecture Overview

Currently, `infraxen-api` serves as the core control-plane API backed by PostgreSQL 16 (with Flyway migrations) and RabbitMQ 4 (provisioned via Docker Compose for upcoming asynchronous worker pipelines).

```mermaid
flowchart LR
    Client["Client / Frontend (Vite + TS)"] -->|HTTPS / REST + Bearer JWT| API["Spring Boot API (infraxen-api :8080)"]

    subgraph Backend["Backend Modules"]
        Sec["Security Filter & EntryPoint"]
        Auth["Auth & Refresh Token Service"]
        Org["Organization & DB RBAC Service"]
    end

    API --> Sec --> Auth
    Sec --> Org
    Auth --> PG[("PostgreSQL 16 (:5433)")]
    Org --> PG
    API -.->|Planned Async Jobs| RMQ[("RabbitMQ 4 (:5672)")]
    RMQ -.->|Planned| Workers["Isolated Execution Workers"]
    Workers -.->|Planned IAM AssumeRole| AWS["AWS Accounts & Resources"]
```

*Solid lines indicate active components; dashed lines indicate planned platform integrations.*

---

## Authentication & Security Architecture

InfraXen separates short-lived stateless **JWT access tokens** from long-lived opaque **refresh tokens** stored only as SHA-256 hashes in PostgreSQL with session-family tracking.

```mermaid
sequenceDiagram
    participant C as Client
    participant F as JwtAuthenticationFilter
    participant A as AuthController / AuthService
    participant R as RefreshTokenService
    participant DB as PostgreSQL

    C->>A: POST /api/v1/auth/login (email, password)
    A->>DB: SELECT ... FOR UPDATE (check lockout, BCrypt)
    A->>R: createRefreshToken(user) [new family_id]
    R->>DB: INSERT sha256(token), family_id, expires_at
    A-->>C: 200 OK (accessToken JWT + raw refreshToken)

    C->>F: Request with Authorization: Bearer accessToken
    F->>F: Verify sig, exp, iat, iss, aud, kid, token_type=access
    F->>DB: Load user, check enabled & password_changed_at
    F-->>C: Authenticated SecurityContext

    C->>A: POST /api/v1/auth/refresh (refreshToken)
    A->>R: rotateRefreshToken(rawToken)
    R->>DB: SELECT ... FOR UPDATE (by token_hash)
    alt Token valid & active
        R->>DB: Revoke old token (ROTATED), insert new token (same family_id)
        R-->>C: 200 OK (new accessToken + new refreshToken)
    else Already rotated token replayed
        R->>DB: Revoke entire family_id (REUSE_DETECTED)
        R-->>C: 401 Unauthorized (generic error)
    end
```

---

## Technology Stack

### Backend & Security
![Java 21](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot 4.1.2](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring%20Security-Stateless-6DB33F?style=flat-square&logo=springsecurity&logoColor=white)
![Spring Data JPA](https://img.shields.io/badge/Spring%20Data-JPA-6DB33F?style=flat-square)
![JJWT 0.12.6](https://img.shields.io/badge/JJWT-0.12.6-000000?style=flat-square&logo=jsonwebtokens&logoColor=white)
![BCrypt](https://img.shields.io/badge/Password%20Hashing-BCrypt%20(12)-blue?style=flat-square)

### Data, Messaging & Tooling
![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=flat-square&logo=postgresql&logoColor=white)
![Flyway](https://img.shields.io/badge/Flyway-Migrations-CC0200?style=flat-square)
![RabbitMQ 4](https://img.shields.io/badge/RabbitMQ-4--management-FF6600?style=flat-square&logo=rabbitmq&logoColor=white)
![Maven](https://img.shields.io/badge/Build-Maven%20Wrapper-C71A36?style=flat-square&logo=apachemaven&logoColor=white)
![Docker Compose](https://img.shields.io/badge/Docker-Compose-2496ED?style=flat-square&logo=docker&logoColor=white)

### Frontend (Starter)
![Vite 8](https://img.shields.io/badge/Vite-8.3.6-646CFF?style=flat-square&logo=vite&logoColor=white)
![TypeScript](https://img.shields.io/badge/TypeScript-7.0.2-3178C6?style=flat-square&logo=typescript&logoColor=white)

---

## Backend Modules & Responsibilities

| Package | Responsibility |
| :--- | :--- |
| `com.infraxen.config` | Stateless `SecurityConfig`, CORS configuration, `JwtProperties` startup validation, `PasswordConfig` (`BCryptPasswordEncoder(12)`), `RestAuthenticationEntryPoint` (401), `RestAccessDeniedHandler` (403) |
| `com.infraxen.common.exception` | `GlobalExceptionHandler` for structured JSON responses (`ResourceNotFoundException`, `DuplicateResourceException`, validation errors, `ResponseStatusException`) |
| `com.infraxen.user` | User registration, login with temporary lockout, `JwtService` (`HS256`, `kid` rotation), `JwtAuthenticationFilter`, `RefreshTokenServiceImpl` (SHA-256 hashing, rotation, reuse detection), `logout`, `logout-all`, and `change-password` |
| `com.infraxen.organization` | Multi-tenant organization CRUD, `OrganizationMembership` & `OrganizationRole` (`OWNER`, `ADMIN`, `MEMBER`), `OrganizationAuthorizationService`, org switching, and member management |

---

## API Endpoints

All endpoints below are verified against `AuthController`, `OrganizationController`, and `SecurityConfig`.

### Authentication & Account (`/api/v1/auth`)

| Method | Path | Auth Required | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/actuator/health` | Public | Spring Boot Actuator health endpoint |
| `POST` | `/api/v1/auth/register` | Public | Register a new user (`201 Created`) |
| `POST` | `/api/v1/auth/login` | Public | Authenticate and issue access JWT + refresh token (`200 OK`) |
| `POST` | `/api/v1/auth/refresh` | Public | Rotate refresh token and issue new access JWT (`200 OK`) |
| `POST` | `/api/v1/auth/logout` | Public | Idempotently revoke a single refresh token (`200 OK`) |
| `POST` | `/api/v1/auth/logout-all` | Bearer JWT | Revoke all active refresh tokens for the authenticated user (`200 OK`) |
| `POST` | `/api/v1/auth/change-password` | Bearer JWT | Verify current password, update hash, invalidate older JWTs & all refresh tokens (`200 OK`) |

### Organizations & RBAC (`/api/v1/organizations`)

| Method | Path | Auth & Minimum Role | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/organizations` | Bearer JWT (any enabled user) | Create organization and assign creator as `OWNER` (`201 Created`) |
| `GET` | `/api/v1/organizations` | Bearer JWT | List only organizations the authenticated user belongs to (`200 OK`) |
| `GET` | `/api/v1/organizations/{id}` | Bearer JWT + `MEMBER` | Get organization details (cross-tenant access returns `403`) |
| `POST` | `/api/v1/organizations/{id}/switch` | Bearer JWT + `MEMBER` | Validate DB membership and return active organization context + role |
| `GET` | `/api/v1/organizations/{id}/members` | Bearer JWT + `MEMBER` | List organization members (no password hashes exposed) |
| `POST` | `/api/v1/organizations/{id}/members` | Bearer JWT + `ADMIN` (`OWNER` for `ADMIN`/`OWNER`) | Add member by email (`201 Created`) |
| `PATCH` | `/api/v1/organizations/{id}/members/{memberUserId}` | Bearer JWT + `ADMIN` (`OWNER` for `ADMIN`/`OWNER`) | Update member role (protects last `OWNER`) |
| `DELETE` | `/api/v1/organizations/{id}/members/{memberUserId}` | Bearer JWT + `ADMIN` (`OWNER` for `ADMIN`/`OWNER`) | Remove member (`204 No Content`, protects last `OWNER`) |

---

## Database Schema Overview

Schema migrations are managed by Flyway in `backend/src/main/resources/db/migration/`:

| Migration | Summary |
| :--- | :--- |
| `V1__create_organizations.sql` | Creates `organizations` (`id` UUID PK, `name`, unique `slug`, `created_at`, `updated_at`) |
| `V2__create_users_and_auth_tables.sql` | Creates `users` (with case-insensitive unique index `uk_users_email_lower`), `organization_memberships` (`OWNER`/`ADMIN`/`MEMBER` check constraint, unique `(user_id, organization_id)`), and `refresh_tokens` (`token_hash` `VARCHAR(64)` unique) |
| `V3__add_refresh_token_family_and_reuse_detection.sql` | Adds `family_id`, `replaced_by_token_id`, `revocation_reason`, and `idx_refresh_tokens_family` to `refresh_tokens` |
| `V4__add_user_login_lockout_columns.sql` | Adds `failed_login_attempts` and `locked_until` to `users` |
| `V5__add_org_memberships_org_index.sql` | Adds `idx_org_memberships_org_id` on `organization_memberships(organization_id)` |
| `V6__add_user_password_changed_at.sql` | Adds `password_changed_at` to `users` |

---

## Security Features Explained

- **JWT Hardening (`JwtService` & `JwtProperties`)**: Enforces `>= 256`-bit Base64 secrets on startup (rejecting missing, placeholder, or single-byte low-entropy keys). Validates signature, `exp`, `iat`, `iss`, `aud`, UUID `sub`, `email`, and `token_type = "access"`. Supports zero-downtime key rotation via `kid` headers and `jwt.previous-keys`.
- **Stale JWT Invalidation**: `JwtAuthenticationFilter` rejects access tokens whose `iat` precedes `users.password_changed_at` and never swallows unexpected repository/database errors.
- **Refresh Token Rotation & Replay Detection**: Raw refresh tokens are 256-bit `SecureRandom` values; only SHA-256 hex digests are persisted. Concurrent refresh calls serialize via `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`). Replaying an already-rotated token revokes the entire `family_id` (`REUSE_DETECTED`), while expired tokens and ordinary logouts are handled separately without false reuse alerts.
- **Brute-Force & Enumeration Protection**: Failed logins are tracked under a row-level pessimistic write lock; exceeding `auth.login.max-failed-attempts` (default `5`) triggers a temporary `900`-second lockout (`429 Too Many Requests`) that auto-expires to prevent permanent lockout DoS. Disabled accounts return the same `401` message as invalid credentials on login.
- **Tenant Isolation & RBAC**: Every organization-scoped operation verifies live membership in `organization_memberships` via `OrganizationAuthorizationService`. Cross-tenant requests and non-existent organization UUIDs both return `403 Forbidden` to prevent UUID enumeration.
- **Non-Leaky Logging**: Security events (`SECURITY_EVENT=...`) record only user/family/token/organization UUIDs and event codes—never passwords, BCrypt hashes, JWTs, or refresh tokens.

---

## Project Directory Structure

```text
InfraXen/
├── backend/
│   ├── src/main/java/com/infraxen/
│   │   ├── common/exception/          # GlobalExceptionHandler & custom exceptions
│   │   ├── config/                    # SecurityConfig, JwtProperties, PasswordConfig, 401/403 handlers
│   │   ├── organization/              # Organization entity, membership RBAC, controller, services, DTOs
│   │   └── user/                      # User, Auth, RefreshToken, JwtService, JwtAuthenticationFilter
│   ├── src/main/resources/
│   │   ├── db/migration/              # Flyway SQL migrations (V1 through V6)
│   │   ├── application.yml            # Datasource, Flyway, RabbitMQ, JWT, CORS config
│   │   └── application.properties
│   ├── src/test/java/com/infraxen/    # Unit & MockMvc security/controller tests
│   ├── mvnw / mvnw.cmd                # Maven Wrapper
│   └── pom.xml
├── frontend/                          # Vite + TypeScript starter template
├── workers/                           # Placeholder for planned background workers
├── infrastructure/                    # Placeholder for Docker/cloud IaC
├── docs/                              # Placeholder for technical documentation
├── docker-compose.yml                 # PostgreSQL 16 (:5433) + RabbitMQ 4 (:5672 / :15672)
├── .env.example                       # Safe environment variable template
└── README.md
```

---

## Local Development Setup (Windows 11)

### Prerequisites
- **Windows 11** with PowerShell
- **Java 21** (JDK 21)
- **Docker Desktop** (for PostgreSQL 16 and RabbitMQ 4)
- **Git**

### 1. Generate a Strong `JWT_SECRET` (PowerShell)

```powershell
$bytes = New-Object byte[] 64
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```

### 2. Configure `.env`

Copy `.env.example` to `.env` and replace `JWT_SECRET` with the generated Base64 value:

```powershell
Copy-Item .env.example .env
```

*(Ensure `.env` is never committed; `.gitignore` already excludes `.env` and `.env.*`.)*

---

## Environment Variables (`.env.example`)

| Variable | Description | Example / Default in `.env.example` |
| :--- | :--- | :--- |
| `POSTGRES_DB` | PostgreSQL database name | `infraxen` |
| `POSTGRES_USER` | PostgreSQL username | `infraxen_user` |
| `POSTGRES_PASSWORD` | PostgreSQL password | `InfraXenLocalDB_2026` |
| `RABBITMQ_USER` | RabbitMQ default user | `infraxen_user` |
| `RABBITMQ_PASSWORD` | RabbitMQ default password | `InfraXenLocalMQ_2026` |
| `JWT_SECRET` | Base64-encoded 256-bit+ HMAC secret (required) | `replace-with-base64-encoded-256-bit-secret` |
| `JWT_KEY_ID` | Active `kid` header for newly signed JWTs | `key-1` |
| `JWT_ACCESS_TOKEN_EXPIRATION` | Access token TTL in milliseconds | `900000` |
| `JWT_REFRESH_TOKEN_EXPIRATION_SECONDS` | Refresh token TTL in seconds | `604800` |
| `JWT_ISSUER` | Expected JWT `iss` claim | `infraxen-api` |
| `JWT_AUDIENCE` | Expected JWT `aud` claim | `infraxen-client` |
| `CORS_ALLOWED_ORIGINS` | Allowed CORS origins (in `application.yml`) | `http://localhost:5173` |

---

## Docker Setup

Start PostgreSQL 16 (host port `5433`) and RabbitMQ 4 (`5672` AMQP, `15672` Management UI):

```powershell
docker compose up -d
docker compose ps
```

---

## Backend Build & Run Commands

Compile the backend using the Maven Wrapper:

```powershell
.\backend\mvnw.cmd clean compile -f backend/pom.xml
```

Run the Spring Boot API on port `8080` (with `.env` variables loaded into your PowerShell session):

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]+)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1].Trim(), $matches[2].Trim(), "Process")
    }
}
.\backend\mvnw.cmd spring-boot:run -f backend/pom.xml
```

Verify the health endpoint:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

---

## API Testing Examples (PowerShell)

### 1. Register & Login

```powershell
# Register
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/auth/register" `
  -ContentType "application/json" `
  -Body '{"name":"Alex","email":"alex@example.com","password":"StrongPassword123!"}'

# Login
$login = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/auth/login" `
  -ContentType "application/json" `
  -Body '{"email":"alex@example.com","password":"StrongPassword123!"}'
```

### 2. Create & Switch Organizations

```powershell
$headers = @{ Authorization = "Bearer $($login.accessToken)" }

# Create Organization (caller becomes OWNER)
$org = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/organizations" `
  -Headers $headers -ContentType "application/json" `
  -Body '{"name":"Acme Cloud"}'

# Switch Organization
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/organizations/$($org.id)/switch" `
  -Headers $headers
```

### 3. Refresh Token & Logout

```powershell
# Rotate Refresh Token
$refreshed = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/auth/refresh" `
  -ContentType "application/json" `
  -Body (@{ refreshToken = $login.refreshToken } | ConvertTo-Json)

# Logout current session
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/auth/logout" `
  -ContentType "application/json" `
  -Body (@{ refreshToken = $refreshed.refreshToken } | ConvertTo-Json)
```

---

## Roadmap

### Completed Foundation
- [x] Docker Compose setup (PostgreSQL 16 + RabbitMQ 4)
- [x] Flyway database migrations (`V1`–`V6`)
- [x] User registration, BCrypt hashing, and stateless JWT authentication
- [x] Refresh token rotation, SHA-256 storage, pessimistic locking, and reuse detection
- [x] `logout`, `logout-all`, `change-password`, and temporary login lockout
- [x] Multi-tenant organizations, database-backed RBAC (`OWNER`, `ADMIN`, `MEMBER`), and tenant isolation

### Planned Platform Modules
- [ ] Email verification and password-reset token flows
- [ ] AWS account onboarding via IAM Role assumption (`sts:AssumeRole`) and External ID
- [ ] Automated AWS resource discovery and infrastructure resource graph
- [ ] CloudWatch metrics and log aggregation
- [ ] Visual infrastructure design editor and Terraform/OpenTofu plan generation
- [ ] Approval-gated infrastructure execution via isolated RabbitMQ workers
- [ ] AI-assisted incident diagnosis and cost intelligence
- [ ] Multi-cloud provider support

---

## Testing

The backend currently has **63 passing unit and `MockMvc` tests across 10 test classes**, covering:
- `JwtPropertiesTest` (8 tests): secret strength, Base64, entropy, placeholder rejection, expiries
- `JwtServiceTest` (10 tests): claims, expiration, signature, `iss`/`aud`/`token_type`, `kid` rotation
- `JwtAuthenticationFilterTest` (5 tests): valid JWT, invalid JWT, non-swallowed DB exceptions, disabled user, stale JWT after password change
- `SecurityErrorHandlingTest` (2 tests): `401` and `403` JSON responses
- `RefreshTokenServiceImplTest` (10 tests): SHA-256 storage, family rotation, reuse detection, logout non-interference, expiry handling, concurrency
- `AuthServiceImplTest` (9 tests): refresh, logout, `logout-all`, password change, lockout & auto-unlock
- `AuthControllerTest` (5 tests): `/logout`, `/logout-all`, `/change-password`
- `OrganizationAuthorizationServiceImplTest` (3 tests): membership lookup, cross-tenant `403`, role hierarchy
- `OrganizationServiceImplTest` (7 tests): `OWNER` assignment, scoped listing, switching, privilege-escalation & last-owner guards
- `OrganizationControllerTest` (4 tests): organization scoping, cross-tenant `403`, switching, unauthenticated `401`

Run the security and RBAC test suite:

```powershell
.\backend\mvnw.cmd test -Dtest="OrganizationAuthorizationServiceImplTest,OrganizationServiceImplTest,OrganizationControllerTest,JwtPropertiesTest,JwtServiceTest,JwtAuthenticationFilterTest,SecurityErrorHandlingTest,RefreshTokenServiceImplTest,AuthServiceImplTest,AuthControllerTest" -f backend/pom.xml
```

> **Test Scope Note:** These 63 tests verify unit and `MockMvc` controller behavior using mocks. Full Spring context tests against a live PostgreSQL instance (`InfraxenApiApplicationTests`) require PostgreSQL running on port `5433` with `JWT_SECRET` set. Passing unit tests demonstrate behavioral correctness of the implemented security controls, not a full production penetration audit.

---

## Contributing

InfraXen is currently in active foundational development. Once the core AWS onboarding and worker modules are stabilized, contribution guidelines (branching strategy, code style, and PR checks) will be added. In the meantime, feel free to open an issue to discuss bugs or architectural suggestions.

---

## License

No `LICENSE` file is currently present in this repository. All rights are reserved by the author until an explicit open-source license is added.

---

## Author

**Tanishq Maheshwari**  
GitHub: [https://github.com/tanishqmaheshwari07](https://github.com/tanishqmaheshwari07)
