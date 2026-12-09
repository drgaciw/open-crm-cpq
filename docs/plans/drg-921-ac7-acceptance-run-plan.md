# DRG-921 / DRG-761 Sprint 1 — AC-7 Read-Only Acceptance Run Plan

**Target SHA:** `b19dd23e` (origin/main, `test(cam): DRG-927 S1 asset outbox contract and S2 replay-under-hold ITs (#1100)`)
**Worktree:** `/home/nimo/open-crm-cpq-drg921-ac7` (detached HEAD, isolated)
**Rubric:** Jev 85/100 — stack/fixture/scripts 30, SHA/count artifact 40, 403 UX 20, retain partial 10
**Scope:** Read-only GET requests against an isolated CAM instance in JWT mode. No writes, no Kafka consumption, no shared services.

---

## 1. Isolated Stack (port allocation approved by user)

| Component | Container / Process | Port | Notes |
|---|---|---|---|
| Synthetic JWT issuer | Node.js (loopback) | **28999** | RSA-signed tokens, JWKS at `/jwks` |
| PostgreSQL | `drg921-postgres` | **25432** | DB `opencrm_drg921`, schema `contract` |
| CAM service | java -jar (loopback) | **28087** | Built from worktree SHA |
| Redis | `drg921-redis` | **26379** | Gateway rate limiter only |
| Gateway | java -jar (loopback) | **28080** | Bearer lane only, no browser login |
| Angular dev server | nx serve (loopback) | **24200** | Proxy `/api` → gateway 28080 |
| Kafka | — | — | **Not started.** `ERP_SYNC_ENABLED=false`, no bootstrap |

### Docker Compose (isolated project)

```yaml
# docker-compose.drg921.yml — own project name, own volumes, own network
services:
  postgres:
    image: postgres:18-alpine
    container_name: drg921-postgres
    environment:
      POSTGRES_USER: drg921
      POSTGRES_PASSWORD: drg921local
      POSTGRES_DB: opencrm_drg921
    ports:
      - "127.0.0.1:25432:5432"
    volumes:
      - drg921_pgdata:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U drg921"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921]

  redis:
    image: redis:8-alpine
    container_name: drg921-redis
    ports:
      - "127.0.0.1:26379:6379"
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921]

volumes:
  drg921_pgdata:

networks:
  drg921:
    name: drg921-network
```

### Gateway service launch

```bash
# Build gateway jar from exact worktree SHA
cd /home/nimo/open-crm-cpq-drg921-ac7/backend
./mvnw -pl services/gateway-service \
  -am -DskipTests package -q

# Record gateway jar SHA for artifact (C3: path relative to backend/)
sha256sum services/gateway-service/target/*.jar

# Launch gateway: bearer lane only, no browser login, synthetic issuer
# C1: NO --spring.profiles.active flag — gateway runs on default profile.
#     SPRING_PROFILES_ACTIVE stripped from env (see Section 2 stripping list).
#     After startup, the script greps the first 200 log lines for
#     "opencrm.security.mode=dev" or "permits every request without authentication".
#     If EITHER appears → ABORT immediately (gateway must be in JWT mode).
# GatewayJwtDecoderConfiguration uses jwkSetUri → validates synthetic tokens
# IdentityRelayFilter strips inbound Authorization, forwards validated token to CAM
# No opencrm.gateway.login.client-id → no Entra/PKCE login (bearer lane only)
# B1 fix: override ALL 11 route URIs — only CAM is live; ten others point at a dead
# loopback port (127.0.0.1:19999) so the gateway never routes to shared services.
# Verified: gateway application.yml defines 11 distinct URI env vars (CRM, pricing,
# pricebook, product, quote, approval, document, CAM, configuration, AI, communication).
# 1 live (CAM → 28087) + 10 dead (→ 19999) = 11 total. No default falls through.
# B3 fix: --server.address=127.0.0.1 binds gateway to loopback only.
java -jar services/gateway-service/target/*.jar \
  --server.port=28080 \
  --server.address=127.0.0.1 \
  --spring.data.redis.host=127.0.0.1 \
  --spring.data.redis.port=26379 \
  --opencrm.security.mode=jwt \
  --opencrm.security.jwt.issuer-uri=http://127.0.0.1:28999/drg921-tenant/v2.0 \
  --opencrm.security.jwt.jwk-set-uri=http://127.0.0.1:28999/jwks \
  --opencrm.security.jwt.audiences=api://opencrm-api \
  --CONTRACT_ASSET_MANAGEMENT_URI=http://127.0.0.1:28087 \
  --CRM_SERVICE_URI=http://127.0.0.1:19999 \
  --PRICING_SERVICE_URI=http://127.0.0.1:19999 \
  --PRICEBOOK_SERVICE_URI=http://127.0.0.1:19999 \
  --PRODUCT_SERVICE_URI=http://127.0.0.1:19999 \
  --QUOTE_SERVICE_URI=http://127.0.0.1:19999 \
  --CONFIGURATION_ENGINE_URI=http://127.0.0.1:19999 \
  --APPROVAL_ROUTING_URI=http://127.0.0.1:19999 \
  --DOCUMENT_GENERATION_URI=http://127.0.0.1:19999 \
  --AI_SERVICE_URI=http://127.0.0.1:19999 \
  --COMMUNICATION_SERVICE_URI=http://127.0.0.1:19999 \
  --FRONTEND_URL=http://127.0.0.1:24200 \
  --CORS_ALLOWED_ORIGINS=http://127.0.0.1:24200,http://localhost:24200
```

