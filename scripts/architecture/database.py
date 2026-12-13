"""Check ADR-008 ownership contracts. Run from repository root with Python 3.10+."""
import argparse
import hashlib
from pathlib import Path
import re
import sys

OWNERS = {
    'ai-service': 'ai', 'approval-routing': 'approval',
    'authorization-service': 'authorization', 'configuration-engine': 'configuration',
    'contract-asset-management': 'contract', 'crm-service': 'crm',
    'document-generation': 'document', 'order-service': 'orders',
    'pricing-service': 'pricing', 'product-service': 'product', 'quote-service': 'quote',
}
SERVICES = {**OWNERS, 'pricebook-service': 'pricing'}
KNOWN_BOOTSTRAP_GAPS = {'authorization', 'orders'}


# Exact snapshots only. Remove entries once the references disappear.
KNOWN_SQL = {
    'approval-routing/src/main/resources/db/migration/V1_15__approval_request_tenant.sql':
        'de3dbbf49acbb57ccc4617bb6d8d96f4e8d2dff443e7ecf72ca71dec62ef82df',
    'contract-asset-management/src/main/java/com/opencrm/contract/documents/PersistedQuoteCatalogEvidence.java':
        'bc345026f6fb5e5443efdcaa409856a923a86518f3b0da0916e6e91b7b1d42dc',
}


def mappings(text):
    """Read scalar paths in our block-map configs, preserving profile overrides."""
    stack = []
    for line in text.splitlines():
        line = re.sub(r'\s+#.*$', '', line).rstrip()
        if line.startswith('---'):
            stack.clear()
        match = re.fullmatch(r'''( *)["']?([\w.\[\]-]+)["']?:(?:\s+(.*))?''', line)
        if not match:
            continue
        indent, key, value = match.groups()
        while stack and stack[-1][0] >= len(indent):
            stack.pop()
        stack.append((len(indent), key.strip('[]')))
        if value is not None:
            yield '.'.join(k for _, k in stack), value.strip('"\'')


def check_config(service, schema, config, compose):
    expected = {
        'spring.jpa.hibernate.ddl-auto': 'validate',
        'spring.jpa.properties.hibernate.default_schema': schema,
        'spring.flyway.enabled': 'true' if service in OWNERS else 'false',
        'spring.flyway.default-schema': schema,
        'spring.flyway.schemas': schema,
        'spring.flyway.baseline-on-migrate': 'false',
        'spring.flyway.locations': 'classpath:db/migration',
        'spring.flyway.table': 'flyway_schema_history',
        'spring.datasource.hikari.schema': schema,
        'spring.datasource.url': None,
    }
    required = {'spring.datasource.url', 'spring.jpa.hibernate.ddl-auto',
                'spring.jpa.properties.hibernate.default_schema'}
    required.add('spring.flyway.schemas' if service in OWNERS else 'spring.flyway.enabled')
    if service == 'ai-service':
        required.add('spring.datasource.hikari.schema')
    if re.search(r'(?m)^ *(?:spring|datasource|flyway|jpa|hibernate): +[^#\s]', config):
        yield f'{service} unsupported inline database configuration'
    env = {key.upper().replace('.', '_').replace('-', '_'): key for key in expected}
    pairs = list(mappings(config))
    prefix = 'services.' + service + '.environment.'
    for key, value in compose:
        if key.startswith(prefix):
            name = key[len(prefix):]
            if name in ('SPRING_FLYWAY_URL', 'SPRING_JPA_GENERATE_DDL'):
                yield f'{service} unsupported {name}'
            if name in env:
                pairs.append((env[name], value))
            if name in ('DB_NAME', 'DB_SCHEMA') and value != {'DB_NAME': 'opencrm', 'DB_SCHEMA': schema}[name]:
                yield f'{service} wrong {name}'
    base = dict(mappings(config.split('\n---')[0]))
    for key in sorted(required - base.keys()):
        yield f'{service} missing {key} in base configuration'
    for key, raw in pairs:
        if key.startswith('spring.flyway.') and key not in expected and not key.startswith('spring.flyway.placeholders.'):
            yield f'{service} unreviewed Flyway option {key}'
        if key in ('spring.flyway.url', 'spring.jpa.generate-ddl') and raw != 'false':
            yield f'{service} unsupported {key}'
        if key not in expected:
            continue
        value = re.sub(r'\$\{\w+:([^}]+)\}', r'\1', raw)
        if key == 'spring.datasource.url':
            suffix = '' if service == 'ai-service' else '?currentSchema=' + schema
            if not re.fullmatch(r'jdbc:postgresql://[^/]+/opencrm' + re.escape(suffix), value):
                yield f'{service} wrong database or currentSchema'
        elif value != expected[key]:
            yield f'{service} {key} should be {expected[key]}'


