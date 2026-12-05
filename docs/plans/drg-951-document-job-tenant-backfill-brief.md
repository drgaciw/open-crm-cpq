# DRG-951: backfill of tenant ownership on existing document jobs

**Status:** Proposed
**Owner decision:** _(blank, drg)_
**Gate:** G04 (data change). Nothing in this brief has been run.

## Context

`V1_7__document_job_tenant.sql` adds a nullable `document_generation_jobs.tenant_id`. The migration writes no data.
New jobs take the tenant from the authenticated requester (rendition generation) or from the top-level `tenantId`
of `QuoteAccepted` (DRG-631).

## How rows with no tenant behave (until a backfill)

| Path | Behaviour for a `NULL` tenant row |
|---|---|
| Get job by id, retry | Not found, for every tenant |
| Lists by quote and by status | Never included |
| Rendition retrieval | Unchanged: it is scoped by the rendition's own tenant |
| Internal generation | Unchanged |
| Redelivered `QuoteAccepted` for the same quote | No new job; the existing row keeps no tenant |

A `NULL` tenant is never treated as "any tenant". Rows keep arriving without one when a `QuoteAccepted` event has no
usable `tenantId`: payloads written before DRG-631 that are relayed later, and quotes with no tenant. Rows written by
an old instance during a rolling deployment also have none.

The tenant value is the interim Entra `tid` (DRG-631, DRG-632, ADR-036), not a verified customer tenant.

## Proposed backfill

**Step 1, rendition jobs (recommended).** The source is in the same schema and exact:
`document_renditions.job_id` is unique and `document_renditions.tenant_id` is required.

```sql
UPDATE document_generation_jobs j
   SET tenant_id = r.tenant_id
  FROM document_renditions r
 WHERE r.job_id = j.id
   AND j.tenant_id IS NULL;
```

**Step 2, jobs created from `QuoteAccepted`.** Their only owner source is quote-service (`quotes.tenant_id`), which is
another service's schema. Proposed: quote-service's owner exports `(quote reference, tenant_id)` for the quote
references on the remaining rows, and the update is applied from that reviewed list. `job.quote_id` holds the quote
UUID, or the quote number when a quote had no UUID. Leave a row without a tenant when the reference matches no quote,
more than one quote, or a quote with no tenant. Do not infer a tenant from `customer_id`, and do not assign a default
tenant.

**Before and after:** count rows with `tenant_id IS NULL`, split by whether a rendition exists. Keep the list of ids
changed, so that the change can be reverted by setting those ids back to `NULL`.

## Questions for drg

1. Run step 1?
2. Run step 2, or leave quote-event jobs unreachable through the API?
3. Should `tenant_id` later become `NOT NULL`? Not proposed here: it would need both steps and a rule for events that
   carry no tenant.