### Angular dev server launch

```bash
# Custom proxy config for isolated stack (gateway on 28080)
mkdir -p .acceptance-artifacts/drg921
cat > .acceptance-artifacts/drg921/proxy.conf.json << 'PROXY'
{
  "/api": {
    "target": "http://127.0.0.1:28080",
    "secure": false,
    "changeOrigin": true,
    "logLevel": "debug"
  }
}
PROXY

cd /home/nimo/open-crm-cpq-drg921-ac7
npx nx serve crm --port=24200 --proxy-config=.acceptance-artifacts/drg921/proxy.conf.json
```

### CAM service launch

```bash
# Build jar from exact worktree SHA (not reusing any existing jar)
cd /home/nimo/open-crm-cpq-drg921-ac7/backend
./mvnw -pl services/contract-asset-management \
  -am -DskipTests package -q

# Record CAM jar SHA for artifact (C3: path relative to backend/)
sha256sum services/contract-asset-management/target/*.jar

# Launch with JWT mode against isolated infra
# B2 fix: Kafka pointed at dead loopback 29092 (nothing listening) AND listener
# auto-startup disabled, so QuoteAcceptedEventConsumer never joins a group.
# If the CAM log shows "group join" or "consumer" on startup, STOP the run.
# B3 fix: --server.address=127.0.0.1 binds CAM to loopback only.
java -jar services/contract-asset-management/target/*.jar \
  --server.port=28087 \
  --server.address=127.0.0.1 \
  --spring.profiles.active=test \
  --spring.datasource.url=jdbc:postgresql://127.0.0.1:25432/opencrm_drg921?currentSchema=contract \
  --spring.datasource.username=drg921 \
  --spring.datasource.password=drg921local \
  --spring.jpa.hibernate.ddl-auto=validate \
  --spring.flyway.enabled=true \
  --spring.flyway.default-schema=contract \
  --spring.flyway.schemas=contract \
  --spring.kafka.bootstrap-servers=127.0.0.1:29092 \
  --spring.kafka.listener.auto-startup=false \
  --opencrm.security.mode=jwt \
  --opencrm.security.jwt.issuer-uri=http://127.0.0.1:28999/drg921-tenant/v2.0 \
  --opencrm.security.jwt.jwk-set-uri=http://127.0.0.1:28999/jwks \
  --opencrm.security.jwt.audiences=api://opencrm-api \
  --opencrm.erp-sync.enabled=false
```

---

## 2. Synthetic JWT Issuer (port 28999)

