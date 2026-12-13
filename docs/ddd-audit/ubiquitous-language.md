# Ubiquitous language

| Business term | Local representation | Translation rule |
|---|---|---|
| Account | CRM Organization | Its public UUID is AccountId. Numeric organization IDs stay local to legacy CRM routes. [Identity decision](../plans/drg-481-account-contact-aggregates.md) |
| Opportunity | CRM Deal and /api/v1/deals | Preserve the deployed name at the boundary. A WON Opportunity records the accepted quote identity and frozen base amount. |
| Accepted quote | QuoteAccepted event | A completed sale decision from Quote. An approval grants authority to proceed and is a different fact. |
| Approval | Approval Routing ApprovalRequest | Quote's legacy ApprovalRequest and projected approval state are distinct representations. Routing owns decisions. |
| Product | Product definition and PricingProduct projection | Only the catalog defines the product. Pricing uses local commercial inputs. |
| Price | Effective book or cost entry, calculated unit price, extended line amount | Date, currency, unit and quantity matter. A list price alone cannot reconstruct a commercial snapshot. |
| MRR, ARR and exit ARR | Monthly recurring revenue, annualized opening and closing run rates | The first rate and final rate differ for the ramp fixture. Missing exit ARR cannot silently become zero. |
| TCV and ACV | Total contract value and annual contract value | ACV depends on the selected metric policy. Record version, term and rounding. |
| Order | Submitted delivery commitment | Order lines retain the source quote line identity. Opening totals and full-term values have different meanings. |
| Contract line, Subscription, Asset | Contractual terms, recurring schedule and installed item | Link identities explicitly. Each has its own lifecycle. Existing asset write holds continue to apply. |
| Event, command, reply | Committed fact, requested action, correlated result | A topic, a command UUID and an inbox key serve different purposes. Consumers preserve one business effect on replay. |
| Advisory proposal | Agent suggestion or CRM fact candidate | The owning service decides what is accepted. |
