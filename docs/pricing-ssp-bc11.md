# BC-03-21 → BC-11: standalone selling price basis (T29)

Proposed handoff for [DRG-1061](https://linear.app/drgamtd-workspace/issue/DRG-1061).
Agree this contract with [obligation identification](https://linear.app/drgamtd-workspace/issue/DRG-477)
and [allocation](https://linear.app/drgamtd-workspace/issue/DRG-478) before enabling it.
Pricing supplies one SSP per requested obligation unit. BC-11 identifies obligations, handles
quantities, retains accepted evidence and owns all allocation, rounding, posting and retry controls.
Pricing never reads or writes a list price, negotiated amount, cost or settlement here.

## Finance release

`opencrm.pricing.ssp.enabled` defaults to `false` (no resolver or controller). The catalogue is
empty by default. Supply the **complete** archive of releases in controlled deployment configuration;
there is no write endpoint. Example external configuration, for illustration only:

```yaml
opencrm:
  pricing:
    ssp:
      enabled: false
      releases:
        - tenant-id: aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa
          version: v1
          finance-approved: true
          approval-ref: FIN-1
          entries:
            - product-external-id: license
              unit: seat
              currency-code: USD
              segment: enterprise
              valid-from: 2026-01-01
              valid-to: 2026-12-31
              ssp: "600.00"
              source: study-A
            - product-external-id: support
              unit: year
              currency-code: USD
              valid-from: 2026-01-01
              ssp: "400.00"
              source: study-B
```

Finance approval is upstream, not granted by this API. Only publish approved versions through
existing release controls; retain the approval record and source outside Pricing. Use opaque
references, not personal data. Append a new version for corrections, **never replace or remove**
an accepted version. Distribute the same archive to all replicas before using a new pin.
Approval is release-wide: all rows inherit that version and approval reference. Unapproved
releases cannot match. Invalid keys, inverted dates, missing approval evidence on an approved
release, and non-positive or fractional-minor-unit amounts fail configuration binding.

## Read-only batch

`POST /api/v1/pricing/ssp/resolve` uses a body for the ordered batch. Use a verified JWT with
`tid` and `CFO`, `Admin` or `Internal.Invoke` (BC-11 service). No tenant selector in the DTO.
The only authoritative tenant is the token claim. Missing or blank `tid` gives 403 `TENANT_REQUIRED`.

```json
{
  "contractId": "C1",
  "revision": 0,
  "currencyCode": "USD",
  "inputs": {
    "version": "v1",
    "asOfDate": "2026-01-01",
    "obligations": [
      {"obligationId":"o1","productExternalId":"license","unit":"seat","segment":"enterprise"},
      {"obligationId":"o2","productExternalId":"support","unit":"year"}
    ]
  }
}
```

`SspRequest` requires an explicit version, date, single uppercase currency and 1–1000 obligations
with unique IDs. Product, unit, currency and segment must match exactly. Omitted/null segment
matches only unsegmented rows. Effective dates are inclusive; absent `validTo` is open-ended.
There is no latest-version, current-date, generic-segment, FX or commercial-price fallback.

200 `ApiResponse<SspBasis>`: `data` carries `contractId`, `revision`, `currencyCode`, `asOfDate`,
`approvalRef`, `basisId`, `originalBasisId` (null for revision zero) and `lines` in request order.
Each line echoes `obligationId`, `productExternalId`, `unit`, `segment` and supplies `ssp`
(decimal in major units; parse exactly), `source`, `version`, `validFrom`, `validTo`.
T29 returns **600.00 USD** and **400.00 USD**. For a **900.00 USD** transaction the expected
BC-11 shares are **540.00 USD** and **360.00 USD**. These shares are not response fields.

## Acceptance, replay and holds

1. For revision zero omit `original`. BC-11 must store the ordered request and successful `data`
   atomically with acceptance. The opaque `basisId` is a SHA-256 fingerprint of tenant, contract,
   revision, original link, currency, date, approval reference and every resolved line. It detects
   changes; it is not a signature or proof of acceptance. Ignore the envelope timestamp for replay.
2. For accepted replay, resubmit the same request with `expectedBasisId` set to the stored `basisId`.
   Pricing performs no writes. Repeated reads cannot post a settlement. BC-11 must independently
   prevent duplicate posting; do not treat a fresh resolution as an accepted replay.
3. For [revisions](https://linear.app/drgamtd-workspace/issue/DRG-480) use `revision > 0` with the
   same contract and currency. Supply current `inputs` and
   `original: {basisId, inputs, currencyCode}` from **revision zero** (`original.currencyCode` is
   optional for legacy callers and must be an uppercase three-letter ISO code when supplied).
   Pricing verifies the revision-zero fingerprint against the current tenant's approved original
   release, same contract and original inputs before returning `originalBasisId` or classifying a
   currency change. When a legacy request omits `original.currencyCode`, Pricing probes only other
   currencies in that tenant's approved original release (no FX, alternate amounts, partial lines
   or cross-tenant search). Retain both sets of evidence.
4. On **any** failure withhold the whole allocation. HTTP 409 `FINANCE_SSP_MISSING` (including
   unavailable release), `FINANCE_SSP_AMBIGUOUS` (multiple releases or effective rows, even for
   identical amounts), `FINANCE_SSP_CURRENCY_CHANGE` (verified revision-zero basis in a different
   currency than the revision, whether the new currency exists in the original release or is
   absent) or `FINANCE_SSP_BASIS_MISMATCH` (bad link, tampered pin or replay drift) requires
   Finance review. No partial lines or candidate values are returned. An obligation index in the
   message is zero-based. Correct malformed JSON (400) or invalid inputs (422) before retrying.

No connection to [price books](https://linear.app/drgamtd-workspace/issue/DRG-431) or BC-11 is
assumed. End-to-end allocation, revision accounting and settlement idempotency remain integration gates.