Reuses the pattern from `scripts/verification/ramp-lifecycle-acceptance.mjs`:
- RSA-2048 key pair generated at startup via `node:crypto`
- JWKS served at `GET /jwks` -> `{ keys: [{ ...publicKey, kid, use: "sig", alg: "RS256" }] }`
- Issuer claim: `http://127.0.0.1:28999/drg921-tenant/v2.0`
- Credential and env stripping (C1+C3 fix — by pattern, applied to every child process env):
  ```
  # Patterns stripped before any child process starts (gateway, CAM, issuer, nx serve):
  delete AZURE_*                              # federated identity, client creds
  delete OPENCRM_SECURITY_CLIENT_FEDERATED*   # workload identity token file/client
  delete OPENCRM_GATEWAY_LOGIN_*              # Entra BFF client id/secret/redirect
  delete OPENCRM_ENV                          # production marker
  delete JEV_*                                # Jev API credentials (C3: by pattern)
  delete SPRING_PROFILES_ACTIVE               # C1: prevent inherited profile leak
  delete *_URI                                # C1: prevent inherited service URIs
  delete KAFKA_BOOTSTRAP_SERVERS              # C1: prevent inherited Kafka broker
  delete DB_*                                 # C1: prevent inherited DB connection
  delete REDIS_*                              # C1: prevent inherited Redis connection
  delete SPRING_DATA_REDIS_*                  # C1: prevent inherited Spring Redis
  delete SPRING_DATASOURCE_*                  # C1: prevent inherited Spring datasource
  ```
  After stripping, each child gets ONLY the explicit flags shown in its launch command.
  
- Gateway profile guard (C1): The gateway launches with **no** `--spring.profiles.active` flag
  (default profile). The script checks the gateway startup log for
  `opencrm.security.mode=dev` or `permits every request without authentication`.
  If either appears, the run is ABORTED immediately — the gateway must run in JWT mode.

### Fixture Users (6 callers)

| ID | sub | scp | roles (Entra) | tid | Expected Authority |
|---|---|---|---|---|---|
| **authorized-reader** | `reader-01` | `access_as_user` | `["InstalledBase.Read"]` | `11111111-1111-4111-8111-111111111111` | `ROLE_INSTALLED_BASE_READ` + `SCOPE_access_as_user` |
| **no-role-seller** | `seller-01` | `access_as_user` | `["CPQ.User"]` | `11111111-1111-4111-8111-111111111111` | `ROLE_CPQ_USER` only — no InstalledBase.Read |
| **no-scp** | `noscp-01` | *(omitted)* | `["InstalledBase.Read"]` | `11111111-1111-4111-8111-111111111111` | Has role but require() rejects missing scp |
| **bad-tid** | `badtid-01` | `access_as_user` | `["InstalledBase.Read"]` | `not-a-uuid` | Passes require(), scope.open()=false |
| **second-tenant** | `tenant2-01` | `access_as_user` | `["InstalledBase.Read"]` | `22222222-2222-4222-8222-222222222222` | Authorized, but no data under this tid |
| **anonymous** | *(no token)* | — | — | — | Spring Security rejects: 401 |

All tokens carry `aud: "api://opencrm-api"`, `iss: "http://127.0.0.1:28999/drg921-tenant/v2.0"`, valid `iat`/`nbf`/`exp`.

---

## 3. SQL Seed Fixtures (after Flyway, no writer flag)

Seeded via `psql` on port 25432 after CAM Flyway completes. INSERT only — no updates to migration tables.

Seed data requirements:
- **Subscription** in schema `contract` with `tenant_id = '11111111-1111-4111-8111-111111111111'`
- **Asset** records: 1 ACTIVE, 1 TERMINATED, linked to the subscription above
- **Asset history entries** (via `asset_history` table): CREATED events for both, TERMINATED event for one
- Fixture descriptor JSON written to `.acceptance-artifacts/drg921/fixture.json` with `accountId`, `activeAssetId`, `terminatedAssetId`, `asOf`, `effectiveEnd`, `periodStart`, `terminatedOn`, `terminatedQuantity`

