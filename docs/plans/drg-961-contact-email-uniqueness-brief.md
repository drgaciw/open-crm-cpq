# DRG-961 slice D: contact email uniqueness decision brief

Status: **Proposed.** Owner decision: ______ (blank, for drg). No behaviour is changed by this brief.

## Facts (origin/main, static read)

- Create and update refuse a second active contact with the same email, case-insensitive, across the whole database:
  `ContactService.create` and `update` (`existsByEmailIgnoreCaseAndDeletedFalse`), and the fact ledger's email column
  (`JpaRecordFieldAccess`, `requireUniqueEmail`). The error names the email and answers `CONTACT_EMAIL_EXISTS`.
- There is no database unique constraint, only a plain index (`idx_contact_email`), so the rule is application-level
  and racy under concurrent creates.
- crm-service has no tenant column on contacts, so "global" means all callers of the deployment. Issue finding G9
  (Low per-deployment, Medium multi-tenant): the message confirms that an email exists to any caller with the new
  commercial role.
- Under the "roles only" ruling, role-less callers are now refused before reaching this check (PR #1277), so the
  disclosure is limited to commercial-role users.

## Options

| Option | Effect | Cost |
| --- | --- | --- |
| A. Keep as is | Duplicate emails stay refused; message names the email | None. Residual disclosure to commercial roles only |
| B. Change the message | Same rule, generic message (no email echoed, same code) | Small code and test change; no data change |
| C. Scope uniqueness | Unique per organization (or per owner/tenant) instead of global | Needs a scoping model, which the ruling dropped; a migration with a partial unique index and a duplicate scan (G04 for any data fix); fact-ledger path changes too |

Recommendation (not a decision): **A or B**. B costs little and removes the echo. C conflicts with "no account or owner
scoping" and should wait for a future isolation decision.

## Not changed

No code, migration or data. Fact ledger needs nothing beyond the role gates in #1277 under the ruling (the owner or
account rule in AC-5 was dropped).
