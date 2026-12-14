# InfraXen

**AI-powered Unified DevOps and Cloud Engineering Platform**

InfraXen is an AWS-first, multi-tenant cloud engineering platform providing unified cloud inventory visibility, infrastructure relationship topology, deterministic risk analysis, and historical health tracking behind a single organization-scoped control plane.

> **Current Status (Phase 3.3 Complete):** InfraXen implements full authentication & RBAC, AWS read-only `AssumeRole` discovery over RabbitMQ, PostgreSQL resource inventory and relationship graphs, 10 deterministic finding rules, dynamic risk scoring, a React + React Flow console, and historical health trend snapshots (`V14`). AI-assisted remediation planning and controlled infrastructure execution are planned for future phases and are not yet implemented.

---

## 1. Problem & Vision

Cloud engineering teams routinely split investigations across AWS consoles, CLI scripts, inventory spreadsheets, and security tools with inconsistent tenant isolation. InfraXen consolidates cloud visibility into a single platform:

- **Today (Implemented through Phase 3.3):** Read-only multi-tenant AWS discovery, lifecycle-tracked inventory (`ACTIVE` / `STALE` / `DELETED`), infrastructure relationship graphs, deterministic cross-resource risk detection, explainable risk scoring, risk-aware topology visualization, and sync-checkpoint health trends.
- **Long-Term Vision (Planned):** Safe remediation intelligence, approval-gated infrastructure action planning, controlled execution workers, an AI DevOps copilot, and broader multi-cloud support.

---

## 2. Key Features

### Implemented (Verified in Codebase)
- **Organization-Based Auth & RBAC:** Registration, BCrypt (strength 12) password hashing, stateless JWT (`HS256`, `kid` rotation), SHA-256 hashed refresh-token rotation with family reuse detection, brute-force login lockout, and database-backed organization roles (`OWNER`, `ADMIN`, `MEMBER`).
- **AWS Read-Only Connection & Discovery:** Customer-role onboarding via AWS STS `AssumeRole` with `ExternalId`, connection verification, and read-only resource discovery across `EC2_INSTANCE`, `VPC`, `EBS_VOLUME`, `SUBNET`, `SECURITY_GROUP`, `NETWORK_INTERFACE`, `ROUTE_TABLE`, `INTERNET_GATEWAY`, `NAT_GATEWAY`, and `S3_BUCKET`.
- **Asynchronous Discovery via RabbitMQ:** Non-blocking job dispatch (`QUEUED` -> `IN_PROGRESS` -> `SUCCESS` / `FAILED`), `syncRunId` ownership protection, retry/DLQ handling, stale-lock recovery (15 minutes), and full sync history.
- **Cloud Resource Inventory & Inspector:** Server-side paginated, sorted, and filtered inventory (`/app/resources`) with lifecycle tracking (`ACTIVE`, `STALE`, `DELETED`) and a unified Resource Inspector displaying metadata, relationships, and resource-level risk intelligence.
- **Infrastructure Relationship Graph & Validation:** Automatic relationship reconciliation (`RUNS_IN_VPC`, `LOCATED_IN_SUBNET`, `USES_SECURITY_GROUP`, `BELONGS_TO_VPC`, `ATTACHED_TO_INSTANCE`, `ATTACHED_VOLUME`, `ROUTES_TO_GATEWAY`, `ROUTES_TO_NAT_GATEWAY`, `ATTACHED_TO_VPC`) plus read-only graph integrity validation (`/app/validation`).
- **Deterministic Findings & Cross-Resource Risk Detection:** 10 modular rules (`UnattachedEbsVolumeRule`, `MissingVpcRelationshipRule`, `MissingSubnetRelationshipRule`, `UnattachedNetworkInterfaceRule`, `StaleInventoryRule`, `Ec2PublicExposurePathRule`, `Ec2PublicIpWithoutIgwPathRule`, `SecurityGroupUnrestrictedIngressRule`, `UnusedNatGatewayRule`, `UnencryptedAttachedEbsRule`) using a shared `NetworkPathAnalyzer`.
- **Explainable Risk Scoring:** Dynamic `0–100` scoring (`LOW`, `MODERATE`, `HIGH`, `CRITICAL`) via `RiskScoringPolicy` weighting severity (`CRITICAL=70`, `HIGH=35`, `MEDIUM=15`, `LOW=5`, `INFO=1`), status (`OPEN=1.0`, `ACKNOWLEDGED=0.5`, `RESOLVED=0.0`), per-resource dampening (`0.35x` secondary findings), and `LOW+INFO` capping (`30.0`).
- **Infrastructure Health Overview & Trends:** Unified health summary (`/api/v1/organizations/{orgId}/health`) and append-only sync-checkpoint trends (`/api/v1/organizations/{orgId}/health/trends`) backed by Flyway `V14` (`cloud_health_snapshots`) with `7d`, `30d`, `90d`, and `all` windows.
- **Risk-Aware Topology & Finding Navigation:** Interactive React Flow topology (`/app/topology`) with node severity badges, severity filtering, partial-findings indicators, and deep-linked navigation between Insights (`/app/insights`), Finding Detail Drawer, Resource Inspector, and Topology.

