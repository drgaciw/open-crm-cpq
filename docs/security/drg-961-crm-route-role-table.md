# DRG-961 crm-service route role table (slice A)

Status: **Proposed. Role mapping awaits drg's confirmation.** Owner ruling 2026-12-06: roles only. Role checks are
the access control; there is no account or owner scoping, no `account_id` claim, and tenant scoping is unchanged.
Cross-tenant or hidden resources answer 404 (existing behaviour, and the audit search below); a caller with no or the
wrong role answers 403 from the chain; no token answers 401.

Existing ADR-016 app roles only. Gate: `backend/services/crm-service/src/main/java/com/opencrm/crm/config/CrmSecurityConfiguration.java`
(an `OpenCrmSecurityCustomizer`, first-match rules).

| Route class | Allowed roles | Refused |
| --- | --- | --- |
| Leads, deals (incl. buying roles, recommended products, pipeline), contacts, organizations (incl. contacts, hierarchy, segment), activities, guided sessions, saved views | `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin` | no role, `Internal.Invoke`, `InstalledBase.Read`, app-only tokens without a role |
| Fact ledger (propose, list, accept, dismiss under contacts and organizations) | same commercial roles | same |
| Duplicate candidates (organizations and contacts), merge (held) | the commercial roles and `SalesOps.AccountMerge` (the role the in-service check requires); the in-service check still runs after the gate and the holds (503/403) are unchanged. `SalesOps.AccountMerge` admits no other route | no role, `Internal.Invoke`, `InstalledBase.Read`, app-only tokens |
| Playbook reads | commercial roles | same |
| Playbook writes (create, update, steps) | `Admin` | all others |
| Field definitions: reads and record field values (PUT/DELETE `/{id}/values`) | commercial roles | same |
| Field-definition administration (create, update, archive, options) | `Admin` | all others |
| Territory rules and assignment (held, 503 behind the gate) | `Admin` | all others |
| Segment read `GET /api/v1/organizations/{id}/segment` (held, 503) | commercial roles. Owner decision F3: it is the v1 GetSegment read that downstream consumers call, so it stays with the other record reads while territory rules and assignment (writes) are Admin | same |
| Audit search `GET /api/v1/audit-entries` | `Admin`; tenant is taken from the token `tid`. A different `tenantId` parameter, or a token without `tid`, answers 404 | all others |
| Retention and legal holds | `Admin` (existing rule, `RetentionSecurityConfiguration`, unchanged) | all others |

Holds: none lifted. Territory, merge, duplicate-candidate, hierarchy, field-definition and saved-view routes keep
their 503/403/404 behaviour; the role check now runs ahead of it. In `dev` mode the chain permits everything, as for
every other API.

Machine identities: no service calls crm-service routes over HTTP today (searched `services/*/src/main`), so
`Internal.Invoke` is not admitted on user routes. Kafka consumers are unaffected. If a caller appears, it needs an
explicit decision.

Owner questions this proposal depends on: (1) is the commercial set right, notably `Admin` also as a seller and
`CFO`/`DealDesk` in CRM; (2) should playbook writes be `Admin` only or also `SalesVP`; (3) audit search `Admin` only;
(4) is a `CPQ.User`-less user (other roles only) correctly refused? Not covered here: owner recording (slice B),
contact-email uniqueness (slice D).
