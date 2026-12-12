# DRG-690 (`[ADMIN-FE-01]`) — Frontend Admin Console & User Preferences Readiness Gap

| Field | Value |
| --- | --- |
| **Status** | **BLOCKED — Backend Dependency `DRG-689` (`ADMIN-BE-01`) Has ZERO Shipped Code on `main` (`27d972cc`)** |
| **Linear Issue** | `DRG-690` (`[ADMIN-FE-01]` Frontend Admin Console and User Preferences UX) — blocked by `DRG-689` (`[ADMIN-BE-01]`) |
| **Base Commit SHA** | `27d972cc` |
| **Upstream Design Note** | [DRG-689-admin-config-preferences.md](../design/DRG-689-admin-config-preferences.md) (**Status: Proposed**, merged in commit `441e1d35` via PR `#957`) |
| **Policy** | **ZERO mocked admin UI** — do NOT fabricate `/api/v1/admin/config` or `/api/v1/me/preferences` clients before `DRG-689` BE slices 1–2 land |
| **Owner Approval Required** | `NEEDS_OWNER (drg only)` — `OQ1`..`OQ8` in [§3](#3-unresolved-drg-689-open-questions-oq1oq8--needs_owner-drg-only) |

---

## 1. Verified Gap Summary (`DRG-689` Marked `Done` vs Repository Reality at `27d972cc`)

Although `DRG-689` (`ADMIN-BE-01`) was marked `Done` in Linear after merging PR `#957` (commit `441e1d35`: `docs(DRG-689): admin config & preferences design note (Proposed)`), **only the unaccepted design note exists on `27d972cc`**. No backend implementation exists:

| Verification Check on `27d972cc` | Observed Result | Exact Codebase Evidence |
| --- | --- | --- |
| **`DRG-689` design note status** | **`Proposed` (authorizes nothing)** | `docs/design/DRG-689-admin-config-preferences.md:3` — `**Status:** Proposed (draft design note), 2026-11-11. It authorizes no code, schema, Flyway migration, gateway route, feature flag, topic, registry entry or deploy.` |
| **Open questions (`OQ1`..`OQ8`)** | **8 / 8 UNANSWERED** | `docs/design/DRG-689-admin-config-preferences.md:123-136` — every row remains `Proposed` with `Owner decision: ___ (drg, time)`. |
| **Explicit FE start gate in `DRG-689`** | **Explicitly blocked until BE slices 1–2 land** | `docs/design/DRG-689-admin-config-preferences.md:120` (`DRG-690 (FE) starts only after the BE slice exists.`) and `docs/design/DRG-689-admin-config-preferences.md:140-143` (`4. DRG-690 FE, after slices 1 and 2.`). |
| **`/api/v1/admin/config` or `/api/v1/me/preferences` controllers** | **ZERO files** | Full recursive scan of `backend/services/**` (`*.java`, `*.yml`, `*.yaml`, `*.sql`) on `27d972cc` returns **0 matches** (`docs/design/DRG-689-admin-config-preferences.md:35` remains true). |
| **Database tables (`tenant_config`, `user_preference`)** | **ZERO Flyway migrations** | Neither `crm-service` nor any other service defines `tenant_config` or `user_preference` tables; no `admin-service` exists in `backend/services/` (13 services total). |
| **Gateway routes (`gateway-service`)** | **ZERO `/admin/config` or `/me/preferences` predicates** | `backend/services/gateway-service/src/main/resources/application.yml:46-710` contains no route predicate for `/api/v1/admin/config` or `/api/v1/me/preferences`. |
| **Frontend admin/preferences routes** | **ZERO routes (intentionally unbuilt)** | `frontend/apps/crm/src/app/app.routes.ts:4-115` has no `/admin` or `/preferences` route (`**` falls through to `NotFoundComponent` at `lines 106-112`). |

Building a mocked Angular Admin Console or User Preferences screen on `27d972cc` would violate `docs/design/DRG-689-admin-config-preferences.md:96` (`The backend enforces every rule. DRG-690's UI hides the admin nav only from a server-derived capability and fails closed. Frontend visibility is not a security boundary.`) and create throwaway DTOs before `OQ1`..`OQ8` are decided.

---

## 2. Exact `DRG-689` Backend Contract Prerequisites (Lines Verified on `27d972cc`)

Before `DRG-690` (`ADMIN-FE-01`) can begin, the backend must deliver the exact endpoints and invariants specified in `docs/design/DRG-689-admin-config-preferences.md:59-103`:

1. **BE Slice 1 — User Preferences (`docs/design/DRG-689-admin-config-preferences.md:81-82,140`):**
   - `GET /api/v1/me/preferences`: returns merged effective preferences plus precedence `source` (`tenant-enforced`, `tenant-default`, or `user`, per `docs/design/DRG-689-admin-config-preferences.md:67-70`) so the UI can deterministically disable enforced fields.
   - `PUT /api/v1/me/preferences`: self-only (JWT `sub`, never a path parameter selecting another user — `lines 87-88,95`), validated against `schema_version`, enforcing payload size cap (`OQ7`), refusing service tokens (`403`), and refusing writes to enforced tenant keys.
   - List filters & columns stay in `ADR-031` `/api/v1/saved-views/**`; preferences hold at most a default saved-view pointer (`docs/design/DRG-689-admin-config-preferences.md:46,71-73`).
2. **BE Slice 2 — Tenant Admin Configuration (`docs/design/DRG-689-admin-config-preferences.md:79-80,141`):**
   - `GET /api/v1/admin/config` and `PUT /api/v1/admin/config`: gated to the owner-approved admin role (`OQ2`), allow-listed keys only (`line 63`), optimistic concurrency via `version` / `If-Match` (`line 80`), per-key validation errors, and append-only write audit (`lines 100-101`).
   - Refusals (`lines 84-88`): `401` anonymous, `403` non-admin on `/admin/**`, `403` service tokens on `/me/**`.
   - Server-derived capability signal (`line 96`) so the UI hides admin navigation without treating frontend visibility as a security boundary.
3. **Gateway Routes & Security Parity (`docs/design/DRG-689-admin-config-preferences.md:89,142`):**
   - Edge-only gateway predicates (`ADR-009`) under `backend/services/gateway-service/src/main/resources/application.yml` with `dev` and `jwt` mode parity.

---

## 3. Unresolved `DRG-689` Open Questions (`OQ1`..`OQ8` — `NEEDS_OWNER (drg only)`)

Copied verbatim in substance from `docs/design/DRG-689-admin-config-preferences.md:125-136`. Every row remains **strictly unresolved** awaiting `drg`:

| ID | Exact Question (`docs/design/DRG-689-admin-config-preferences.md:127-134`) | Proposed Recommendation (NOT Adopted) | Status |
| --- | --- | --- | --- |
| **`OQ1`** | Owner: a module in an existing service, or a new service (new schema needs an `ADR-008` amendment)? (`line 127`) | Module in `crm-service` (`line 53,57`) | `NEEDS_OWNER (drg only)` |
| **`OQ2`** | Which role administers tenant config: existing `Admin` or a new dedicated role? (`line 128`) | `Admin` for config; revisit per key (`line 94`) | `NEEDS_OWNER (drg only)` |
| **`OQ3`** | Tenant key: the `ADR-016` token tenant now, or `ADR-036` account-tenant (`Proposed`)? (`line 129`) | `ADR-016` token tenant (`line 110`) | `NEEDS_OWNER (drg only)` |
| **`OQ4`** | Saved filters/columns: `ADR-031` `saved_view` only, with the preference holding a default-view pointer? (`line 130`) | Yes (`lines 71-73,106`) | `NEEDS_OWNER (drg only)` |
| **`OQ5`** | Are runtime capability toggles in the first slice, and which ones? (`line 131`) | Out of the first slice; allow-list ADR/decision comes later (held flags `opencrm.jev.*`, dual-read, `opencrm.assets.*` never exposed — `line 45,119`) | `NEEDS_OWNER (drg only)` |
| **`OQ6`** | Audit: a local table, or the BC-20 audit path? (`line 132`) | Local table first (`line 101`) | `NEEDS_OWNER (drg only)` |
| **`OQ7`** | Preference payload cap and versioning? (`line 133`) | e.g., 16 KiB per namespace, integer `schema_version`, reject unknown versions (`line 65-66`) | `NEEDS_OWNER (drg only)` |
| **`OQ8`** | Notification defaults: no notification service was found on `main`. Store the defaults only? (`line 134`) | Store only; no delivery | `NEEDS_OWNER (drg only)` |

---

## 4. Verified Frontend Shell Mount Points Ready on `27d972cc` (For Post-BE Implementation)

Once `DRG-689` BE slices 1–2 and gateway routes land, `DRG-690` (`ADMIN-FE-01`) slots cleanly into the existing Angular standalone/signals shell (zero NgRx) using the following verified mount points:

| Mount Point | Exact `27d972cc` Path & Lines | Intended `DRG-690` Integration |
| --- | --- | --- |
| **Lazy App Routes** | `frontend/apps/crm/src/app/app.routes.ts:4-115` | Add lazy routes `preferences` (any authenticated human) and `admin/config` (guarded by server-derived admin capability; fails closed on `403`) alongside `sagas` (`lines 99-105`), keeping existing shell/nav specs green. |
| **Navigation Registry** | `frontend/apps/crm/src/app/layout/nav-items.ts:3-80` | Extend `NavGroup` / `NAV_ITEMS` with capability-filtered Admin entry (rendered only when server session/capability confirms admin role) and command-palette entries (`frontend/apps/crm/src/app/layout/shell.component.ts:25-40`). |
| **Global Toolbar & Session Context** | `frontend/apps/crm/src/app/layout/toolbar.component.ts:12-45` | Surface User Preferences trigger in the global header bar backed by `SessionService` (`line 12`), without inventing client-side role assumptions. |
| **Sidebar Navigation** | `frontend/apps/crm/src/app/layout/sidebar.component.ts:12-40` | Consume filtered `NAV_SECTIONS` to render Admin navigation dynamically only for server-verified admins. |
| **Shared UI Primitives (`@frontend/shared-ui`)** | `frontend/libs/shared/ui/src/index.ts:1-21` | Reuse `PageHeaderComponent` (`line 6`), `DataTableComponent` (`line 2`, for admin audit history table), `StatusBadgeComponent` (`line 4`, for `tenant-enforced` / `tenant-default` / `user` source badges), `ConfirmDialogComponent` (`line 3`, for admin save/reset confirmations), and `EmptyStateComponent` (`line 5`). |

---

## 5. Recommended Action Plan (Unblocking Sequence)

1. **Owner Sign-Off (`drg`):** Record decisions for `OQ1`..`OQ8` on `docs/design/DRG-689-admin-config-preferences.md:123-136`.
2. **Reopen or Spawn `DRG-689` BE Implementation Stories:** Per `docs/design/DRG-689-admin-config-preferences.md:138-143`, implement:
   - **BE Slice 1:** `/api/v1/me/preferences` (Flyway migration + non-`CASCADE` rollback, self-only authz, schema versioning, size cap, Testcontainers IT).
   - **BE Slice 2:** `/api/v1/admin/config` (allow-listed keys, role gate, optimistic concurrency `If-Match`/`version`, append-only audit, Testcontainers IT).
   - **Gateway Wiring:** Add `/api/v1/admin/config` and `/api/v1/me/preferences` predicates in `backend/services/gateway-service/src/main/resources/application.yml` with `dev`/`jwt` parity.
3. **Execute `DRG-690` (`ADMIN-FE-01`) Against Real BE Contracts:** Implement standalone signals services/components in `frontend/apps/crm/` using `@frontend/shared-ui`, Vitest specs (`401`/`403` fail-closed + `tenant-enforced` disabled inputs + optimistic-concurrency conflict recovery), and Playwright UAT.

---

## 6. Honest Disclosures

- **Zero production code, mocked UI, schema, gateway, or ADR changes** were made in this brief.
- **Notion MCP unavailable (`HTTP 401`):** Grounded strictly in committed files at `27d972cc`.
- **GitNexus (`GITNEXUS_ABSENT` in `w03`):** Every `path:line` citation was verified programmatically against `git show 27d972cc:<path>` (`0` errors).
