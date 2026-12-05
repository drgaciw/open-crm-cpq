# DRG-519 — Scoped machine API keys: ADR-016 machine-principal amendment (decision brief)

**Status:** Proposed. Not an owner decision or approval.
**Owner decision:** _(blank: drg, with the Architect pane copied)_
**Issue:** [DRG-519](https://linear.app/drgamtd-workspace/issue/DRG-519/bc-19-05-scoped-machine-api-keys) ([BC-19-05]), parent DRG-278 (BC-19 Identity)
**Gate on the issue:** "Do not start until: ADR-016 amendment note". Human gate **G07** (ADR acceptance). Provisioning any real key is gate **G05** (secrets).
**Depends on:** BC-19-03 / DRG-307 (Done, #992): `authorization-service` with `Authorize(principal, action, resource)`.
**Verified against:** `origin/main` @ `976662c3` (2026-12-05).

## Why this is a brief and not code

The story's fourth acceptance criterion is the gate: ADR-016 needs a short amendment that adds a machine principal type. ADR-016 is Accepted, and today it knows exactly two callers. Adding a third, and a credential that is not an Entra token, changes the trust model that every service relies on. A loop lane must not decide that, so no code is written here. This brief sets out the choice, the facts on `main`, and a draft of the amendment note for drg to accept, change or reject.

## AC status on `origin/main`

| AC | Status | Evidence |
|----|--------|----------|
| 1. Keys shown once, stored hashed, prefixed, expiring, revocable, rate-limited | **Not met.** No API-key model, table or filter exists anywhere in `backend/`. | `git grep -i "apikey\|api key" origin/main -- backend` finds only LLM/NVD provider keys. Capability matrix row 21 records it as **Gap**: `docs/plans/trycompai-crm-capability-matrix-cc1.md:32` |
| 2. Scopes map to BC-19-03 permissions; a key never exceeds its creator | **Not met.** The permission model it must map to exists. | `AuthorizationController` `GET /internal/v1/authorization/authorize`: `backend/services/authorization-service/src/main/java/com/opencrm/authorization/controller/AuthorizationController.java:38,67` |
| 3. Gateway calls carry a machine actor, recorded in audit | **Not met.** `Caller` is sealed to two kinds. | `backend/libs/security/src/main/java/com/opencrm/security/Caller.java:11` (`permits Caller.User, Caller.Service`), `:31`, `:38` |
| 4. Amendment note to ADR-016 (machine principal type) | **Not met.** ADR-016 has no machine-principal section. | `docs/adr/ADR-016-identity-authentication-service-trust.md:58-67` (decisions 5 and 6 cover only user relay and client-credentials service identity) |

## Facts on `main` that constrain the design

1. **Services trust only verified JWTs.** Every service validates the Entra token itself (ADR-016 decision 4). A header that names an actor is stripped at the gateway: `IdentityRelayFilter` drops `X-User-*`, `X-Actor*`, `X-Auth-*` and similar (`backend/services/gateway-service/src/main/java/com/opencrm/gateway/security/IdentityRelayFilter.java:43-49`). ADR-016 rejected "gateway-trust via a shared header" as Option B (`ADR-016…md:87`).
2. **The gateway already has a bearer lane for agents.** Agents and ai-service send `Authorization: Bearer <Entra token>` and the gateway validates it like a service does (`backend/services/gateway-service/src/main/java/com/opencrm/gateway/config/SecurityConfig.java:58-59,116`). An Entra client-credentials token arrives downstream as `Caller.Service` = `service:<client-id>`.
3. **Two role systems coexist.** Entra app roles (`ROLE_*`) gate approvals; the DB-backed catalog in `authorization-service` is queried by `Authorize` but no domain service calls it yet (DRG-307 PR #992, "Additive, not a retrofit"). So "a key can never exceed its creator's permissions" can only be checked against the BC-19-03 catalog, and that catalog does not yet guard any endpoint.
4. **Rate limiting keys on the principal name or the client IP** (`backend/services/gateway-service/src/main/java/com/opencrm/gateway/config/RateLimitingConfig.java:25-29`). A machine principal would get its own bucket only if its principal name is distinct (for example `apikey:<prefix>`).
5. **There is no tenant model.** No service has a `tenant_id` on its domain tables; "tenant admin" in the story means the deployment's admin.
6. **Background work is attributed to the service** and the security context is not propagated to consumers (`ADR-016…md:396`). A machine actor would need the same rule.

## Options

### A. No app-managed keys: one Entra app registration per integration (client credentials)

An integration or agent gets its own Entra app registration and calls the bearer lane. It is already `Caller.Service`; scopes become BC-19-03 role assignments to `service:<client-id>` (DRG-307 already lets `AssignRole` target `service:<client-id>`).

- **For:** no new credential type, no hashing or key store, no second issuer. Fits ADR-016 as written; the amendment is a clarification only. Rotation, expiry and revocation are Entra's.
- **Against:** "shown once, prefixed, revocable by a tenant admin in the app" is not met; an admin needs Entra rights to create one. Every integration is an Entra object, which is G05 provisioning each time. AC 3's "machine actor" is the existing service actor, not a distinct type.

### B. App-managed opaque keys, verified at the gateway, exchanged for a gateway-minted short-lived JWT

The gateway accepts `Authorization: ApiKey <prefix>.<secret>`, looks the key up by prefix, compares a hash in constant time, then mints a short-lived (for example 5 minute) JWT signed by a gateway key, with `sub=apikey:<id>`, `actor_type=machine`, `created_by=<oid>` and the key's scopes. Services add that issuer as a second trusted issuer and map it to a new `Caller.Machine`.

- **For:** meets AC 1 to 3 as written; services keep validating a signed token, so no header trust. The machine actor is distinct in audit.
- **Against:** a second token issuer and a signing key that must be provisioned and rotated (G05). Every service's decoder must accept two issuers, which touches `libs/security` and every chain (HIGH blast radius). The gateway becomes an STS, which ADR-016 did not intend.

### C. App-managed opaque keys, verified at the gateway, gateway calls downstream with its own client-credentials token plus a signed actor assertion

- **Against:** this is close to Option B (rejected in ADR-016) unless the assertion is itself a signed token, at which point it is Option B. **Not recommended.**

### D. App-managed keys verified in `authorization-service`, gateway asks it per request (introspection), then relays a gateway client-credentials token with the key id as data

- **For:** keys, hashing and scopes live next to the permission catalog; the gateway caches introspection results.
- **Against:** downstream still sees the gateway's service identity, so the machine actor reaches services only as data; actor integrity (decision 6) would need a new rule. Adds a network hop on every machine call.

## Recommendation (for drg to accept or change)

**Option A now, with Option B as the documented path if a self-service key UI is required.** A keeps ADR-016's trust model intact and needs only a clarifying note. B is the only option that meets every AC as worded, but it adds a second issuer to every service, which is an ADR-level change in its own right and should not be slipped in under an amendment note.

If drg picks B, the security requirements below apply and the build splits into three stories: (1) key store and admin API in `authorization-service`; (2) gateway `ApiKey` lane and token minting; (3) `libs/security` second issuer and `Caller.Machine`, with the fitness tests updated.

## Draft amendment note for ADR-016 (only if accepted)

> **Amendment (DRG-519, YYYY-MM-DD): machine principals.** A third caller kind, the machine principal, is an integration or agent acting under credentials a person in this deployment created. Its actor id is `machine:<key-id>`; it is never a user and never a service. It reaches domain services only inside a token the services verify (decision 4), never as a header. Its permissions are BC-19-03 grants and are a subset of its creator's at creation time and at every use. Actor fields record `machine:<key-id>`, and audit also records the creator. Rate limits key on the machine id. [Option A: machine principals are Entra app registrations and appear as `service:<client-id>`; no new issuer.] [Option B: the gateway issues short-lived tokens for them under a second trusted issuer; see ADR-0xx.]

## Security requirements any implementation must meet (Option B or D)

- Key format `ocrm_<env>_<prefix>.<secret>`; the secret is at least 256 bits from `SecureRandom`; the full key is returned once in the create response and never logged.
- Store only the prefix (for lookup) and a hash of the secret. The secret is high-entropy, so SHA-256 (or HMAC-SHA-256 with a server pepper, which is G05) is enough; a password KDF is not needed. Compare with `MessageDigest.isEqual`.
- Expiry is mandatory (`expires_at` not null, maximum set by policy); revocation sets `revoked_at` and takes effect within the cache TTL, evicted after commit as DRG-307 does.
- Scopes are BC-19-03 `(action, resource)` pairs. Enforce server-side at creation (subset of the creator's effective permissions) **and** at use (intersection with the creator's current permissions, so a demoted creator demotes the key).
- Rate-limit bucket per key; failed-auth attempts limited per IP and per prefix.
- Fixture keys in tests only, generated at test time.

## Open questions for drg (and the Architect)

1. Option A, B or D? Is a self-service key UI a requirement, or is "an integration gets an Entra app registration" acceptable?
2. If B: who owns the signing key and its rotation (G05), and is a second issuer acceptable in every service (`libs/security` change, HIGH blast radius)?
3. "A key never exceeds its creator": checked at creation only, or also at use (recommended: both)? What happens to a key when its creator leaves: revoke, or suspend until reassigned?
4. Since no domain endpoint calls `Authorize` yet (DRG-307 follow-up), scopes enforce nothing until that retrofit lands. Should DRG-519 wait for it, or ship keys limited to the endpoints that already check `Authorize`?
5. Maximum key lifetime, and whether keys may be created for `service:` principals or only by people.

## What is not in this PR

No code, no migration, no configuration, no secrets, no ADR edit. ADR-016 itself is unchanged until drg accepts an option (G07).
