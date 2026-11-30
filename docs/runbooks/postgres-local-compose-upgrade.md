# Local PostgreSQL 18 → 19 Docker Compose Upgrade & Rollback

Applies to both `backend/docker-compose.yml` (`postgres_data:/var/lib/postgresql`,
plus any host override such as `loopback.compose.yml`) and
`infra/jenkins/docker-compose.ai-sidecar.yml` (`VOLUME /var/lib/postgresql`).
Never assume an existing `ai-sidecar` volume on another host is disposable:
Docker Compose re-attaches a container's anonymous volume across `up -d`.

---

## 1. Storage layout and built-in fail-closed guard

Official PostgreSQL **18+** images (`docker-library/postgres#1259`) store data
under `VOLUME /var/lib/postgresql` with `PGDATA=/var/lib/postgresql/<major>/docker`:

- **Fresh volumes work directly:** `backend/docker-compose.yml` mounts
  `postgres_data:/var/lib/postgresql` (the legacy `/var/lib/postgresql/data`
  mount exits `1` even on an empty volume). A new volume initializes
  `/var/lib/postgresql/19/docker` cleanly on first `docker compose up -d postgres`.
- **Existing volumes fail closed natively:** Starting `postgres:19-alpine`
  against a volume that already contains `/var/lib/postgresql/18/docker` (or
  legacy `/var/lib/postgresql/data`) exits `1` via upstream `docker-entrypoint.sh`
  without creating an empty PG 19 cluster or touching PG 18 data.

---

## 2. Upgrade an existing local 18 instance (backup → separate PG 19 volume → restore)

Define your Compose file set and source superuser once in Bash (run from
`backend/` for the main stack, or from `infra/jenkins/` for the AI sidecar):

```bash
# Default backend stack (add host overrides such as -f loopback.compose.yml if used):
COMPOSE_FILES=(-f docker-compose.yml)
# For Jenkins AI sidecar (from infra/jenkins/):
# COMPOSE_FILES=(-f docker-compose.jenkins.yml -f docker-compose.ai-sidecar.yml)

PG_SUPERUSER="${POSTGRES_USER:-postgres}"
```

### Step 1: Identify the actual source volume and version before any recreate

The live container's mounted source volume may differ from the Compose default
`postgres_data` (for example, a host override attaching a PG 18 parent volume,
or an anonymous volume on `ai-sidecar`):

```bash
PG_CID=$(docker compose "${COMPOSE_FILES[@]}" ps -q postgres)
docker inspect -f '{{range .Mounts}}{{.Type}} {{.Name}} -> {{.Destination}}{{println}}{{end}}' "$PG_CID"
docker compose "${COMPOSE_FILES[@]}" exec -T postgres \
  psql -U "$PG_SUPERUSER" -d opencrm -c "SELECT version();" -c "SHOW data_directory;"
```

Record the actual source volume name/ID and do **not** delete or overwrite it.

### Step 2: Quiesce application writes and take an owner-only backup

Stop all services and local host processes writing to PostgreSQL first (leaving
only `postgres` running):

```bash
umask 077
BACKUP_DIR="${HOME}/.local/state/opencrm-pg-upgrade/$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$BACKUP_DIR" && chmod 700 "$BACKUP_DIR"

# Database dump (schemas, tables, ownership, grants, triggers, functions, sequences)
docker compose "${COMPOSE_FILES[@]}" exec -T postgres \
  pg_dump -U "$PG_SUPERUSER" -d opencrm -Fc > "$BACKUP_DIR/opencrm-pg18.dump"

# Detect non-bootstrap roles (beyond source superuser and init-db.sql's opencrm_app)
docker compose "${COMPOSE_FILES[@]}" exec -T postgres \
  psql -U "$PG_SUPERUSER" -d opencrm -tAc \
  "SELECT rolname FROM pg_roles WHERE rolname NOT LIKE 'pg_%' AND rolname NOT IN ('${PG_SUPERUSER}','opencrm_app');" \
  | tee "$BACKUP_DIR/custom-roles.txt"
```

