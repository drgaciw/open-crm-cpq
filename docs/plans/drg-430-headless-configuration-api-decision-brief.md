# DRG-430 — [BC-02-07] Headless configuration API — Decision brief

**Status:** Proposed
**Story:** DRG-430 (BC-02-07, `IConfigure`). Related: DRG-424, DRG-428, DRG-429, DRG-950, DRG-427 (PR #1264), DRG-426 (PR #1261).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `a7d82cc0`. Docs only: no code, schema, flag or workflow changes.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

## 1. Summary

AC1 is met on `main` and AC2 is partly met. AC3 cannot be met without an owner decision, because the repo has
no schema registry. A loop lane stopped before writing code, so it would not guess at the AC3 target or at a
behaviour change on live routes. Verdicts below; the questions that unblock the rest are in section 4.

## 2. AC verdicts against `main`

| AC | Verdict | Evidence |
|---|---|---|
| AC1 Same session semantics across channels | Met | One REST surface, `ConfigurationSessionController` (`@RequestMapping("/api/v1/configurations")`, line 23), with start, reconfigure, compare, get, list, select, unselect, validate, complete, freeze and cancel (lines 36-137). No endpoint takes a channel parameter, so web, partner portal and CRM UI all hit the same code. Session ownership is the authenticated caller (`CurrentActor`) and the tenant is the `tid` claim (`ConfigurationSessionTenantResolver`, `ConfigurationSessionService` line 81). |
| AC2 Auth via BC-19 claims | Partly met | The shared chain requires a valid token on `/api/v1/**` (`OpenCrmSecurityAutoConfiguration` line 104), tenant scoping and owner-only mutation are in place (DRG-950, `ConfigurationSessionAccessTest`), and `SecurityBaselineTest` covers the chain. Gap: no `@PreAuthorize` role gate on any route in this service, so any authenticated token can start a session. |
| AC3 OpenAPI spec published to the schema registry | Not met, blocked | springdoc already generates a `configuration` group over `/api/v1/**` (`OpenApiConfig`). There is no schema registry in the tree: ADR-018 option E defers one "until external consumers exist", and ADR-010 option D rejects it. Nothing defines where "published" means. |

## 3. Why no code

- AC3 needs a target and a trigger that no ADR defines (OQ-430-1).
- Role-gating the existing routes changes behaviour for every current caller (frontend, partner channel, any
  role-less token). The "roles only" ruling covered new endpoints. It is not recorded as covering existing
  ones (OQ-430-2). It would also touch the controller that PR #1264 edits.
- Per-channel semantics beyond AC1 (rate limits, channel tags) are not in the ACs and are not proposed.

## 4. Decisions needed

**OQ-430-1 (AC3 target).** What does "published to the schema registry" mean here?
- A. Commit a generated OpenAPI snapshot under `docs/api/` and gate it with a contract test that fails on drift. No new infrastructure. Proposed default.
- B. Stand up a registry. Reverses ADR-018 option E; needs an ADR.
- C. Mark AC3 deferred until there is an external consumer, as ADR-018 says.

**OQ-430-2 (AC2 role gates on existing routes).** Gate all `/api/v1/configurations/**` routes with the DRG-427 set
(`ROLE_CPQ_USER`, `ROLE_DEAL_DESK`, `ROLE_SALES_VP`, `ROLE_CFO`), roles only, no account or owner claim?
- A. Yes, as one change after #1264 merges, with a role-less 403 test per route. Proposed default.
- B. Not yet; only new routes carry gates.

Check first that real user tokens carry one of those roles on every channel, since a gap would lock callers out.

**OQ-430-3 (channel identity).** Should the spec declare an `X-Channel` header or similar? Proposed default: no.

## 5. Proposed slice once decided

With OQ-430-1 = A and OQ-430-2 = A: one PR with (1) a class-level role gate plus a MockMvc test that a role-less
token gets 403 on each route and a cross-tenant id gets 404, (2) the generated snapshot plus a drift test. No
migration. No new endpoint. It must merge after #1264.

## 6. Out of scope

Constraint model, versions, cardinality, range and ExplainViolation stay with DRG-426 (#1261). A second rules
engine and full SpEL stay held.