def sql_violations(schema, text):
    text = re.sub(r'/\*.*?\*/|--[^\n]*', ' ', text, flags=re.S).lower()
    for target in re.findall(r'\b(?:create|alter|drop)\s+schema\s+(?:if (?:not )?exists\s+)?"?(\w+)', text):
        if target != schema:
            yield f'foreign DDL schema {target}'
    names = set(OWNERS.values()) | {'public', 'cpq', 'communication'}
    for target in re.findall(r'\b(?:from|join|update|into|references|table|view|truncate)\s+'
                             r'(?:if (?:not )?exists\s+)?"?(\w+)"?\s*\.\s*"?\w+', text):
        if target in names and target != schema:
            yield f'foreign SQL schema {target}'
    for target in re.findall(r'\bset\s+(?:local\s+)?search_path\s*(?:to\s+|=\s*)([^;\n]+)', text):
        if target.strip(' "\'') != schema:
            yield f'foreign search_path {target}'
    for target in re.findall(r'@(?:table|secondarytable)\s*\([^)]*?\bschema\s*=\s*"(\w+)"', text):
        if target != schema:
            yield f'foreign mapping {target}'


def check_versions(service, files):
    if bool(files) != (service in OWNERS):
        yield f'{service} incorrect migration ownership'
    seen = set()
    for file in files:
        match = re.fullmatch(r'V(\d+(?:[._]\d+)*)__.+\.sql', file.name)
        if not match:
            yield f'{file} unsupported migration filename'
            continue
        version = [int(n) for n in re.split('[._]', match[1])]
        while len(version) > 1 and not version[-1]:
            version.pop()
        if tuple(version) in seen:
            yield f'{file} duplicate migration version'
        seen.add(tuple(version))


def audit():
    root = Path('backend/services')
    compose = list(mappings(Path('backend/docker-compose.yml').read_text()))
    if dict(compose).get('services.postgres.environment.POSTGRES_DB') != 'opencrm':
        yield 'Compose database must be opencrm'
    for name in SERVICES.keys() - {'order-service', 'authorization-service'}:
        if not any(k == f'services.{name}.environment.DB_NAME' for k, _ in compose):
            yield f'{name} missing Compose DB_NAME or unsupported environment format'
    init = Path('backend/scripts/init-db.sql').read_text()
    if re.search(r'(?im)^\s*CREATE\s+EXTENSION\s+.*?\bvector\b', init):
        yield 'ADR-008 keeps pgvector disabled'
    schemas = set(re.findall(r'^CREATE SCHEMA IF NOT EXISTS (\w+);', init, re.M))
    missing = set(OWNERS.values()) - schemas
    if missing:
        print('Bootstrap gaps:', ', '.join(sorted(missing)), file=sys.stderr)
    if missing - KNOWN_BOOTSTRAP_GAPS:
        yield 'new schema missing from init-db.sql'
    if schemas - set(OWNERS.values()) - {'cpq', 'communication'}:
        yield 'unowned bootstrap schema'
    if len(set(OWNERS.values())) != len(OWNERS):
        yield 'multiple Flyway owners for one schema'
    found = {path.name for path in root.iterdir() if path.is_dir()}
    for unknown in sorted(found ^ (SERVICES.keys() | {'gateway-service'})):
        yield f'unregistered or missing service {unknown}'
    for service in sorted(found & (SERVICES.keys() | {'gateway-service'})):
        main = root / service / 'src/main'
        resources = main / 'resources'
        config = (resources / 'application.yml').read_text()
        schema = SERVICES.get(service)
        if schema:
            yield from check_config(service, schema, config, compose)
        elif any(k.startswith(('spring.datasource.', 'spring.flyway.')) for k, _ in mappings(config)):
            yield 'gateway may not own a database'
        for other in resources.glob('application*'):
            if other.name not in ('application.yml', 'application-test.yml'):
                yield f'{other} unreviewed configuration overlay'
        files = sorted((resources / 'db/migration').rglob('*.sql'))
        for stray in resources.rglob('*.sql'):
            if stray not in files and not stray.is_relative_to(resources / 'db/rollback'):
                yield f'{stray} SQL outside migration and rollback directories'
        yield from check_versions(service, files)
        for path in [*files, *(main / 'java').rglob('*.java')]:
            content = path.read_text()
            issues = set(sql_violations(schema, content))
            if issues and KNOWN_SQL.get(path.relative_to(root).as_posix()) == hashlib.sha256(content.encode()).hexdigest():
                print(f'Known ADR-008 exception: {path}', file=sys.stderr)
                continue
            for issue in sorted(issues):
                yield f'{path}: {issue}'


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--owners', action='store_true')
    args = parser.parse_args()
    problems = list(audit())
    if problems:
        sys.exit('\n'.join(problems))
    if args.owners:
        for name, schema in OWNERS.items():
            print(name, schema)
    else:
        print(f'ADR-008 checks passed for {len(OWNERS)} schema owners and pricebook-service')