### Planned (Not Yet Implemented)
- Automated remediation intelligence and safe action planning
- Controlled infrastructure action execution engine
- AI DevOps copilot and root-cause chat assistant
- Multi-cloud provider support beyond AWS

---

## 3. Architecture

```mermaid
flowchart LR
    User["Browser User"] -->|"HTTP / Vite Proxy (/api -> :8080)"| FE["React 19 + Vite Frontend (:5173)"]
    FE -->|"REST + Bearer JWT"| Sec["Spring Security + JwtAuthenticationFilter"]

    subgraph Backend["Spring Boot 4.1.2 API (:8080)"]
        Sec --> Auth["Auth & Organization RBAC"]
        Sec --> Conn["Cloud Connections & Inventory APIs"]
        Sec --> Insights["Findings, Risk Scoring & Health APIs"]
        AsyncSvc["AsyncCloudDiscoveryService"] -->|"Publish Job"| RMQ[("RabbitMQ 4 (:5672)")]
        RMQ -->|"Consume"| Worker["CloudDiscoveryWorker"]
        Worker --> Discovery["ResourceDiscoveryServiceImpl"]
        Discovery --> Adapters["AWS SDK v2 Read-Only Adapters (STS / EC2 / S3)"]
        Discovery --> Persist["CloudSyncPersistenceService + RelationshipReconciler"]
        Persist --> FindingsSync["CloudFindingsSyncService + DeterministicFindingsEngine"]
        FindingsSync --> Snapshots["CloudHealthSnapshotService"]
    end

    Auth --> PG[("PostgreSQL 16 (:5433) + Flyway V1-V14")]
    Conn --> PG
    Insights --> PG
    Persist --> PG
    FindingsSync --> PG
    Snapshots --> PG
```

---

## 4. Technology Stack

| Layer | Technologies |
| :--- | :--- |
| **Backend** | Java 21, Spring Boot `4.1.2`, Spring Security (Stateless JWT), Spring Data JPA, Spring AMQP |
| **Database & Messaging** | PostgreSQL 16, Flyway (`V1`–`V14`), RabbitMQ 4 (`4-management`) |
| **Cloud & Auth Libraries** | AWS SDK for Java v2 (`2.57.13` — `sts`, `ec2`, `s3`), JJWT (`0.12.6`), BCrypt (strength 12) |
| **Frontend** | React `19.3.1`, TypeScript `~7.0.2`, Vite `8.3.6`, Tailwind CSS `4.3.5`, React Router `7.18.7`, TanStack Query `5.108.7`, Zustand `5.1.0`, Axios `1.22.0`, React Flow (`@xyflow/react` `13.1.0`), Three.js `0.187.0`, Framer Motion `15.0.2`, Lucide React `1.89.0` |
| **Testing & Tooling** | JUnit 5, Spring MockMvc, Vitest `5.1.2`, Testing Library, Playwright `1.66.0`, Maven Wrapper, Docker Compose |

---

## 5. Security