If `$BACKUP_DIR/custom-roles.txt` is non-empty, capture globals now:

```bash
docker compose "${COMPOSE_FILES[@]}" exec -T postgres \
  pg_dumpall -U "$PG_SUPERUSER" --globals-only > "$BACKUP_DIR/globals-pg18.sql"
```

Stop PG 18 **without** `-v` so the source volume (named or anonymous) stays intact:

```bash
docker compose "${COMPOSE_FILES[@]}" stop postgres
```

*(If PG 19 was already pulled and exited `1` via the fail-closed guard, the
source volume is untouched — start `postgres:18-alpine` against that source
volume first to run Steps 1–2.)*

### Step 3: Start PG 19 on a separate named parent volume

Attach a **separate named PG 19 parent volume** via a local override file
(preserving both any PG 18 named volume and any `ai-sidecar` anonymous source
volume — do not run `rm -sv`):

```yaml
# docker-compose.pg19.override.yml (local, untracked)
services:
  postgres:
    volumes:
      - postgres19_data:/var/lib/postgresql
volumes:
  postgres19_data:
```

Boot PG 19 on the new volume:

```bash
PG19_COMPOSE=("${COMPOSE_FILES[@]}" -f docker-compose.pg19.override.yml)
docker compose "${PG19_COMPOSE[@]}" up -d postgres
docker compose "${PG19_COMPOSE[@]}" exec -T postgres \
  psql -U "$PG_SUPERUSER" -d opencrm -c "SELECT version();" -c "SHOW data_directory;"
```

### Step 4: Restore custom roles, restore `opencrm` preserving ownership, and verify

1. **If `$BACKUP_DIR/custom-roles.txt` was non-empty:** extract the custom
   role/membership DDL from `$BACKUP_DIR/globals-pg18.sql` (excluding the
   already-bootstrapped `$PG_SUPERUSER` and `opencrm_app` definitions, and
   reviewing any custom `GRANT` statements), then apply strictly before
   restoring `opencrm`:
   ```bash
   grep -E '^(CREATE|ALTER) ROLE ' "$BACKUP_DIR/globals-pg18.sql" \
     | grep -Ev "ROLE (${PG_SUPERUSER}|opencrm_app)\\b" > "$BACKUP_DIR/custom-roles.sql"
   grep -E '^GRANT ' "$BACKUP_DIR/globals-pg18.sql" >> "$BACKUP_DIR/custom-roles.sql" || true
   # Review "$BACKUP_DIR/custom-roles.sql" before applying
   docker compose "${PG19_COMPOSE[@]}" exec -T postgres \
     psql -U "$PG_SUPERUSER" -d postgres -v ON_ERROR_STOP=1 < "$BACKUP_DIR/custom-roles.sql"
   ```
2. **Restore `opencrm` with strict error handling and preserved ownership/grants**
   (do **not** add `--no-owner`; restore as `$PG_SUPERUSER` after Step 4.1 so
   custom table owners and privileges are preserved):
   ```bash
   docker compose "${PG19_COMPOSE[@]}" exec -T postgres \
     pg_restore -U "$PG_SUPERUSER" -d opencrm \
       --exit-on-error --clean --if-exists < "$BACKUP_DIR/opencrm-pg18.dump"
   ```
   *(Scope note: this procedure preserves roles, ownership, and grants inside
   `opencrm`; if additional non-default databases or custom tablespaces exist on
   your local instance, dump and restore those explicitly as well.)*
3. **Verify before resuming writers:** check `SELECT version();`, expected
   schemas, key table row counts, custom object ownership/grants, and
   `flyway_schema_history` entries before restarting application services. Keep
   the old source volume and `$BACKUP_DIR` until post-upgrade verification is
   complete.

