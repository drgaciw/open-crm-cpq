# DRG-453: external buyer access to the deal room (decision brief)

**Status:** Proposed
**Owner decision (drg):** _blank_
**Date:** 2026-12-05
**Filed by:** a Claude Code session at drg's request. This is not an owner decision or approval.

## Problem

The story asks that buyers review and accept online. quote-service now has an authenticated deal room
(`/api/v1/quotes/{id}/deal-room`): share, views, comments, activity and acceptance with a single-use token.
Every route needs a verified caller who can already see the quote. A buyer outside the organization cannot
reach it.

[ADR-016](../adr/ADR-016-identity-authentication-service-trust.md) decision 1 puts external (partner or
customer) access out of scope and says it would need its own ADR. So nothing here adds an anonymous route,
a share link, an e-signature vendor or a new secret.

## What the owner has to decide

| # | Question | Options | Suggested default |
|---|----------|---------|-------------------|
| 1 | How does a buyer authenticate? | A: Microsoft Entra External ID identities. B: anonymous bearer link (the token is the credential). C: e-signature vendor hosts the acceptance. D: no buyer access; sellers record acceptance | D until an external-access ADR is accepted, then A |
| 2 | Is the acceptance token enough proof of acceptance? | A: token plus verified identity. B: token alone. C: signature required | A |
| 3 | Should `POST /api/v1/quotes/{id}/accept` (no token) stay? | A: keep for sellers. B: restrict by role. C: retire in favor of token capture | B, decided with the buyer identity model |
| 4 | Who may share a quote? An account-scoped token (`account_id`) that can see the quote can currently share it and capture acceptance | A: keep. B: sharing needs a seller role | B once roles for buyers exist |
| 5 | Comment and view retention, and whether comments may hold personal data | Needs the DRG-313 retention decision | Follow DRG-313 |

## If external access is approved, it also needs

* An ADR accepted by the owner (gate G07) and any secrets or vendor setup (gate G05).
* A gateway route and security chain for the buyer audience, with rate limits.
* A buyer-facing read model. `QuoteDto` carries internal fields and is not suitable as is.
* A delivery channel for the token. Today it is returned once to the caller who shares.

## Interim version binding

The token is bound to the quote's optimistic version and a digest of its commercial snapshot. DRG-450 adds
immutable quote versions. When that lands, the binding should move to the QuoteVersion identifier.
