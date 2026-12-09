# Clear the VS Code Problems panel

## Target and baseline

Clear every error and warning in the active open-crm-cpq workspace, including project, production and test diagnostics. Keep Java null analysis enabled and preserve runtime contracts. Treat the live Problems panel as the acceptance check.

The December 5 saved Eclipse marker files for 17 named Maven projects contain **1,211 diagnostics: 51 errors and 1,160 warnings**. These are historical Java-project counts. Later incremental marker journals, the Java language server’s default project and other diagnostic providers can change the live total. The December 7 screenshot shows a rounded count. The SelectionEngine comparator has already been repaired in the active checkout and verified with the IDE’s Eclipse compiler.

| Saved signal | Count | First action |
|---|---:|---|
| Errors in pricing / configuration / AI / quote | 47 / 2 / 1 / 1 | Reproduce the build or import failure before editing consumers |
| Unchecked receiver nullness in method references, JDT 67109822 | 611 | Pilot verified, behavior-preserving fixes in audit and AI |
| Deprecated type, JDT 16777221 | 168 | Inventory PostgreSQLContainer uses and check the pinned Testcontainers API |
| Unused import, JDT 268435844 | 122 | Organize imports only in affected files |
| Resource leak / potential null access | 42 / 37 | Review ownership and null paths before mechanical cleanup |
| Other warnings | Remainder | Classify generics, deprecated methods, unused values and all residual codes individually |

## Execution order

1. **Capture the live baseline.** In the active checkout, let Java project import and background builds finish. Clear Problems filters, disable active-file-only filtering, and collect all workspace diagnostics, including project-level and non-Java entries. Use VS Code’s diagnostics API or an equivalent export. Record commit, local diff, JDK, extension version, provider, severity, code, path, range and message. Group by module and code, retaining a row per occurrence. Map default-project paths to real files before counting duplicates. Keep the original inventory even if reimport clears entries. Exit when all live rows have an owner and the totals reconcile by severity.
2. **Repair build and import errors first.** Start with pricing and configuration. Saved m2e errors include protobuf generation failing with a literal `${os.detected.classifier}`. Both service POMs use that property for native tools. PriceResponse and QuoteTotalRequest already exist in the shared pricing.proto. From backend, run `./mvnw -B -pl services/pricing-service,services/configuration-engine -am clean test-compile` in an isolated worktree using JDK 25. Compare CLI and m2e classifier resolution, generation logs and generated source roots. Check that common builds before dependants. If CLI passes and m2e fails, fix the import or toolchain discrepancy. If both fail, repair the earliest failing generator step. Reimport and recount. A clean build from empty target directories must generate both message classes, compile consumers and clear project errors.
3. **Clear remaining compiler errors.** Check whether the previously repaired AI comparator marker disappears. Reproduce the quote comparator independently in RampScheduleValidator with Eclipse null analysis enabled. Cover null steps, null sequence values and tied sort keys before changing type inference. Work through each remaining live error across providers. Exit with zero errors after a fresh import.
4. **Fix warnings with runtime consequences.** Start with the 37 historical potential-null warnings and 42 resource warnings. For each null path, establish whether missing input is valid and cover that case. For each stream, client, container or other closeable, identify its owner and expected lifetime. Add focused tests for changed behavior. Review unchecked generic conversions separately, particularly at JDBC and Mockito boundaries.
5. **Pilot the largest repeated warning.** Use AuditTrailService and SelectionTypes as small examples for 67109822. Inspect the input contract, reproduce in Eclipse, apply the smallest typed lambda or accurate annotation, and check both diagnostics and existing behavior. Include a nullable-input case wherever the contract permits null. Apply each proven pattern in module-sized batches. Begin with common and audit, then use the refreshed counts to schedule services. Historical totals put contract-asset-management (378), quote (193) and CRM (147) first by volume. Run upstream GitNexus impact before symbol edits and report high-risk callers before proceeding.
6. **Finish deprecations, unused code and residuals.** Migrate deprecated container APIs against the version in the module, preserving lifecycle, credentials and connection setup. Run affected integration tests with Docker. Split other deprecations by API family. Remove unused imports in separate mechanical batches. Check side effects before removing unused assignments or initializers. Give every residual provider/code an owner, reproduction and verification command. Run frontend validation if the inventory includes frontend findings.

## Batch verification and closure

For each batch, compare before/after diagnostics on the same checkout and settings, record cleared and newly introduced rows by code, run focused tests and check downstream modules when a shared API changes. Keep one root cause per reviewable change. Use GitNexus detect_changes before commits. Do not reduce severity, exclude affected sources, disable analyzers, or blanket-suppress warnings to reach the count.

**Done** means the unfiltered Problems panel and a fresh diagnostic export show zero errors and zero warnings after reopening the workspace and finishing a clean import. Record any informational diagnostics and resolve any that represent outstanding work. Run scripts/ci/backend-unit.sh for the reactor and scripts/ci/backend-integration.sh with Docker for backend integration coverage. Record frontend CI results when applicable. Preserve the before/after counts, test results and tool versions with the final change. A pending Docker run or an unexplained missing module keeps verification open.

## Implementation context