- **JWT Authentication & Validation:** `JwtService` and `JwtProperties` enforce `>= 256`-bit Base64 secrets on startup and validate signature, `exp`, `iat`, `iss`, `aud`, UUID `sub`, `email`, `kid` rotation, and `token_type = "access"`. `JwtAuthenticationFilter` rejects tokens issued prior to `users.password_changed_at`.
- **Refresh Token Rotation & Replay Detection:** 256-bit `SecureRandom` refresh tokens are stored only as SHA-256 hex digests (`refresh_tokens`). Concurrent refreshes serialize via `PESSIMISTIC_WRITE`; replaying a rotated token revokes the entire `family_id` (`REUSE_DETECTED`).
- **Brute-Force Lockout:** Failed logins increment row-locked counters and trigger a temporary `900`-second lockout (`429 Too Many Requests`) after `5` failed attempts.
- **Organization Isolation & RBAC:** Every organization-scoped endpoint validates live `organization_memberships` (`OWNER`, `ADMIN`, `MEMBER`) via `OrganizationAuthorizationService`. Cross-tenant organization requests return `403`, and cross-organization cloud connections return `404`.
- **AWS Read-Only Model & Credential Hygiene:** AWS access uses temporary STS `AssumeRole` credentials scoped by `ExternalId`. Credentials, JWT secrets, and environment values are never returned in API responses or security logs (`SECURITY_EVENT=...`).

*Note: Unit, MockMvc, and E2E tests verify implemented controls behaviorally; no formal third-party penetration test or security certification is claimed.*

---

## 6. Project Structure

```text
InfraXen/
├── backend/
│   ├── src/main/java/com/infraxen/
│   │   ├── cloud/
│   │   │   ├── config/          # AWS STS & RabbitMQ queue/retry/DLQ configuration
│   │   │   ├── controller/      # CloudConnection, Inventory, Resource, Findings, Risk, Health controllers
│   │   │   ├── dto/             # Request/response records (no raw JPA entities exposed)
│   │   │   ├── entity/          # CloudConnection, CloudResource, CloudResourceRelationship, CloudFinding, CloudHealthSnapshot, CloudSyncHistory
│   │   │   ├── findings/        # DeterministicFindingsEngine, CloudFindingsSyncService, Reconciler, 10 rules + NetworkPathAnalyzer
│   │   │   ├── messaging/       # CloudDiscoveryWorker & CloudDiscoveryMessageRecoverer
│   │   │   ├── repository/      # Tenant-scoped Spring Data JPA repositories
│   │   │   ├── risk/            # RiskScoringPolicy & RiskLevel
│   │   │   └── service/         # Discovery, inventory, graph validation, findings, risk, health & snapshot services
│   │   ├── common/exception/    # GlobalExceptionHandler & structured error responses
│   │   ├── config/              # SecurityConfig, CORS, JwtProperties, PasswordConfig
│   │   ├── organization/        # Multi-tenant Organization & DB-backed RBAC
│   │   └── user/                # User, Auth, RefreshToken, JwtService, JwtAuthenticationFilter
│   ├── src/main/resources/
│   │   ├── db/migration/        # Flyway SQL migrations (V1 through V14)
│   │   └── application.yml      # Datasource, Flyway, RabbitMQ, JWT, CORS configuration
│   └── src/test/java/           # Unit, MockMvc, and @SpringBootTest integration tests
├── frontend/
│   ├── e2e/                     # Playwright E2E suites (insights, regression, infraxen AWS QA)
│   ├── src/
│   │   ├── app/router.tsx       # Lazy-loaded routes (/, /login, /register, /app/*)
│   │   ├── components/          # UI primitives, ResourceInspectorPane, Insights, Risk, Trends, Topology nodes
│   │   ├── hooks/               # TanStack Query hooks (useFindings, useRiskScore, useHealthOverview, etc.)
│   │   ├── layouts/AppShell.tsx # Console shell, navigation rail, org switcher
│   │   ├── pages/               # Landing, Auth, Overview, Connections, Inventory, Topology, Validation, Insights, Sync History, Settings
│   │   ├── services/            # Typed Axios API service modules
│   │   ├── stores/              # Zustand auth & UI state stores
│   │   └── test/                # Vitest component & integration tests
│   └── vite.config.ts           # Port 5173, /api -> :8080 proxy, optional VITE_ALLOWED_HOSTS
├── scripts/demo/                # Reusable Cloudflare Quick Tunnel PowerShell scripts & guide
├── docker-compose.yml           # PostgreSQL 16 (:5433) + RabbitMQ 4 (:5672 / :15672)
├── .env.example                 # Environment variable template (no real secrets)
└── README.md
```

---

## 7. Local Development Setup (Windows 11)

### Prerequisites
- **Java 21** (JDK 21), **Node.js**, **Docker Desktop**, and **Git**

