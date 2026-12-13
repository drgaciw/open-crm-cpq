#!/usr/bin/env bash
# Only ever initialize and connect to a new private cluster.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d /tmp/opencrm-db.XXXXXXXX)
container=
native=
cleanup() {
  if [[ -n $container ]]; then docker rm -fv "$container" >/dev/null; fi
  if [[ -n $native ]]; then pg_ctl -D "$tmp/pg" -m immediate -w stop >/dev/null; fi
  rm -rf -- "$tmp"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
python3 "$here/database.py" --owners > "$tmp/owners"
jar=(backend/services/pricing-service/target/*-SNAPSHOT.jar)
if [[ ${#jar[@]} != 1 || ! -f ${jar[0]} ]]; then
  echo 'Package pricing-service first to obtain Flyway and JDBC dependencies' >&2
  exit 1
fi
mkdir "$tmp/lib"
unzip -qj "${jar[0]}" 'BOOT-INF/lib/*.jar' -d "$tmp/lib"
export POSTGRES_PASSWORD
POSTGRES_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_hex(24))')
case ${1:-} in
  --docker)
    container=$(docker run -d -e POSTGRES_PASSWORD -e POSTGRES_DB=opencrm -p 127.0.0.1::5432 postgres:16)
    port=$(docker port "$container" 5432/tcp | sed -n 's/^127\.0\.0\.1://p')
    [[ $port =~ ^[0-9]+$ ]]
    for _ in {1..60}; do
      if docker exec "$container" pg_isready -h 127.0.0.1 -U postgres -d opencrm >/dev/null; then break; fi
      sleep 1
    done
    sql=(docker exec -i "$container" psql -X -U postgres -d opencrm -v ON_ERROR_STOP=1)
    ;;
  '')
    unset PGHOST PGHOSTADDR PGSERVICE PGPORT PGDATABASE PGOPTIONS PGPASSWORD
    port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
    echo "$POSTGRES_PASSWORD" > "$tmp/pw"
    initdb -D "$tmp/pg" --encoding=UTF8 --locale=C --auth-local=trust --auth-host=scram-sha-256 \
      --pwfile="$tmp/pw" -U postgres >/dev/null
    pg_ctl -D "$tmp/pg" -l "$tmp/log" -o "-k $tmp -p $port -h 127.0.0.1" -w start
    native=yes
    sql=(psql -X -h "$tmp" -p "$port" -U postgres -v ON_ERROR_STOP=1)
    "${sql[@]}" -d postgres -c 'CREATE DATABASE opencrm'
    sql+=(-d opencrm)
    ;;
  *) echo "Usage: $0 [--docker]" >&2; exit 2 ;;
esac
# Pre-create a non-login principal so bootstrap never installs the development password.
"${sql[@]}" -c 'CREATE ROLE opencrm_app NOLOGIN' -c 'SELECT version()'
"${sql[@]}" -q < backend/scripts/init-db.sql
cat > "$tmp/DatabaseCheck.java" <<'JAVA'
import java.nio.file.*;
import java.util.Map;
import java.sql.DriverManager;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;

class DatabaseCheck {
    // An owner's migrations may create tables only in that owner's schema.
    private static List<String> foreignTables(Connection db, String schema) throws Exception {
        String sql = "SELECT schemaname, tablename FROM pg_tables WHERE schemaname <> ? ORDER BY 1,2";
        var tables = new ArrayList<String>();
        try (var query = db.prepareStatement(sql)) {
            query.setString(1, schema);
            try (var rows = query.executeQuery()) {
                while (rows.next()) tables.add(rows.getString(1) + "." + rows.getString(2));
            }
        }
        return tables;
    }

    public static void main(String[] args) throws Exception {
        for (String owner : Files.readAllLines(Path.of(args[1]))) {
            String[] pair = owner.split(" ");
            String schema = pair[1];
            Path dir = Path.of("backend/services", pair[0], "src/main/resources/db/migration");
            String url = "jdbc:postgresql://127.0.0.1:" + args[0] + "/opencrm?currentSchema=" + schema;
            var flyway = Flyway.configure()
                    .dataSource(url, "postgres", System.getenv("POSTGRES_PASSWORD"))
                    .schemas(schema).defaultSchema(schema).locations("filesystem:" + dir.toAbsolutePath())
                    .placeholders(Map.of("crm_base_currency", "USD")).validateMigrationNaming(true).load();
            try (var db = DriverManager.getConnection(url, "postgres", System.getenv("POSTGRES_PASSWORD"));
                 var files = Files.walk(dir)) {
                var before = foreignTables(db, schema);
                int count = flyway.migrate().migrationsExecuted;
                flyway.validate();
                if (count == 0 || count != files.filter(f -> f.toString().endsWith(".sql")).count()
                        || flyway.migrate().migrationsExecuted != 0 || !before.equals(foreignTables(db, schema))) {
                    throw new AssertionError("Unexpected Flyway history for " + schema);
                }
                System.out.println(pair[0] + " -> " + schema + " validated " + count + " migrations");
            }
        }
    }
}
JAVA
if ! java -cp "$tmp/lib/*" "$tmp/DatabaseCheck.java" "$port" "$tmp/owners" >"$tmp/flyway.log" 2>&1; then
  tail -80 "$tmp/flyway.log" >&2
  exit 1
fi
grep ' -> .* validated ' "$tmp/flyway.log"
"${sql[@]}" <<'SQL'
SELECT schemaname, count(*) AS tables,
       count(*) FILTER (WHERE has_table_privilege('opencrm_app', format('%I.%I',schemaname,tablename), 'SELECT')) AS app_readable,
       count(*) FILTER (WHERE rowsecurity) AS rls_enabled
FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema')
GROUP BY schemaname ORDER BY schemaname;

DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_tables WHERE schemaname IN ('orders', 'authorization')
               AND has_table_privilege('opencrm_app', format('%I.%I',schemaname,tablename), 'SELECT,INSERT,UPDATE,DELETE'))
       OR EXISTS (SELECT FROM pg_roles WHERE rolname = 'opencrm_app' AND (rolsuper OR rolbypassrls))
       OR EXISTS (SELECT FROM pg_extension WHERE extname = 'vector') THEN
        RAISE EXCEPTION 'Unexpected app access expansion or vector extension';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint fk
               JOIN pg_class origin ON origin.oid = fk.conrelid
               JOIN pg_class target ON target.oid = fk.confrelid
               WHERE fk.contype = 'f' AND origin.relnamespace <> target.relnamespace)
       OR EXISTS (SELECT FROM information_schema.view_table_usage
                  WHERE view_schema <> table_schema AND view_schema NOT IN ('pg_catalog','information_schema'))
       OR EXISTS (SELECT FROM pg_tables WHERE schemaname = 'public') THEN
        RAISE EXCEPTION 'Unexpected cross-schema foreign key, view or public table';
    END IF;
END $$;
BEGIN;
SET LOCAL ROLE opencrm_app;
DO $$
BEGIN
    BEGIN
        PERFORM 1 FROM orders.orders LIMIT 1;
        RAISE EXCEPTION 'Shared application role gained access to orders.orders';
    EXCEPTION WHEN insufficient_privilege THEN
        RAISE NOTICE 'PASS shared application role denied orders.orders';
    END;
    BEGIN
        PERFORM 1 FROM quote.quotes LIMIT 1;
        PERFORM 1 FROM product.products LIMIT 1;
        RAISE WARNING 'Existing ADR-008 drift verified: same role reads quote and product';
    EXCEPTION WHEN insufficient_privilege THEN
        RAISE NOTICE 'Shared quote and product access denied';
    END;
END $$;
ROLLBACK;
BEGIN;
SET LOCAL search_path = contract;
DO $$
DECLARE
    tenant_a uuid := gen_random_uuid();
    tenant_b uuid := gen_random_uuid();
    constraint_name_actual text;
BEGIN
    INSERT INTO meter_definitions (id,tenant_id,metric_code,metric_category,display_name,unit_of_measure,created_by)
    VALUES (gen_random_uuid(),tenant_a,'isolated-meter','API_CALL','Synthetic','calls','audit');
    INSERT INTO usage_records (id,tenant_id,idempotency_key,payload_digest,subscription_id,metric_code,
        quantity,unit_of_measure,window_start,window_end,ingested_at,source_system,created_by)
    VALUES (gen_random_uuid(),tenant_a,'audit',repeat('a',64),'synthetic','isolated-meter',
        1,'calls',now()-interval '1 hour',now(),now(),'audit','audit');
    BEGIN
        UPDATE usage_records SET tenant_id = tenant_b WHERE tenant_id = tenant_a;
        RAISE EXCEPTION 'Cross-tenant meter reassignment was accepted';
    EXCEPTION WHEN foreign_key_violation THEN
        GET STACKED DIAGNOSTICS constraint_name_actual = CONSTRAINT_NAME;
        IF constraint_name_actual <> 'fk_usage_records_meter' THEN RAISE; END IF;
    END;
    IF (SELECT count(*) FROM usage_records WHERE tenant_id=tenant_a) <> 1
       OR EXISTS (SELECT FROM usage_records WHERE tenant_id=tenant_b) THEN
        RAISE EXCEPTION 'Unexpected ownership after rejected update';
    END IF;
    RAISE NOTICE 'PASS tenant A usage accepted, tenant B reassignment rejected by fk_usage_records_meter';
    INSERT INTO contracts (id,tenant_id,contract_number,customer_account_id,term_model,start_date,status,created_by)
    VALUES (gen_random_uuid(),tenant_a,'audit',gen_random_uuid(),'EVERGREEN',current_date,'ACTIVE','audit');
    INSERT INTO contract_lines (tenant_id,contract_id,line_no,accepted_line_uuid,product_external_id,
        status,effective_from,charge_type,created_by)
    SELECT tenant_b,id,1,'audit','sku','ACTIVE',current_date,'RECURRING','audit'
    FROM contracts WHERE tenant_id=tenant_a;
    IF (SELECT count(*) FROM contract_lines WHERE tenant_id=tenant_a) <> 1
       OR EXISTS (SELECT FROM contract_lines WHERE tenant_id=tenant_b) THEN
        RAISE EXCEPTION 'Caller-supplied tenant overrode the parent contract';
    END IF;
    RAISE NOTICE 'PASS contract line derived tenant A from parent despite supplied tenant B';
END $$;
ROLLBACK;
SQL
