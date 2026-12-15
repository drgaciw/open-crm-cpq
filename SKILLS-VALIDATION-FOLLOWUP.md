# Skills validation at next development activity

Status: deferred by owner on 2026-12-15. This is a human-readable checklist, not agent instructions or a CI change.

Shared and standalone validators both checked one README on PR #1429 with normal CI intact. Use revised Angular guidance explicitly on the next frontend task; keep Spring opt-in because the trials tied. Pin the ticket, head, skill version and evidence. Do not change Decision Service flags under this note; use its separate reactivation criteria.

- When the next normal development task starts, review which local skills and agents actually apply. Keep defaults unchanged. If comparing guidance, use identical inputs and acceptance criteria; distinguish guidance review from application tests.
- For docs CI, inspect existing workflows and derive a narrow allowlist from tracked files. Do not install or enable a new workflow just for this reminder. If a shared caller is already present, verify an eligible Markdown file produced a nonzero count on the exact PR head. A workflow-only run proves wiring only.
- Verify mixed changes still follow ordinary review and keep all required checks. Record the PR, head SHA, paths covered, results and limitations. If coverage or readiness has not been shown, leave adoption deferred.
