# DRG-456: where do the rendered quote figures come from?

**Status:** Proposed
**Owner decision (drg):** _blank_
**Gate:** G07 if the answer adds or amends an ADR (ADR-017 D-01 call graph).

## Situation

RenderDocument prints a quote version. document-generation does not own quote data:

- ADR-017 D-01 is an allow-list of synchronous edges. document-generation to quote-service is not on it.
- The `QuoteAccepted` event carries totals only (ADR-023), and a proposal is sent before acceptance.
- DRG-454 (templates bound to a published QuoteVersion snapshot) is not on `main`.

The DRG-456 slice therefore takes the snapshot in the request body (`QuoteVersionSnapshot`). It records
`snapshotSource = CALLER_SUPPLIED` on the stored file and on `DocumentRendered`.

## Consequence of the current slice

An authenticated user of a tenant can render a document that shows any figures under any quote id attached to one of
that tenant's renditions. The hash proves the bytes did not change after rendering. It does not prove that the figures
match the quote. A rendition marked `CALLER_SUPPLIED` should not be treated as commercial evidence, and consumers of
`DocumentRendered` should not treat it as such.

## Options

| Option | Change | Cost |
|---|---|---|
| A. New edge E7: document-generation reads the quote version from quote-service | Amend ADR-017 D-01; add a published quote-version read in quote-service | Run-time dependency on quote-service |
| B. quote-service calls RenderDocument with its own snapshot | Amend ADR-017 D-01 for the opposite edge | Seller commands move to quote-service |
| C. document-generation keeps a projection built from quote events | A published event carrying the full quote version | Larger contract; no new synchronous edge |
| D. Keep caller-supplied snapshots | None | The integrity gap above stays |

**Recommendation:** A, using `/internal/v1/**` or a relayed user token as ADR-017 D-02 allows, with the snapshot shape
agreed with DRG-454. Then `snapshotSource` gains a verified value and the request body drops the figures.

## Related decisions not taken here

- Retention (DRG-313): `rendition_files` rejects UPDATE and DELETE. A purge path needs an explicit, owner-approved
  migration.
- Storage: file bytes are kept in PostgreSQL because no object store is wired in this service.
