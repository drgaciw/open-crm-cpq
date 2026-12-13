# Synchronous HTTP dependencies

[The machine-readable inventory](http.json) resolves 44 HTTP operations from 20 bound client fields across 12 directed service pairs. All 44 map to a provider method. Five go through the gateway. The inventory also records 17 Spring handlers under `/internal/v1` including handlers without a service caller. Source paths in the inventory are relative to `backend/services`.

## Reproduce and review

Run from the repository root with Python 3. No network, credentials, build or running applications are needed.

```sh
python3 -B -m unittest discover -s scripts/architecture -p 'http*_test.py'
python3 scripts/architecture/http_inventory.py
```

The check fails on unclassified clients, unresolved paths or providers, query-name mismatches, missing authentication wiring or timeouts, wrong default ports, and differences from the checked-in JSON. For a planned change, update the binding or parser where necessary, run with `--write`, then inspect the diff and rerun both commands. A baseline change records the implementation. Follow [ADR-017 D-01](../adr/ADR-017-synchronous-inter-service-communication.md) for approval of new edges. The inventory does not amend the ADR.

## D-01 discrepancies

Six pairs appear outside the accepted table. A default URL only establishes a possible dependency. It does not establish that a feature is enabled or a particular request traverses the edge.

| Caller → target | Operations | Activation and purpose |
|---|---:|---|
| approval-routing → quote-service | 2 | Amendment fact lookup selects numeric ID or quote number. |
| approval-routing → contract-asset-management | 1 | The same lookup reads a schedule only for an amendment. |
| quote-service → contract-asset-management | 5 | Subscription ownership, internal and event-driven schedule reads, installed assets, and renewal policies depend on the caller and workflow. |
| crm-service → configuration-engine | 2 | Guided selling records intent locally while `opencrm.configuration.base-url` is blank. A configured URL enables session creation and selections. |
| contract-asset-management → approval-routing | 1 | Approval verification returns unavailable while `opencrm.services.approval-routing.url` is blank. |
| pricing-service → approval-routing | 1 | Same URL condition, with revision and pricing digest parameters. |

The graph of nonblank default URLs contains one possible cycle, approval-routing → quote-service → approval-routing. Including configurable verifiers adds three cycles. Approval-routing can return to itself through contract-asset-management, through quote-service then contract-asset-management, or through quote-service then pricing-service. These are service dependencies. The source scan does not establish recursive execution or deadlocks. A useful follow-up is tracing the amendment fact and approval requests under an isolated tenant before deciding whether to amend D-01 or remove a callback. Order-service has no discovered synchronous client.

The six existing pairs also need path-level review.

| ADR pair | Operations | Current differences |
|---|---:|---|
| E1 quote → pricing | 4 | Includes continuation evaluation and audit reads. The inventory includes the declared simulate method regardless of use. |
| E2 quote → configuration-engine | 1 | Internal evaluate with service identity. |
| E3 quote → approval-routing | 17 | Service identity for submissions, matrix submission and amendment operations. User relay for standard decisions, history, comments, escalations, inbox, policy checks and exceptions. |
| E4 pricing → pricebook | 2 | Includes as-of resolution. Its dedicated override now falls back to the shared pricebook URL on port 8089. The former port 8083 belonged to product-service. |
| E5 configuration-engine → product | 3 | Includes product and bundle ownership checks alongside the rule read. |
| E6 ai-service → gateway | 5 | The three ratified tool paths coexist with two extra fact proposals to CRM. Enrichment checks tenant enablement. Review those two paths separately under D-07. |

## Transport findings

- D-02 needs review for service-token calls on public-style paths. Examples include approval submissions, amendment decisions, approval verification and the event-driven quote subscription schedule read. The verification endpoint contains `internal` after `/api/v1/approvals`. Its role rules live in `ApprovalRoutingRoleSecurityConfiguration`. The scanner records the configured interceptor. `OutboundAuth` may fall back to a service token when relaying without a current user. Both verifiers and the as-of client obtain the interceptor through an optional provider. Real token issuance and receiver permissions need independent validation.
- D-03 sets 5-second connect and 30-second read defaults. Guided selling and batch price-book resolution now use `ServiceHttp`. The two verifiers and as-of client use 2/3 seconds. Fact proposals use 5/15 seconds. Reconcile these exceptions with D-03.
- D-04, D-05 and D-08 remain incomplete. The scan found no explicit retry or breaker markers in the bound clients or factories. The quote approval submit client conditionally forwards an idempotency key. Approval and rejection calls have no such header. Do not infer safe replay from the presence of a single header. Enrichment classifies transient failures for task-level handling separately.
- D-06 still varies by call. For example, standard approval submit maps a transport failure to 502 while amendment evaluate-and-submit maps it to 503. Normalizing those responses requires checking their consumers first.

## Evidence limits

The parser targets the repository's current RestClient idioms, including helper calls, URI builders, conditional path literals and the two amendment decision suffixes. It compares public routes to committed service OpenAPI operations, checks default gateway routing for the discovered AI calls, and extracts internal annotations and signatures directly.

The [backend unit stage](README.md#reproduce-from-the-repository-root) verifies the compiled provider schemas, including nested DTO fields, against the committed snapshots. `test_architecture.py` matches the internal provider, verb, path and operation ID to the source inventory. These checks do not verify arbitrary consumer serialization, runtime traffic, library retries, deployed timeouts, status semantics or authorization success.

The cycle calculation counts the gateway as the immediate hop. External Azure, OpenRouter and Jev adapters, library token acquisition, Kafka, gRPC, tests and browser traffic are outside the service-client count.