The exact SQL is determined at build time by reading the Flyway-created schema; it will be verified against the table DDL before execution.

---

## 4. Test Matrix — 7 Endpoints x 6 Callers = 42 Cases

### Endpoints (all GET, read-only)

| # | Method | Path | Gate |
|---|---|---|---|
| E1 | GET | `/api/v1/assets?accountId={a}` | `AssetQueryService.list()` -> `InstalledBaseReadScope.current()` |
| E2 | GET | `/api/v1/assets/{id}` | `AssetQueryService.get()` -> `InstalledBaseReadScope.current()` |
| E3 | GET | `/api/v1/assets/{assetId}/history` | `AssetHistoryProjection.history()` -> `InstalledBaseReadScope.current()` |
| E4 | GET | `/api/v1/assets/{assetId}/supersede-chain` | `AssetHistoryProjection.chain()` -> `InstalledBaseReadScope.current()` |
| E5 | GET | `/api/v1/assets?accountId={a}&asOf={d}` | `AssetHistoryProjection.installedBase()` -> `InstalledBaseReadScope.current()` |
| E6 | GET | `/api/v1/assets/reports/upcoming-renewals?accountId={a}&windowStart={s}&windowEnd={e}` | `AssetReportService.upcomingRenewals()` -> `InstalledBaseReadScope.current()` |
| E7 | GET | `/api/v1/assets/reports/churn?accountId={a}&periodStart={s}&periodEnd={e}` | `AssetReportService.churn()` -> `InstalledBaseReadScope.current()` |

### Expected Outcomes

| Caller | E1 list | E2 get | E3 history | E4 chain | E5 asOf | E6 renewals | E7 churn |
|---|---|---|---|---|---|---|---|
| **authorized-reader** | 200+data | 200+asset | 200+entries | 200+chain | 200+base | 200+report | 200+report |
| **no-role-seller** | 403 | 403 | 403 | 403 | 403 | 403 | 403 |
| **no-scp** | 403 | 403 | 403 | 403 | 403 | 403 | 403 |
| **bad-tid** | 200+empty | 404 | 404 | 404 | 200+empty | 200+empty | 200+empty |
| **second-tenant** | 200+empty | 404 | 404 | 404 | 200+empty | 200+empty | 200+empty |
| **anonymous** | 401 | 401 | 401 | 401 | 401 | 401 | 401 |

**403 body:** `{ "success": false, "errorCode": "ACCESS_DENIED", "message": "Access denied." }` (GlobalExceptionHandler)
**401 body:** Spring Security default OAuth2 bearer error response

### Count Summary (B5 fix: history and chain are 404 for wrong-tenant callers)

- **Total test cases:** 42
- **Expected 200 (with data):** 7 (authorized-reader: all 7 endpoints)
- **Expected 200 (empty / isolation):** 8 (bad-tid: E1,E5,E6,E7; second-tenant: E1,E5,E6,E7)
- **Expected 403:** 14 (no-role-seller: 7 + no-scp: 7)
- **Expected 401:** 7 (anonymous: all 7 endpoints)
- **Expected 404:** 6 (bad-tid: E2,E3,E4; second-tenant: E2,E3,E4)

E3 history and E4 supersede-chain return 404 (not 200+empty) because
`AssetHistoryProjection.history()` and `.chain()` throw `ResourceNotFoundException`
when the asset lookup returns nothing for the caller's tenant.

---

## 5. 403 UX Evidence (rubric: 20pts)

### Backend

The 403 is produced by:
1. `InstalledBaseReadAccess.require()` -> throws `AccessDeniedException`
2. `GlobalExceptionHandler.handleAccessDenied()` -> HTTP 403 with `ACCESS_DENIED` error code

Verified in `GlobalExceptionHandler.java:70-73`:
```java
@ExceptionHandler(AccessDeniedException.class)
public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException ex) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body(ApiResponse.error("Access denied.", "ACCESS_DENIED", MDC.get(TRACE_ID_KEY)));
}
```

