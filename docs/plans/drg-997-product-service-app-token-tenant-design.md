# DRG-997 — App-Only Service Token Tenant Semantics on `product-service`

| Field | Value |
| --- | --- |
| **Status** | **Proposed Design Spec (`NEEDS_OWNER (drg only)` — ZERO unapproved `product-service` security mutations)** |
| **Linear Issue** | `DRG-997` (App-Only Service Token Tenant Semantics on `product-service`) |
| **Base Commit SHA** | `4f886c1a` (`4f886c1a32477e226e142bd95b0a69bff9b8a3bd`) |
| **Related ADRs & Issues** | [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md) (Accepted), [ADR-036](../adr/ADR-036-account-tenant-ownership.md) (**Proposed — NOT Accepted**), `DRG-995`, `DRG-970`, `DRG-988`, `DRG-576`, `DRG-599` |
| **Decision Record** | `DEC-036` (Wave 43 `W43.3` — docs-only design spec; zero security/code/manifest edits) |
| **Owner Approval Required** | `NEEDS_OWNER (drg only)` — see [§5](#5-needs_owner-drg-only-decision-table) |

---

## 1. Executive Summary & Problem Statement

On `4f886c1a`, `product-service` uses `ProductTenantResolver.currentTenantId()` (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductTenantResolver.java:30-34`) to isolate catalog data by Entra `tid`. After `DRG-995` closed the fail-open gap for **user tokens** lacking a `tid` claim (`403 TENANT_REQUIRED`), **app-only Entra client-credentials service tokens (`Caller.Service`)** were intentionally left outside `SecurityUtils.getCurrentUser()` and therefore still resolve to `tenantId = null`.

That leaves an unresolved architectural split across `product-service`:
1. On **`/api/v1/**`** catalog routes (`/api/v1/products/**`, `/api/v1/catalog/**`, `/api/v1/product-bundles/**`, `/api/v1/catalog/category-tree/**`, `/api/v1/configuration/rules/**`, `/api/v1/product-options/**`, `/api/v1/product-attributes/**`, `/api/v1/model-versions/**`), an app-only service token resolves to `tenantId = null` and can **only** see `tenant_id IS NULL` rows (legacy/dev rows), returning `404` or empty lists for real tenanted catalog data — breaking background/async callers that fall back from `OutboundAuth.relayUserToken()` to a service token.
2. On **`/internal/v1/product-relationships/allowed-transitions`**, because `ProductTenantResolver.currentTenantId()` returns `null` for an app-only `Internal.Invoke` token, `ProductRelationshipService.evaluateAllowedTransition(...)` (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipService.java:364-365`) falls back directly to the caller-supplied `request.tenantId()` (body or query parameter) without validating it against the token's Entra `tid` claim or an explicit service allowlist.

Because changing app-only service token tenant semantics alters cross-service trust boundaries (`ADR-016`), `infra/entra/opencrm-identity.json`, and `product-service` authorization guarantees, **zero production code, security rules, or manifest entries were changed**. This spec documents the exact verified `4f886c1a` behaviour, evaluates Options A, B, and C, defines the post-decision verification matrix, and isolates the decisions that require `drg` approval.

---

## 2. Current Verified Behaviour on `4f886c1a`

### 2.1 Shared Identity & Outbound Token Primitives (`backend/libs/security`)

| Component | Exact `4f886c1a` Citation | Verified Behaviour |
| --- | --- | --- |
| **`Caller` sealed hierarchy** | `backend/libs/security/src/main/java/com/opencrm/security/Caller.java:11-48` | Distinguishes `Caller.User(actorId, authorities)` from `Caller.Service(clientId, authorities)` (`SERVICE_PREFIX = "service:"`). Neither `Caller.User` nor `Caller.Service` carries a `tenantId` field directly. |
| **`SecurityUtils.getCurrentCaller()` & `isAppOnly(Jwt)`** | `backend/libs/security/src/main/java/com/opencrm/security/SecurityUtils.java:38-51,98-119` | Classifies a JWT as app-only (`Caller.Service`) when `idtyp=app` or when `scp` is absent and `azp`/`appid` is present (`backend/libs/security/src/main/java/com/opencrm/security/SecurityUtils.java:98-103`). Extracts `azp`/`appid`/`sub` as `clientId`. |
| **`SecurityUtils.getCurrentUser()`** | `backend/libs/security/src/main/java/com/opencrm/security/SecurityUtils.java:54-59,133-151` | Filters strictly to `Caller.User.class::isInstance` (`backend/libs/security/src/main/java/com/opencrm/security/SecurityUtils.java:56`) and reads JWT `tid` into `UserContext.tenantId` (`backend/libs/security/src/main/java/com/opencrm/security/SecurityUtils.java:140`). **App-only service tokens (`Caller.Service`) always yield `Optional.empty()` from `getCurrentUser()`, even when the Entra client-credentials JWT contains a valid `tid` claim.** |
| **`OpenCrmSecurityAutoConfiguration`** | `backend/libs/security/src/main/java/com/opencrm/security/web/OpenCrmSecurityAutoConfiguration.java:74-111` | Single servlet `SecurityFilterChain`: `/internal/**` requires `Internal.Invoke` (`line 102`), service `OpenCrmSecurityCustomizer` beans run next (`line 103`), and `/api/v1/**` defaults to `.authenticated()` (`line 104`). |
| **`OutboundAuth`** | `backend/libs/security/src/main/java/com/opencrm/security/client/OutboundAuth.java:59-86` | `relayUserToken()` (`lines 60-62,69-77`) forwards the incoming user JWT when present, **else falls back to `serviceTokens.token()`** (an app-only client-credentials token). `serviceToken()` (`lines 65-67,79-86`) always sends `serviceTokens.token()` for `/internal/**`. |
| **Sibling precedent (`configuration-engine`)** | `backend/services/configuration-engine/src/main/java/com/opencrm/configuration/session/ConfigurationSessionTenantResolver.java:20-46` | `currentTenantId()` (`lines 20-26`) returns `null` for service tokens, whereas `currentCacheTenantId()` (`lines 33-46`) reads `jwtAuth.getToken().getClaimAsString("tid")` directly from `JwtAuthenticationToken` so app-only service tokens still key caches by verified `tid` (tested in `backend/services/configuration-engine/src/test/java/com/opencrm/configuration/model/ConfigurationModelCacheTest.java:78` and `backend/services/configuration-engine/src/test/java/com/opencrm/configuration/product/ProductConfigurationRuleClientTest.java:167`). |

### 2.2 Entra Workload Manifest & Service Callers (`infra/entra/opencrm-identity.json`)

| Service Workload | `infra/entra/opencrm-identity.json` Citation | App Roles Held | Declared Outbound Calls to `product-service` / Siblings |
| --- | --- | --- | --- |
| **`configuration-engine`** | `infra/entra/opencrm-identity.json:98-102` | `[]` (**no `Internal.Invoke`**) | Calls `product-service /api/v1` via `outboundAuth.relayUserToken()` (`backend/services/configuration-engine/src/main/java/com/opencrm/configuration/config/ProductServiceClientConfig.java:30`, `backend/services/configuration-engine/src/main/java/com/opencrm/configuration/product/ProductOwnershipClient.java:16,32`, `backend/services/configuration-engine/src/main/java/com/opencrm/configuration/product/ProductConfigurationRuleClient.java:25-48`). When no user JWT is on the thread, `relayUserToken()` sends `configuration-engine`'s app-only service token to `product-service /api/v1/**`! |
| **`quote-service`** | `infra/entra/opencrm-identity.json:86-90` | `["Internal.Invoke"]` | Calls `configuration-engine /internal`, `pricing-service`, `approval-routing /api/v1`. Currently has `Internal.Invoke` but does not declare `product-service /internal` in the manifest. |
| **`pricing-service`** | `infra/entra/opencrm-identity.json:92-96` | `["Internal.Invoke"]` | Calls `pricebook-service /internal` and `approval-routing GET /api/v1/approvals/internal/verify`. |
| **`contract-asset-management`** | `infra/entra/opencrm-identity.json:122-126` | `["Internal.Invoke"]` | Calls `approval-routing GET /api/v1/approvals/internal/verify`. Tested as an `Internal.Invoke` caller to `product-service /internal/v1/product-relationships/allowed-transitions` in `backend/services/product-service/src/test/java/com/opencrm/product/relationship/ProductRelationshipAuthorizationTest.java:293-328`. |
| **`ai-service`** | `infra/entra/opencrm-identity.json:104-108` | `[]` | Calls gateway bearer lane (`user token, else service token`). |

### 2.3 `product-service` Tenant Resolution & Route Impact Matrix (`4f886c1a`)

`ProductTenantResolver` (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductTenantResolver.java:30-54`) implements:
- `currentTenantId()` (`lines 30-34`): calls `SecurityUtils.getCurrentUser().map(user -> requireTenant(user.getTenantId())).orElse(null)`.
  - **User JWT with non-blank `tid`:** returns stripped `tid`.
  - **User JWT with missing/blank `tid`:** fails closed with HTTP `403 TENANT_REQUIRED` (`lines 36-41`, `DRG-995`).
  - **App-only service JWT (`Caller.Service`):** `SecurityUtils.getCurrentUser()` returns `Optional.empty()` -> `currentTenantId()` returns **`null`**!
- `findOwned(...)` / `requireOwned(...)` (`lines 47-54`) and `ProductRepository` JPQL queries (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductRepository.java:23-25,31-36,43-50,59-61,67-70`) match `((:tenantId IS NULL AND p.tenantId IS NULL) OR p.tenantId = :tenantId)` — meaning a `null`-tenant caller matches **only** `tenant_id IS NULL` rows (explicitly locked in tests at `backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductTenantScopeIntegrationTest.java:185-200,392`, `backend/services/product-service/src/test/java/com/opencrm/product/bundle/ProductBundleTenantScopeIntegrationTest.java:333`, and `backend/services/product-service/src/test/java/com/opencrm/product/attribute/ProductAttributeValueTenantScopeIntegrationTest.java:220`).
- Spring Cache keys on `ProductService` (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductService.java:69,78`) concatenate `ProductTenantResolver.currentTenantId() + ':' + #id` (or `#sku`), producing cache keys `"null:<id>"` for app-only tokens.

**Route-by-Route Behaviour Today for App-Only Service Tokens (`Caller.Service`):**

| Route Prefix | Security Customizer (`4f886c1a`) | Write (`POST`/`PUT`/`PATCH`/`DELETE`) with App-Only Token | Read (`GET` / read-only `POST`) with App-Only Token | Current Ambiguity / Risk |
| --- | --- | --- | --- | --- |
| **`/api/v1/products/**`** (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductController.java:15`) | `backend/services/product-service/src/main/java/com/opencrm/product/security/CatalogWriteRoleRules.java:25-39` (`Admin`), `backend/services/product-service/src/main/java/com/opencrm/product/security/CategoryTreeAuthorization.java:19-26` (`Admin`), `backend/services/product-service/src/main/java/com/opencrm/product/security/ProductClassificationAuthorization.java:19-22` (`Admin`) | **`403 Forbidden`** (app-only token does not hold `Admin`; verified by `backend/services/product-service/src/test/java/com/opencrm/product/CatalogRoleRulesFitnessTest.java:44-48`) | **`200` / `404` scoped to `tenant_id IS NULL` ONLY** (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductService.java:69-82,156,169`) | Service token with valid Entra `tid` cannot read tenanted products (`404` on `GET /api/v1/products/{id}` or empty list), yet CAN read legacy `tenant_id IS NULL` rows; cache key becomes `"null:..."`. |
| **`/api/v1/product-bundles/**`** (`backend/services/product-service/src/main/java/com/opencrm/product/bundle/ProductBundleController.java:17`, `backend/services/product-service/src/main/java/com/opencrm/product/bundle/BundleStructureController.java:23`) | `backend/services/product-service/src/main/java/com/opencrm/product/security/CatalogWriteRoleRules.java:32` (`Admin`), `backend/services/product-service/src/main/java/com/opencrm/product/security/CatalogPutAuthorization.java:20-25` (`Admin`) | **`403 Forbidden`** | **`200` / `404` scoped to `tenant_id IS NULL` ONLY** (`backend/services/product-service/src/main/java/com/opencrm/product/bundle/ProductBundleService.java:41,67,127,187,196`, `backend/services/product-service/src/main/java/com/opencrm/product/bundle/BundleStructureService.java:67,93`) | Same silent `null`-tenant mismatch: tenanted bundles invisible to app-only callers; legacy `null`-tenant rows exposed to any authenticated app-only caller. |
| **`/api/v1/catalog/**` & `/api/v1/catalog/category-tree/**`** (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/CatalogController.java:23`, `backend/services/product-service/src/main/java/com/opencrm/product/categorytree/CategoryTreeController.java:22`) | `backend/services/product-service/src/main/java/com/opencrm/product/security/CatalogWriteRoleRules.java:31` (`Admin`), `backend/services/product-service/src/main/java/com/opencrm/product/security/CategoryTreeAuthorization.java:21-25` (`Admin`) | **`403 Forbidden`** | **`200` / `404` scoped to `tenant_id IS NULL` ONLY** (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/CatalogPublishService.java:42,94,106,149`, `backend/services/product-service/src/main/java/com/opencrm/product/categorytree/CategoryTreeService.java:50,74`) | Published catalog versions and category trees for a real tenant are invisible to app-only tokens (`null` bucket only). |
| **`/api/v1/configuration/rules/**` & `POST /api/v1/configuration/validate`** | `backend/services/product-service/src/main/java/com/opencrm/product/security/CatalogWriteRoleRules.java:12-13,35` (`Admin` for rules writes; `validate` open to authenticated) | Rules writes **`403 Forbidden`**; `POST /validate` runs as `tenantId = null` | **`200` scoped to `tenant_id IS NULL` ONLY** (verified in `backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductTenantScopeIntegrationTest.java:185`) | `configuration-engine` falls back to app-only token via `relayUserToken()` (`backend/services/configuration-engine/src/main/java/com/opencrm/configuration/config/ProductServiceClientConfig.java:30`) when no user JWT exists, hitting the `null` bucket instead of the deployment/caller tenant. |
| **`/api/v1/product-relationships/**` & `/api/v1/product-eligibility/**`** (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipController.java:32`) | `backend/services/product-service/src/main/java/com/opencrm/product/security/ProductRelationshipAuthorization.java:40-52` (dispute POST = commercial roles; other writes = `Admin`; GET = authenticated) | **`403 Forbidden`** (including `POST .../disputes` which explicitly refuses `Internal.Invoke` at `backend/services/product-service/src/main/java/com/opencrm/product/security/ProductRelationshipAuthorization.java:15`) | **`200` scoped to `tenant_id IS NULL` ONLY** (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipService.java:88,151-340`) | Same `null`-tenant mismatch on `GET`. |
| **`/internal/v1/product-relationships/allowed-transitions`** (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipInternalController.java:26-53`) | `backend/libs/security/src/main/java/com/opencrm/security/web/OpenCrmSecurityAutoConfiguration.java:102` (`Internal.Invoke` required) | Read-only `POST`/`GET` evaluation (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipInternalController.java:33-53`) | **`200 OK` using untrusted `request.tenantId()` fallback!** (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipService.java:364-365`) | **Key trust-boundary finding:** `callerTenant` is `null` for `Internal.Invoke` tokens, so line 365 trusts `request.tenantId()` from the request body/query param without verifying JWT `tid` or caller client allowlist. (Also note `ADR-036` at `docs/adr/ADR-036-account-tenant-ownership.md:3,16,26`: `tid` today is single-deployment interim, NOT per-customer tenant.) |

> **Important `ADR-036` Context (`docs/adr/ADR-036-account-tenant-ownership.md:3,16,26`):** Under accepted `ADR-016`, every deployment trusts a single tenant-specific Entra issuer (`tid` is one value per deployment, not one per customer). `ADR-036` ("account-tenant ownership") is `Proposed` and authorizes nothing. Any interim `DRG-997` rule must NOT claim to provide verified per-customer tenancy until `ADR-036` is accepted.

---

## 3. Design Options Analysis

### Option A (Recommended) — Verified `tid` Claim + Explicit Internal Allowlist
- **Mechanism:**
  - Keep **`/api/v1/**`** strictly **user-token or `relayUserToken()`** (for interactive flows) with fail-closed rejection (`403 TENANT_REQUIRED` / `403 ACTOR_REQUIRED`) when a `Caller.Service` token arrives on `/api/v1/**` without an allowlisted internal contract — OR, if `drg` keeps `/api/v1/**` reads open to `configuration-engine`, resolve tenant exclusively from the verified JWT `tid` claim (never `null`, never a request header/body) and require `tid` non-blank (`403 TENANT_REQUIRED` on missing `tid`).
  - On **`/internal/v1/**`**, require `Internal.Invoke` **plus** a verified Entra JWT `tid` claim matching the requested tenant (or explicit service-account tenant binding for single-deployment `tid`), and reject any arbitrary `X-Tenant-Id` header or cross-`tid` `request.tenantId` spoofing with `403 TENANT_MISMATCH`.
  - Allowlist only declared service workloads in `infra/entra/opencrm-identity.json` (e.g., `configuration-engine`, `contract-asset-management`, `quote-service` — per `drg` decision) to call `product-service` with app-only tokens.
  - Keep all catalog **writes** strictly `Admin` user-only (`403` for app-only tokens, preserving `backend/services/product-service/src/test/java/com/opencrm/product/CatalogRoleRulesFitnessTest.java:44-48`).
- **Pros:**
  - Eliminates the silent `null`-tenant bucket leak and `"null:<id>"` Redis/Spring cache poisoning (`backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductService.java:69,78`).
  - Closes the unverified `request.tenantId()` trust hole on `/internal/v1/product-relationships/allowed-transitions` (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipService.java:364-365`).
  - Aligns cleanly with `ADR-016` single-tenant `tid`, `backend/libs/security/src/test/java/com/opencrm/security/web/SecurityBaselineFitnessTest.java:264,287` (`noIdentityFromRequestParameters` / `noIdentityInRequestBodies`), and `ConfigurationSessionTenantResolver.currentCacheTenantId()` (`backend/services/configuration-engine/src/main/java/com/opencrm/configuration/session/ConfigurationSessionTenantResolver.java:33-46`).
  - Forward-compatible with `ADR-036` once a real per-customer tenant authority is accepted.
- **Cons:**
  - Requires updating existing `product-service` integration tests that assert `null`-tenant service tokens see legacy `null`-tenant rows (`backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductTenantScopeIntegrationTest.java:185-200`, `backend/services/product-service/src/test/java/com/opencrm/product/bundle/ProductBundleTenantScopeIntegrationTest.java:333`, `backend/services/product-service/src/test/java/com/opencrm/product/attribute/ProductAttributeValueTenantScopeIntegrationTest.java:220`).
  - Requires updating `infra/entra/opencrm-identity.json` (e.g., if `configuration-engine` moves its async catalog lookups onto `/internal/v1/**` with `Internal.Invoke`, or if `product-service` adds a dedicated internal read route).
- **Security Invariants:**
  - No identity/tenant trusted from unverified headers (`X-Tenant-Id`) or untrusted body params.
  - Missing/blank `tid` on ANY non-`dev` JWT (user OR service) fails closed with `403 TENANT_REQUIRED`.
  - Zero write mutations permitted for `Caller.Service`.

### Option B — Scoped Read-Only Catalog + Explicit `tenantId` Parameter (Validated Against Token `tid` / Allowlist)
- **Mechanism:**
  - Allow declared internal callers (`Internal.Invoke` + allowlisted `azp`/`appid`) to perform **read-only** catalog lookups (`/internal/v1/**` or explicit internal read facade) passing an explicit `tenantId` query/body parameter, validated against the JWT `tid` claim (under `ADR-016` single-tenant deployment) or a future `ADR-036` tenant allowlist.
  - Forbid all writes via app-only tokens (`403`).
  - Reject unallowlisted `Caller.Service` tokens on `/api/v1/**` reads (`403`).
- **Pros:**
  - Prepares the explicit `tenantId` contract shape that multi-customer tenancy (`ADR-036`) will eventually need for asynchronous background jobs (e.g., scheduled renewals, outbox consumers, batch validation).
  - Keeps `/api/v1/**` cleanly user-scoped while isolating service-to-service catalog reads onto `/internal/v1/**`.
- **Cons:**
  - Until `ADR-036` is accepted, `tenantId` in the request parameter is redundant with JWT `tid` (every deployment has one `tid`) and risks conflicting with `backend/libs/security/src/test/java/com/opencrm/security/web/SecurityBaselineFitnessTest.java:264-317` (`noIdentityFromRequestParameters` / `noIdentityInRequestBodies`) unless carefully scoped and allowlisted.
  - Requires adding new `/internal/v1/**` read endpoints for products/bundles/rules and updating `configuration-engine` (`backend/services/configuration-engine/src/main/java/com/opencrm/configuration/config/ProductServiceClientConfig.java:30`, `backend/services/configuration-engine/src/main/java/com/opencrm/configuration/product/ProductOwnershipClient.java:32`, `backend/services/configuration-engine/src/main/java/com/opencrm/configuration/product/ProductConfigurationRuleClient.java:26`) plus `infra/entra/opencrm-identity.json:98-102`.
- **Security Invariants:**
  - Explicit `tenantId` is NEVER trusted standalone; it MUST equal verified JWT `tid` (until `ADR-036` defines a signed tenant grant).
  - Strictly read-only; mutating verbs always `403`.

### Option C — Fail-Closed Everywhere for App-Only Tokens (`403 ACTOR_REQUIRED`)
- **Mechanism:**
  - Reject **every** `Caller.Service` token on tenant-scoped `product-service` routes (`/api/v1/**` and `/internal/v1/**`) with `403 ACTOR_REQUIRED`, requiring a relayed `Caller.User` JWT with non-blank `tid` everywhere.
- **Pros:**
  - Simplest mental model: one tenant resolution path (`SecurityUtils.getCurrentUser()` with `tid` required) and zero `null`-tenant fallback paths anywhere in `product-service`.
  - Guarantees every request has a human `oid` and `tid`.
- **Cons:**
  - **Breaks background, scheduled, and Kafka-consumer workflows** that have no user JWT on the thread:
    - `OutboundAuth.relayUserToken()` (`backend/libs/security/src/main/java/com/opencrm/security/client/OutboundAuth.java:24-25,73-74`) explicitly falls back to `serviceTokens.token()` for Kafka consumers and schedulers.
    - `ProductRelationshipInternalController` (`backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipInternalController.java:20-53`, tested with `TestTokens.service("cam", "Internal.Invoke")` at `backend/services/product-service/src/test/java/com/opencrm/product/relationship/ProductRelationshipAuthorizationTest.java:293-328`) would stop working completely for `contract-asset-management` / async lifecycle checks!
- **Security Invariants:**
  - Strongest user-attribution guarantee, at the cost of breaking legitimate service-to-service `/internal/**` automation.

### Comparison Summary

| Criterion | Option A (Recommended) | Option B | Option C |
| --- | --- | --- | --- |
| Eliminates silent `null`-tenant bucket for app-only tokens | Yes | Yes | Yes |
| Eliminates unverified `request.tenantId` spoofing on `/internal/v1/**` | Yes | Yes (must match `tid`) | Yes (blocks route) |
| Preserves `/internal/v1/product-relationships/allowed-transitions` (`DRG-576`/`599`) | Yes | Yes | **No (breaks CAM internal call)** |
| Supports async/scheduler `OutboundAuth` callers without user JWT | Yes | Yes | **No** |
| Avoids premature `ADR-036` multi-customer tenant invention | Yes | Partial (carries param early) | Yes |
| Write safety (app-only tokens refused `403` on catalog writes) | Yes | Yes | Yes |

---

## 4. Post-Decision Fitness & Verification Plan

Once `drg` selects an option in [§5](#5-needs_owner-drg-only-decision-table), the follow-up implementation PR MUST execute and pass all four verification layers:

1. **`SecurityBaselineFitnessTest` (`backend/libs/security/src/test/java/com/opencrm/security/web/SecurityBaselineFitnessTest.java:118-530`):**
   - `noOwnChains` (`line 134`), `noInternalPermitAll` (`line 153`), `everyClientAuthenticates` (`line 181`), `noIdentityFromRequestParameters` (`line 264`), `noIdentityInRequestBodies` (`line 287`), `noHardCodedActors` (`line 320`), and `entraManifestMatchesTheCode` (`line 412`) MUST all pass `100%` with zero waived checks.
2. **`infra/entra/opencrm-identity.json` Alignment (`infra/entra/opencrm-identity.json:86-126`):**
   - Any service permitted to call `product-service /internal/**` with `Internal.Invoke` (e.g., `contract-asset-management`, `configuration-engine`, `quote-service`) MUST be explicitly declared in `infra/entra/opencrm-identity.json` and kept in exact sync with `OutboundAuth` usage verified by `entraManifestMatchesTheCode`.
3. **`CatalogRoleRulesFitnessTest` (`backend/services/product-service/src/test/java/com/opencrm/product/CatalogRoleRulesFitnessTest.java:44-80`):**
   - All existing non-GET write routes on `/api/v1/**` MUST remain `403 Forbidden` for roleless, `CPQ.User`, and `Internal.Invoke` app-only tokens (with only `POST /api/v1/configuration/validate` and `POST /api/v1/product-relationships/*/disputes` keeping their documented exceptions at `lines 65-72`).
4. **`ProductRouteSecurityTest` Matrix (New / Extended MockMvc + PG16 IT Coverage):**

| Caller Scenario | Target Route | Expected HTTP Status & Error Code |
| --- | --- | --- |
| Anonymous (no bearer token) | `/api/v1/products/**`, `/api/v1/product-bundles/**`, `/api/v1/catalog/**`, `/internal/v1/**` | **`401 Unauthorized`** |
| User JWT (`CPQ.User`) with valid `tid` | `GET /api/v1/products/{ownedId}` | **`200 OK`** (scoped to `tid`; foreign tenant -> `404`) |
| User JWT (`CPQ.User`) with missing/blank `tid` | `GET /api/v1/products/**` | **`403 Forbidden`** (`TENANT_REQUIRED`) |
| User JWT (`CPQ.User`) | `POST`/`PUT`/`DELETE /api/v1/products/**` or `/internal/v1/**` | **`403 Forbidden`** |
| App-only `Caller.Service` **without** `Internal.Invoke` | `/internal/v1/product-relationships/allowed-transitions` | **`403 Forbidden`** |
| App-only `Caller.Service` with `Internal.Invoke` + **missing/blank `tid`** | `/internal/v1/**` (and `/api/v1/**`) | **`403 Forbidden`** (`TENANT_REQUIRED`) |
| App-only `Caller.Service` with `Internal.Invoke` + `tid = T1`, requesting `tenantId = T2` (or `X-Tenant-Id: T2`) | `/internal/v1/product-relationships/allowed-transitions` | **`403 Forbidden`** (`TENANT_MISMATCH`) |
| App-only `Caller.Service` (even with `Internal.Invoke` + valid `tid`) | Any write on `/api/v1/products/**`, `/api/v1/product-bundles/**`, `/api/v1/catalog/**` | **`403 Forbidden`** |
| Allowlisted app-only `Caller.Service` with `Internal.Invoke` + matching `tid = T1` | `POST`/`GET /internal/v1/product-relationships/allowed-transitions` (and allowlisted internal read routes under Option A/B) | **`200 OK`** (strictly scoped to `T1`; never sees `T2` or `null`-bucket drift) |

---

## 5. `NEEDS_OWNER (drg only)` Decision Table

All three decisions below are **strictly unresolved** on `4f886c1a`. Implementation MUST wait for explicit `drg` approval.

| # | Decision Topic | Unresolved Question for `drg` | Candidate Options (Informational Only — NOT Chosen) | Impact |
| --- | --- | --- | --- | --- |
| **1** | **App-Only Tenant Resolution Strategy** | Which option governs `Caller.Service` tokens on `product-service`: **Option A** (Recommended: verified JWT `tid` + explicit internal allowlist), **Option B** (scoped read-only internal API with explicit `tenantId` validated against `tid`), or **Option C** (fail-closed `403 ACTOR_REQUIRED` everywhere)? | Option A / Option B / Option C (see [§3](#3-design-options-analysis)). | `ProductTenantResolver.java`, `ProductRelationshipService.java`, `ProductService.java` cache keys, and `ProductTenantScopeIntegrationTest.java`. |
| **2** | **Read-Only vs Write Permissions for App-Only Tokens** | Confirm whether app-only `Caller.Service` tokens remain **strictly read-only** across all of `product-service` (recommended), or whether any specific background write route requires an exception. | - Strictly read-only (`403` on all mutating verbs, matching `backend/services/product-service/src/test/java/com/opencrm/product/CatalogRoleRulesFitnessTest.java:44-48`).<br>- Named write exception (must specify route, audit actor format `service:<clientId>`, and rationale). | `CatalogWriteRoleRules.java`, `ProductRelationshipAuthorization.java`, `CatalogRoleRulesFitnessTest.java`. |
| **3** | **`infra/entra/opencrm-identity.json` Caller Allowlist & Legacy `null`-Tenant Rows** | (a) Which services are authorized to call `product-service` with app-only tokens (`configuration-engine`, `contract-asset-management`, `quote-service`, others) and should `configuration-engine` move async reads to `/internal/v1/**` with `Internal.Invoke`? (b) Should legacy `tenant_id IS NULL` product rows become unreachable to app-only tokens once `tid` is required? | - Authorize `contract-asset-management` + `configuration-engine` (with `Internal.Invoke` if moved to `/internal/v1/**`) in `infra/entra/opencrm-identity.json`.<br>- Require non-null `tid` for app-only tokens in `jwt` mode (retiring the `null`-tenant fallback outside `dev` mode). | `infra/entra/opencrm-identity.json:86-126`, `backend/services/configuration-engine/src/main/java/com/opencrm/configuration/config/ProductServiceClientConfig.java:30`, `backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductRepository.java:23-70`. |

---

## 6. Honest Disclosures & Known Gaps

- **Zero code, security, or manifest changes:** Per `DEC-036`, no Java source, test file, YAML config, or `infra/entra/opencrm-identity.json` entry was modified in this slice.
- **`ADR-036` remains `Proposed`:** `docs/adr/ADR-036-account-tenant-ownership.md:3` is not accepted; `tid` remains a per-deployment Entra tenant claim (`ADR-016`), not a verified per-customer tenant authority.
- **Notion MCP unavailable (`HTTP 401`):** External Notion docs were not accessible; all analysis is grounded strictly in committed files at `4f886c1a`.
- **GitNexus status (`GITNEXUS_ABSENT`):** `.gitnexus/` is absent in this isolated worker worktree; every `path:line` citation was verified programmatically against `git show 4f886c1a:<path>`.
