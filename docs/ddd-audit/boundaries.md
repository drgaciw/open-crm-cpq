# Executable aggregate boundaries

Run the fast check and the in-memory mutation tests from the repository root with Python 3.10 or newer.

```bash
python3 -B scripts/ddd/boundaries.py
python3 -B -m unittest discover -s scripts/ddd
```

The check inspects 20 selected JPA entity mappings and their 20 primary Spring Data repositories across contract-asset-management, quote-service and approval-routing. It rejects additional mappings or repository owners of the protected models, missing owners and direct service-to-service Java or Maven dependencies between those three modules. Each failure identifies the source and dependency to review.

## Lifecycle ownership

| Model | Ownership and reference rule |
| --- | --- |
| Installed asset | Asset, its history and scheduled lifecycle changes live in the CAM asset package. Contract line, subscription and amendment references are scalar identifiers. Asset placement remains open under DRG-561. |
| Subscription | Subscription and rate period persist separately. Contract and contract line references stay UUIDs. |
| Contract and amendment | ContractHeader and ContractLine use contract identifiers. AmendmentDocument, its lines, revisions, events and application records retain separate tables. No JPA relationship cascades across these boundaries. |
| Quote | Quote owns its lines and each line owns its ramp steps with cascade and orphan removal. Children point back to their parents. Approval state and submission identity are projection fields on Quote. |
| Approval | The routing service owns decisions. Its ApprovalRequest carries a String quote ID. Quote-service retains a distinct legacy ApprovalRequest with a Long quote ID. The two tables share a name in separate schemas. |

## Existing collaboration exceptions

The allowlists in [boundaries.py](../../scripts/ddd/boundaries.py) pin source and target types. Review changes against the owning workflow before expanding an exception.

- CAM's AssetActivation consumes Subscription and SubscriptionRatePeriod. AssetChangeApply consumes Subscription and ApplyLine. InstalledBaseReadScope reads Subscription. AssetLifecycleDueJob and AssetLifecycleDueRunner depend on AssetLifecycleReadiness. In the reverse direction, AcceptedQuoteSubscriptionService calls AssetActivation. DocumentApplyOrchestrator and DocumentBlockedUnitRecoveryService call AssetChangeApply. These ten edges allow existing workflows while preventing new asset imports of contract repositories or callers taking an asset repository directly.
- Quote-service's BFFs, policy and visibility checks, version facts, reconciliation and tier suggestions already use selected Quote models or repositories. ApprovalProjectionWriter has a pre-existing quote-package wildcard import. ApprovalProjectionRepository declares a read-only Spring Data query over Quote. EvidenceChainService consumes ApprovalService. QuoteVisibility and wire DTOs remain available to callers.
- Only ApprovalService may consume the legacy local ApprovalRequestRepository. Its five existing lookup method names are enumerated. Tests reject direct writes and additional consumers. The tenant-scoped historical queries and [ADR-005](../adr/ADR-005-approvals-legacy-dual-read.md) dual-read setting are unchanged.

These checks match source declarations, explicit Java references and annotations. They cannot resolve every alias, wildcard, generated class, dynamic query, dirty-checked mutation or transitive dependency. They do not prove runtime authorization, event consistency or transaction isolation. See the [database audit](../architecture-audit/database.md) for live PostgreSQL evidence and known cross-schema dependencies.