### Frontend

**Asset list page** (`frontend/libs/cpq/contracts/src/lib/asset-list/asset-list.component.ts`):
- `isAccessDenied(err)` -> state switches to `'denied'`
- UI renders: `<mat-icon>lock</mat-icon>` + **"Viewing assets requires the InstalledBase.Read role."** + "Your account does not have it. Ask an administrator to assign it."
- `role="status"` for a11y
- Distinct from empty state ("No assets yet" with `inventory_2` icon)

**Contract detail page** (`frontend/libs/cpq/contracts/src/lib/contract-detail/contract-detail.component.ts:58`):
- `role="status"` + **"Viewing assets requires the InstalledBase.Read role."**

**Tests confirming 403 UX:**
- `asset-list.component.spec.ts:63` — `expect(notice?.textContent).toContain('Viewing assets requires the InstalledBase.Read role.');`
- `contract-detail.component.spec.ts:86` — same assertion

**Evidence (source-verified):** The 403 state is visually and semantically distinct from the empty state. The lock icon, the specific role name in the message, and the `role="status"` attribute ensure the user sees and assistive tech announces a capability gap, not an empty list.

### Browser Tier Assertions (24200 → 28080 → 28087)

The browser tests use Playwright with synthetic bearer injection on `/api` requests. Entra/browser authorization-code/PKCE/session login is **untested** — the gateway runs in bearer-lane-only mode (no `opencrm.gateway.login.client-id`).

**Bearer injection:** Playwright `page.route('**/api/**', ...)` intercepts all API requests and adds `Authorization: Bearer <token>` header before they reach the gateway. The gateway validates the JWT signature against the synthetic JWKS, then `IdentityRelayFilter` strips the inbound header and forwards the validated token to CAM.

**B6 fix: all locators scoped to `cpq-asset-list` component; assertions require seeded row;
API response status recorded in evidence.**

**Test: no-role caller (no-role-seller token)**
1. Navigate to `http://127.0.0.1:24200/assets`
2. Playwright `page.route('**/api/v1/assets**', ...)` injects `no-role-seller` bearer and
   **records the response status** (expect 403) into evidence as `browserAssertions.deniedApiStatus`
3. Scope: `const component = page.locator('cpq-asset-list')`
4. Assert: `component.locator('[role="status"]')` is visible
5. Assert: `component.locator('[role="status"]')` contains text "InstalledBase.Read"
6. Assert: `component.locator('[role="alert"]').count()` === 0 (no error banner inside this component)
7. Assert: `component.locator('mat-icon:has-text("lock")')` is visible
8. Log any `[role="alert"]` elements **outside** the component separately in evidence as
   `browserAssertions.alertsOutsideComponent` (expected: absent services may cause gateway errors)

**Test: authorized caller (authorized-reader token)**
1. Navigate to `http://127.0.0.1:24200/assets`
2. Playwright injects `authorized-reader` bearer and **records the response status** (expect 200)
   into evidence as `browserAssertions.authorizedApiStatus`
3. Scope: `const component = page.locator('cpq-asset-list')`
4. Assert: `component.locator('table[aria-label="Assets"]')` is visible
5. Assert: `component.locator('table[aria-label="Assets"] tbody tr').count()` >= 1
   (the seed guarantees at least 1 ACTIVE asset for this tenant)
6. Assert: `component.locator('[role="status"]').count()` === 0 (no denied notice)
7. Assert: `component.locator('[role="alert"]').count()` === 0 (no error banner)
8. Assert: at least one row contains the seeded product ref or account ID from the fixture descriptor

**Fallback if browser tier is infeasible:**
If the gateway cannot start (dependency failure, build error, Redis connection issue) or the Angular dev server fails to build, the browser assertions are recorded as BLOCKED in the evidence artifact with the specific reason. The API-level 42-case matrix still runs directly against CAM and is correctly labeled as "API authorization verification, not AC-7 browser 403." The source-verified assertions from committed specs (asset-list.component.spec.ts:63, contract-detail.component.spec.ts:86) remain as supplementary evidence.