```json
{
  "implementation_context": {
    "task_summary": "Clear the live workspace diagnostics",
    "files_to_modify": "Select from the refreshed inventory",
    "tests": [
      "affected module tests",
      "backend unit reactor",
      "Docker integration suite"
    ],
    "verification_commands": [
      "scripts/ci/backend-unit.sh",
      "scripts/ci/backend-integration.sh"
    ],
    "assumptions": [
      "Historical JDT counts are a planning estimate"
    ],
    "open_questions": [
      "Live counts by provider and severity after reimport"
    ],
    "avoid": [
      "broad suppression",
      "handwritten substitutes for generated classes"
    ],
    "evidence_provenance": {
      "schema_version": 2,
      "head_commit": "2493a1d071fc31e937d8d16fa3e4e8a2b92154ed",
      "generated_plan_path": "docs/plans/2026-12-07-gitnexus-plan-clear-workspace-diagnostics.md",
      "global_dirty_digest": {
        "algorithm": "sha256",
        "canonicalization": "gitnexus-evidence-provenance-v2 NUL-framed UTF-8 records",
        "value": "e12661f47fe70bcafef0e42d514425f6bb5b60b937d6d2340fc4b8683cee2c41"
      },
      "cited_path_manifest": [
        {
          "path": ".vscode/settings.json",
          "object_kind": {
            "head": "absent",
            "index": "absent",
            "worktree": "absent",
            "untracked": "absent"
          },
          "state": "absent",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "absent",
          "index_digest": "absent",
          "worktree_digest": "absent",
          "untracked_digest": "absent"
        },
        {
          "path": "backend/libs/common/src/main/proto/pricing.proto",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:01b3db4ab674c379e9076e884900c5c7b9f72a429c73b84ec0ea903804058bdf",
          "index_digest": "sha256:01b3db4ab674c379e9076e884900c5c7b9f72a429c73b84ec0ea903804058bdf",
          "worktree_digest": "sha256:01b3db4ab674c379e9076e884900c5c7b9f72a429c73b84ec0ea903804058bdf",
          "untracked_digest": "absent"
        },
        {
          "path": "backend/pom.xml",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:9feaab311dff714377fd52f7de0726ad3c5f7269f6fd91824ea4baf05b19d9d3",
          "index_digest": "sha256:9feaab311dff714377fd52f7de0726ad3c5f7269f6fd91824ea4baf05b19d9d3",
          "worktree_digest": "sha256:9feaab311dff714377fd52f7de0726ad3c5f7269f6fd91824ea4baf05b19d9d3",
          "untracked_digest": "absent"
        },
        {
          "path": "backend/services/ai-service/src/main/java/com/opencrm/ai/selection/SelectionEngine.java",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "unstaged",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:1851271dc3c21f030a00f9ca269f48bf9bdc2573a3d51ad56c9a242ec2312728",
          "index_digest": "sha256:1851271dc3c21f030a00f9ca269f48bf9bdc2573a3d51ad56c9a242ec2312728",
          "worktree_digest": "sha256:a79c28ab9283df8a10a7185449b23e5222b3e9d73ef1f5fcbcdaeef99d2de689",
          "untracked_digest": "absent"
        },
        {
          "path": "backend/services/configuration-engine/pom.xml",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:0b360c841e79da261393184212ee1f0a6db874d1ae33a338b3c44ed85cfdc615",
          "index_digest": "sha256:0b360c841e79da261393184212ee1f0a6db874d1ae33a338b3c44ed85cfdc615",
          "worktree_digest": "sha256:0b360c841e79da261393184212ee1f0a6db874d1ae33a338b3c44ed85cfdc615",
          "untracked_digest": "absent"
        },
        {
          "path": "backend/services/pricing-service/pom.xml",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:49fd477207ca2caed14c1a1004bd0e558d0fe43dc0ce75708473fcdd6f38ebe3",
          "index_digest": "sha256:49fd477207ca2caed14c1a1004bd0e558d0fe43dc0ce75708473fcdd6f38ebe3",
          "worktree_digest": "sha256:49fd477207ca2caed14c1a1004bd0e558d0fe43dc0ce75708473fcdd6f38ebe3",
          "untracked_digest": "absent"
        },
        {
          "path": "backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampScheduleValidator.java",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:6ef3efb4861d7be2dde741ab02151c176e1808dd8077164cce9b8286f5bd3df1",
          "index_digest": "sha256:6ef3efb4861d7be2dde741ab02151c176e1808dd8077164cce9b8286f5bd3df1",
          "worktree_digest": "sha256:6ef3efb4861d7be2dde741ab02151c176e1808dd8077164cce9b8286f5bd3df1",
          "untracked_digest": "absent"
        },
        {
          "path": "scripts/ci/backend-integration.sh",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:01561aa54c27ce0609e39f86aff71f2716fd35be1ffe0029fc85a7f67bafdbf1",
          "index_digest": "sha256:01561aa54c27ce0609e39f86aff71f2716fd35be1ffe0029fc85a7f67bafdbf1",
          "worktree_digest": "sha256:01561aa54c27ce0609e39f86aff71f2716fd35be1ffe0029fc85a7f67bafdbf1",
          "untracked_digest": "absent"
        },
        {
          "path": "scripts/ci/backend-unit.sh",
          "object_kind": {
            "head": "regular",
            "index": "regular",
            "worktree": "regular",
            "untracked": "absent"
          },
          "state": "clean",
          "rename_from": null,
          "rename_to": null,
          "head_digest": "sha256:6714360ae8648e2c6c6e1f71fbd3b7c281e90c1232ddec379f98dff86e16571f",
          "index_digest": "sha256:6714360ae8648e2c6c6e1f71fbd3b7c281e90c1232ddec379f98dff86e16571f",
          "worktree_digest": "sha256:6714360ae8648e2c6c6e1f71fbd3b7c281e90c1232ddec379f98dff86e16571f",
          "untracked_digest": "absent"
        }
      ]
    }
  }
}
```