### 1. Configure `.env`
Copy `.env.example` to `.env` and set a strong Base64-encoded `JWT_SECRET` (at least 256 bits):
```powershell
Copy-Item .env.example .env
```
Generate a 512-bit Base64 `JWT_SECRET` in PowerShell:
```powershell
$bytes = New-Object byte[] 64
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```
*(Never commit `.env`; `.gitignore` excludes `.env` and `.env.*`.)*

### 2. Start Docker Infrastructure
```powershell
docker compose up -d
docker compose ps
```

### 3. Start Backend (`:8080`)
Load `.env` into the current PowerShell process and start Spring Boot with `-Duser.timezone=UTC` (prevents PostgreSQL 16 rejecting Windows' `Asia/Calcutta` timezone alias):
```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#=]+?)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1].Trim(), $matches[2].Trim(), 'Process')
    }
}
.\backend\mvnw.cmd spring-boot:run -f backend/pom.xml "-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"
```
Verify backend health:
```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

### 4. Start Frontend (`:5173`)
```powershell
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173` in your browser. Vite proxies `/api` requests to `http://localhost:8080`.

---

## 8. AWS Setup

InfraXen discovers AWS infrastructure strictly read-only using **STS `AssumeRole` + `ExternalId`**:
1. Create an IAM Role in your target AWS account (e.g., `InfraXenReadOnlyRole`) trusting the AWS caller identity configured in your local environment (via the AWS SDK `DefaultCredentialsProvider`) with a `sts:ExternalId` condition matching the `externalId` generated when creating a connection in InfraXen.
2. Attach read-only EC2/VPC/EBS/S3 describe/list permissions (`ec2:Describe*`, `s3:ListAllMyBuckets`, `s3:GetBucketLocation`, etc. — no write/delete permissions).
3. Ensure the local backend process has AWS credentials available via the standard AWS SDK default credential provider chain (e.g., `~/.aws/credentials` or AWS CLI profile).
4. In InfraXen (`/app/connections`), add the connection with Role ARN, AWS region (e.g., `ap-south-1`), and display name, click **Verify** (`POST .../verify`), then click **Discover** (`POST .../discover`) to trigger asynchronous discovery and inspect progress in `/app/sync-history`.

---

## 9. API Overview

All `/api/v1/organizations/**` endpoints require `Authorization: Bearer <accessToken>` and active organization membership (`MEMBER` for reads; `ADMIN` / `OWNER` for connection management and finding status mutations).

| Area | Representative Endpoints |
| :--- | :--- |
| **Health** | `GET /actuator/health` (Public) |
| **Auth** | `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, `POST /api/v1/auth/logout-all`, `POST /api/v1/auth/change-password` |
| **Organizations** | `POST /api/v1/organizations`, `GET /api/v1/organizations`, `GET /api/v1/organizations/{orgId}`, `POST /api/v1/organizations/{orgId}/switch`, `GET/POST/PATCH/DELETE .../members` |
| **Cloud Connections** | `GET/POST /api/v1/organizations/{orgId}/cloud-connections`, `POST .../verify`, `POST .../discover`, `GET .../sync-status`, `GET .../sync-history`, `GET .../sync-history/{syncRunId}` |
| **Inventory & Topology** | `GET /api/v1/organizations/{orgId}/resources`, `GET .../resources/{resourceId}`, `GET .../resources/graph`, `GET .../resources/graph/validate`, `GET .../resources/relationships` |
| **Findings** | `GET /api/v1/organizations/{orgId}/findings`, `GET .../findings/summary`, `GET .../findings/{findingId}`, `PATCH .../findings/{findingId}/status` |
| **Risk & Health** | `GET /api/v1/organizations/{orgId}/risk-score`, `GET /api/v1/organizations/{orgId}/health`, `GET /api/v1/organizations/{orgId}/health/trends` |

---

## 10. Database & Async Workflow

- **Flyway Migrations (`V1`–`V14`):** `V1`–`V6` establish organizations, users, refresh token families, lockout, and `password_changed_at`; `V7`–`V11` add cloud connections, resource inventory, sync tracking, sync history, and `QUEUED` status; `V12` adds `cloud_resource_relationships`; `V13` adds `cloud_findings`; `V14` adds `cloud_health_snapshots` with `UNIQUE (sync_run_id)`.
- **Async Discovery Lifecycle:** `AsyncCloudDiscoveryService` creates a `QUEUED` `CloudSyncHistory` record and publishes a message to RabbitMQ. `CloudDiscoveryWorker` claims the job (`IN_PROGRESS`), invokes `ResourceDiscoveryServiceImpl` (AWS SDK v2), and calls `CloudSyncPersistenceService` to upsert resources, mark missing resources `STALE`/`DELETED`, and reconcile relationships.
- **Findings & Health Snapshots:** Only after a `SUCCESS` sync commits, `CloudFindingsSyncService` runs `DeterministicFindingsEngine` and `CloudFindingsReconciler` (preserving `firstDetectedAt` and `ACKNOWLEDGED` status for recurring findings, and marking resolved findings `RESOLVED`). `CloudHealthSnapshotService` then records an append-only `cloud_health_snapshots` checkpoint keyed by `sync_run_id` (duplicate checkpoints are prevented by service checks and the `uk_chs_sync_run` unique constraint). Failed or in-progress syncs never produce health trend checkpoints.

---

## 11. Testing

Latest verified results (Phase 3.3 Live Environment Verification):

| Suite | Result | Notes |
| :--- | :--- | :--- |
| **Backend Maven (`mvnw test`)** | **264 / 264 passed** | Includes unit, MockMvc, `InfraxenApiApplicationTests`, and `AsyncCloudDiscoveryIntegrationTest` against live PostgreSQL + RabbitMQ |
| **Frontend Vitest** | **76 / 76 passed** | 18/18 test files passing (`--maxWorkers=2`) |
| **TypeScript (`tsc --noEmit`)** | **0 errors** | Clean compilation |
| **Production Build (`vite build`)** | **Passed** | 2,867 modules transformed |
| **Playwright Non-AWS E2E** | **12 / 12 passed** | `e2e/insights.qa.spec.ts` (6) + `e2e/regression.qa.spec.ts` (6) against live stack |
| **Playwright Live AWS E2E** | **Not run** | `e2e/infraxen.qa.spec.ts` requires live AWS `AssumeRole` credentials (`AWS Mumbai Lab`) |

---

## 12. Roadmap

- **Completed (Phases 1 – 3.3):** Multi-tenant auth & RBAC, AWS read-only discovery, RabbitMQ async workers, resource relationship graph & validation, deterministic findings & cross-resource risk detection (P1–P5), explainable risk scoring, Infrastructure Health Overview, Risk-Aware Topology, Resource Risk Intelligence, Finding-to-Topology navigation, and Health Trends (`V14`).
- **Planned (Future Phases):**
  - Remediation intelligence & guided fix recommendations
  - Safe action planning with impact/blast-radius analysis
  - Controlled infrastructure action execution engine
  - AI DevOps copilot
  - Broader multi-cloud provider support

---

## 13. Demo (Cloudflare Quick Tunnel)

An isolated demo workflow lives in [`scripts/demo/`](scripts/demo/README.md) for temporarily sharing `http://localhost:5173` (which proxies `/api` to `http://localhost:8080`) without exposing PostgreSQL or RabbitMQ:

```powershell
# 1. Start Vite with demo allowedHosts enabled
cd frontend
$env:VITE_ALLOWED_HOSTS = ".trycloudflare.com"
npm run dev

# 2. Start the Quick Tunnel from repo root
cd ..
.\scripts\demo\start-demo-tunnel.ps1

# 3. Stop only the tunnel when finished
.\scripts\demo\stop-demo-tunnel.ps1
```

> **Demo Notes:** `trycloudflare.com` URLs are **ephemeral**, change on restart, and are subject to Cloudflare rate limits (`HTTP 429`). Anyone with the public URL can reach the UI and `/api` proxy—use demo accounts only and never use production AWS credentials. If browser requests from the tunnel origin hit CORS `403`, restart the backend with `$env:CORS_ALLOWED_ORIGINS = "http://localhost:5173,https://<your-tunnel>.trycloudflare.com"`.

---

## 14. License & Contributing

- **License:** No `LICENSE` file is currently present in this repository. All rights are reserved by the author until an explicit license is specified.
- **Contributing:** InfraXen is currently a solo-developed platform in active development. Issues and architectural feedback are welcome.

---

## Author

**Tanishq Maheshwari**  
GitHub: [https://github.com/tanishqmaheshwari07](https://github.com/tanishqmaheshwari07)