---

## 6. Hold-Safe Flow

This run is **read-only** and touches only isolated infrastructure:

| Concern | Mitigation |
|---|---|
| GET requests only | No POST/PUT/DELETE in test script; script assertion rejects non-GET |
| No outbox replay | `ERP_SYNC_ENABLED=false`, Kafka bootstrap pointed at dead 127.0.0.1:29092 |
| No shared broker consumption | `spring.kafka.listener.auto-startup=false` + dead bootstrap; abort if log shows group join |
| No shared database writes | Dedicated Postgres container on port 25432, DB `opencrm_drg921` |
| No Flyway on shared DB | CAM points only at isolated Postgres |
| Seed data in isolated DB only | SQL INSERT via psql to `127.0.0.1:25432` |
| No production marker | `OPENCRM_ENV` stripped from child env |
| Credential stripping | Full set stripped from every child process: `AZURE_*`, `OPENCRM_SECURITY_CLIENT_FEDERATED*`, `OPENCRM_GATEWAY_LOGIN_*`, `OPENCRM_ENV`, `JEV_*` |
| Gateway routes dead | All ten non-CAM route URIs (CRM, pricing, pricebook, product, quote, config, approval, doc, AI, comms) override to 127.0.0.1:19999 (nothing listening). 11 URI vars total: 1 live CAM + 10 dead |
| Gateway bearer-lane only | No `opencrm.gateway.login.client-id` — no Entra login, no session cookies, no PKCE |
| Gateway CORS loopback only | `CORS_ALLOWED_ORIGINS=http://127.0.0.1:24200,http://localhost:24200` |
| Redis isolated | Dedicated container `drg921-redis` on 26379, no persistence volume |
| Angular dev server read-only | Dev server serves compiled frontend; no writes to backend |
| Worktree isolation | Detached HEAD at `b19dd23e`; no changes to main checkout |
| Shared port collision check | Preflight + teardown check all 8 ports: 6 live (28999, 25432, 26379, 28080, 28087, 24200) + 2 dead sentinels (19999, 29092). Dead ports must never listen (C2) |

---

## 7. SHA / Count Artifact (rubric: 40pts)

### Artifact path

`.acceptance-artifacts/drg921/evidence-b19dd23e.json`

### Artifact schema

```json
{
  "runner": "drg921-ac7-cam-read",
  "sourceHead": "b19dd23ef789b2d02bd7d4156c8fe0ae6dd842ce",
  "sourceHeadVerifiedUtc": "<ISO timestamp of git fetch + rev-parse>",
  "jarSha256": "<sha256 of CAM jar>",
  "startedUtc": "<ISO timestamp>",
  "completedUtc": "<ISO timestamp>",
  "totalCases": 42,
  "passed": 0,
  "failed": 0,
  "blocked": 0,
  "entries": [
    {
      "id": "E1.authorized-reader",
      "endpoint": "GET /api/v1/assets?accountId={a}",
      "caller": "authorized-reader",
      "expected": 200,
      "actual": null,
      "status": "PENDING",
      "detail": ""
    }
  ],
  "fixtureJwksReads": 0,
  "label": "local",
  "gatewaySha256": "<sha256 of gateway jar>",
  "browserTier": "attempted|blocked",
  "browserAssertions": {
    "deniedApiStatus": null,
    "deniedCallerRoleStatus": null,
    "deniedCallerNoRoleAlert": null,
    "deniedCallerLockIcon": null,
    "authorizedApiStatus": null,
    "authorizedCallerTable": null,
    "authorizedCallerSeededRow": null,
    "alertsOutsideComponent": []
  },
  "knownGaps": [
    "Entra browser authorization-code/PKCE/session login (gateway runs bearer-lane only)",
    "Kafka event-driven asset creation path",
    "Actual customer notification",
    "CAM scheduled jobs (ramp, renewal, lifecycle due) run against isolated DB"
  ]
}
```

### Pre-run verification

