# OWASP dependency-check: NVD data and API key (DRG-945)

The **Dependency Security Audit** runs `org.owasp:dependency-check-maven:12.2.2:check`
through `scripts/ci/run-core.sh security-audit`. Before that goal, the script installs
the backend reactor (`-DskipTests -Djacoco.skip=true`) so sibling `1.0.0-SNAPSHOT`
jars resolve from the local Maven repository. The check goal does not build those
modules, and the GHA job starts from an empty job-scoped repository. It runs in
the nightly `ci.yml` job and in the Jenkins `Security Audit` stage. Each run needs a
local copy of the NVD database. Filling that copy from empty without an API key takes
30 to 45 minutes and can hit `NVD Returned Status Code: 429`. After a 429 the run
fails with `NoDataException`.

False-positive CPE matches and unpatched swagger-ui DOMPurify findings are listed in
`backend/dependency-check-suppressions.xml`. Remove the DOMPurify entries when a
swagger-ui release ships DOMPurify 3.5.0 or later.

## Where the database lives

| Runner | Data directory | How it persists |
| --- | --- | --- |
| GHA `security-audit` | `$RUNNER_TEMP/dependency-check-data` (passed as `-DdataDirectory` in `MAVEN_OPTS`) | `actions/cache/restore` and `actions/cache/save`. Key: `owasp-dc-nvd-data-v12.2.2-<os>-<ISO week>`. If this week's entry is missing, the newest older entry is restored. |
| Jenkins | `${WORKSPACE}@dependency-check-data` | A sibling of the workspace on the agent. `checkout scm` does not clean it. |

GHA saves the database only when all of these hold:

- the job was not cancelled;
- this week's key does not exist yet;
- `odc.mv.db` exists;
- `backend/target/dependency-check-report.html` was written;
- the audit log has no NVD update error.

A night that fails only on CVSS ≥ 7 findings still saves its database. A night whose update
fails or times out does not save anything.

To force a cold fill, delete the `owasp-dc-nvd-data-*` caches (Actions → Caches). On
Jenkins, delete the `@dependency-check-data` directory on the agent.

## NVD API key (owner decision: DRG-945 AC-1, gate G05)

The pom sets `nvdApiKeyEnvironmentVariable=NVD_API_KEY`. The plugin ignores the variable
when it is unset or empty, so with no secret the audit runs keyless, exactly as before.
To turn the key on:

- **GHA**: add the repository secret `NVD_API_KEY`. Only the audit step receives it.
- **Jenkins**: add a *Secret text* credential with the id `nvd-api-key`. If the credential
  is missing, the stage runs keyless.

Never pass the key as `-DnvdApiKey` and never enable `-X`. The plugin warns that Maven
debug logs can print the key (GHSA-qqhq-8r2c-c3f5).

## What does not change

- `failBuildOnCVSS` stays at 7, from the pom property `dependency-check.failBuildOnCVSS`.
- Suppressions stay in `backend/dependency-check-suppressions.xml`.
- `failOnError` stays at its default of `true`. An NVD update error still fails the scan,
  even when a cached database exists.
- GHA has no `continue-on-error`. Jenkins keeps its existing `catchError(UNSTABLE)`
  (see DRG-674).