*Alternative:* For large volumes upgraded in place without a second volume,
follow the [PostgreSQL 19 `pg_upgrade` guide](https://www.postgresql.org/docs/19/pgupgrade.html)
and [`docker-library/postgres#37`](https://github.com/docker-library/postgres/issues/37)
over `/var/lib/postgresql` after taking the Step 2 backup.

---

## 3. Pre-cutover rollback & post-cutover reconciliation

- **Pre-cutover rollback (before new writes land on PG 19):** stop the PG 19
  container (`docker compose "${PG19_COMPOSE[@]}" stop postgres`), switch
  `postgres.image` back to `postgres:18-alpine`, and start PG 18 against the
  untouched PG 18 source volume (`docker compose "${COMPOSE_FILES[@]}" up -d postgres`)
  to resume on the exact pre-upgrade `/var/lib/postgresql/18/docker` cluster.
- **Post-cutover rollback (after application writes have landed on PG 19):**
  re-attaching the PG 18 volume will **not** include writes made on PG 19.
  Quiesce writers and dump PG 19 (`pg_dump -Fc`) into an owner-only backup
  directory first, then reconcile or replay any post-cutover changes rather than
  silently discarding them.

---

## 4. Verification evidence and remaining coverage gaps

Verified on disposable isolated `postgres:19-alpine` (`PostgreSQL 19.0`)
containers and volumes (zero shared or host volumes touched):

- **Compose validation:** `backend/docker-compose.yml` and
  `infra/jenkins/docker-compose.jenkins.yml` + `infra/jenkins/docker-compose.ai-sidecar.yml`
  both pass `docker compose config --quiet`.
- **Mount, guard, ownership-preserving restore & rollback:** confirmed legacy
  `/var/lib/postgresql/data` exits `1` even when empty; native `postgres:19-alpine`
  fails closed (exit `1`) on a volume containing `/var/lib/postgresql/18/docker`;
  fresh PG 19 parent volume `/var/lib/postgresql` restores a PG 18 `pg_dump -Fc`
  (including a non-bootstrap custom role, custom-owned table, and explicit
  `SELECT` grant to `opencrm_app`) cleanly via recreated roles +
  `pg_restore --exit-on-error --clean --if-exists` (preserving table owner,
  `SELECT` grant, and sentinel rows), persists across container recreate, and
  supports pre-cutover rollback to PG 18 on the untouched source volume.
- **Migrations (`126 / 126` pass):** all 10 migration-owning services
  (`crm-service` 22, `pricing-service` 12, `product-service` 9, `quote-service`
  18, `approval-routing` 17, `document-generation` 5,
  `contract-asset-management` 26, `configuration-engine` 6, `ai-service` 5,
  `authorization-service` 6) migrated and passed `Flyway.validate()` on PG 19.0
  with the repo's `Flyway 11.14.1` and `pgjdbc 42.7.14` (emitting only the
  non-fatal `Flyway 11.14.1` `WARN`, verified warning-only in
  `Database.recommendFlywayUpgrade` bytecode).

### Remaining coverage gaps

- **Testcontainers & CI remain on PostgreSQL 16:** 67 integration test files
  (88 `PostgreSQLContainer` instantiations), 6 `application-test.yml`
  `jdbc:tc:postgresql:16*` URLs, `scripts/ci/frontend-uat.sh`, and
  `docs/ci-contract.yaml` remain on `postgres:16-alpine`.
- **Runtime parity:** full Hibernate `ddl-auto: validate` + `backend-integration`
  Testcontainers suites, `infra/jenkins/docker-compose.ai-sidecar.yml` boot, and
  `frontend-uat.sh` have not yet been run against PG 19.
- **Flyway pin:** `backend/pom.xml` retains `<flyway.version>11.14.1</flyway.version>`
  (overriding Boot `4.2.0`'s `12.11.0`); adopting Flyway 12 is out of scope here.