Before starting the run:
1. `git fetch origin main` in the worktree
2. `git rev-parse origin/main` — must equal `b19dd23e`; if drifted, record both SHAs and proceed (the jar was built from `b19dd23e`)
3. Port availability (C2: includes dead-port sentinels):
   ```bash
   # All 8 ports must be unbound — 6 live + 2 dead sentinels (19999, 29092)
   ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087|24200'
   # Expected: no output. If 19999 or 29092 are bound, something unexpected is
   # listening where dead routes and Kafka should fail — ABORT the run.
   ```

---

## 8. Retain Partial When Execution Blocked (rubric: 10pts)

If the isolated stack cannot start (port conflict, Postgres failure, jar build failure):

1. **In-process MockMvc evidence** — run existing tests in the worktree:
   - `AssetReadDevModeTest.devModePermitAllStillDeniesAnonymousAssetReads` (7 assertions: all 7 endpoints -> 403)
   - `InstalledBaseAsOfTest` (3 tests: as-of boundary, route separation, supersede)
   - Record their pass/fail counts as partial evidence

2. **Plan and fixture artifacts** — this document, the fixture descriptor, and the test script are committed even if the run is blocked

3. **Blocked entry format:**
   ```json
   { "id": "E1.authorized-reader", "status": "BLOCKED", "detail": "CAM jar did not start: <reason>" }
   ```

---

## 9. Script Structure

Main script: `scripts/verification/drg921-ac7-cam-acceptance.mjs`

Reuses from existing scripts:
- **Issuer pattern:** `ramp-lifecycle-acceptance.mjs` (RSA key gen, JWKS server, jwt() helper, credential stripping, runtimeEnv)
- **Read-only acceptance pattern:** `frontend/e2e/uat-signed-cam.mjs` (loopback assertion, reader/seller dual-call, check() helper, type-safety parity via TypeScript satisfies)

Extends with:
- 6 callers instead of 2 (reader + seller + no-scp + bad-tid + second-tenant + anonymous)
- Full 42-case matrix
- Artifact JSON with per-case entries, source SHA, jar SHA
- Port pre-check before bind
- Partial evidence fallback

---

## 10. Teardown

```bash
# Stop processes (reverse order of start)
# 1. Kill Angular dev server (nx serve)
# 2. Kill gateway java process
# 3. Kill CAM java process
# 4. Kill synthetic issuer (Node.js)

# Remove isolated containers and volumes
cd /home/nimo/open-crm-cpq-drg921-ac7
docker compose -f docker-compose.drg921.yml -p drg921 down -v

# C2: Verify all 8 ports are free (6 live + 2 dead sentinels)
ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087|24200'
# Expected: no output. 19999 and 29092 must NEVER have listened during the run.

# Proxy config stays in .acceptance-artifacts/ (not /tmp)
```

---

## 11. Sprint 2 Queue (not started)

For reference only — these items await owner hold lift and are not part of this plan:

- Report screens after owner hold lift (DRG-905 readiness)
- `effectiveEnd` policy and terminal fix
- Read-only reconciliation
- Empty state / 403 / a11y checks

---

## 12. API Matrix Base URL

The 42-case API matrix runs directly against CAM at `http://127.0.0.1:28087` (not through the
gateway). The gateway is used only for the browser tier assertions. The evidence artifact records
this as `"apiBaseUrl": "http://127.0.0.1:28087"`.

---

## 13. Coordination Required Before Launch

| Item | Approver | Status |
|---|---|---|
| Port allocation (24200, 28080, 28087, 25432, 26379, 28999) | User | **APPROVED** |
| Isolated DB name and schema | User | **APPROVED** (`opencrm_drg921`, `contract`) |
| No shared services touched | User | **APPROVED** (hold-safe section 6) |
| Architect review — B1-B6 must-fixes | w1:pB | **APPROVED** (C1-C3 folded in; no further pre-launch review needed) |
| cod-00 coordination acknowledgment | w1:p4 | **PENDING** |
| Worker checkout ownership (this worktree) | Self | **CONFIRMED** (detached HEAD, no other session's files) |
