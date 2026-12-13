"""Inventory the Java idioms used in this reactor. Fail on unknown event bindings."""
import json
import re
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs/ddd-audit"
ARCH = ROOT / "docs/architecture-audit"


def contracts(registry, topics, services):
    constants = dict(re.findall(r'public static final String (\w+)\s*=\s*"([^"]+)";', topics))
    entries = {}
    pattern = r'public static final EventContract\s+(\w+)_V(\d+)\s*=\s*(\w+)\(([^;]+)\);'
    for key, version, factory, args in re.findall(pattern, registry):
        parts = [x.strip().strip('"') for x in args.split(',')]
        command = factory == "publishedCommand"
        if factory not in ("published", "reserved", "publishedCommand") or len(parts) != (7 if command else 4):
            raise ValueError(f"Unsupported event declaration {key}")
        name, producer = parts[:2]
        owner, topic, payload = parts[2:5] if command else parts[1:4]
        ref = topic.removeprefix("KafkaTopics.")
        if (ref not in constants or ref in entries or owner not in services or producer not in services
                or not topic.startswith('KafkaTopics.')):
            raise ValueError(f"Duplicate or unresolved owner/topic for {key}: {owner} {topic}")
        entry = dict(name=name, version=int(version), owner=owner, topic=constants[ref],
                     kind="command" if command else "event", payload=payload.removesuffix(".class"),
                     status="reserved" if factory == "reserved" else "published")
        if command:
            entry.update(producer=producer, replies=[item.removeprefix("KafkaTopics.") for item in parts[5:]])
        entries[ref] = entry
    if not entries or set(entries) != set(constants) or len(entries) != len(re.findall(
            r'public static final EventContract\s+', registry)):
        raise ValueError("Unparsed or unregistered contract or topic")
    for entry in entries.values():
        for reply in entry.get('replies', []):
            target = entries.get(reply)
            if not target or target['owner'] != entry['owner'] or target['kind'] != 'event' or target['status'] != 'published':
                raise ValueError(f"Missing owned reply {reply}")
    return entries


def listeners(code, events):
    result = []
    for annotation in re.findall(r'@KafkaListener\s*\(([^)]*)\)', code):
        match = re.search(r'\btopics\s*=\s*(\{[^}]*\}|[^,]+)', annotation)
        if not match:
            raise ValueError("Unsupported listener binding")
        for part in match[1].strip().strip('{}').split(','):
            key = part.strip().removeprefix("KafkaTopics.")
            if not part.strip().startswith("KafkaTopics.") or key not in events or events[key].get('status') == 'reserved':
                raise ValueError(f"Unknown or reserved listener topic {part}")
            result.append(key)
    return result


def inspect_java(name, code, gateway):
    entity = bool(re.search(r'@(jakarta\.persistence\.)?Entity\b', code))
    if gateway and (entity or re.search(r'\b(?:JpaRepository|CrudRepository|OutboxEventPublisher)\b', code)):
        raise ValueError(f"Gateway has a business persistence dependency in {name}")
    if entity and re.search(r'\b(?:org\.springframework\.(?:web|kafka)|org\.apache\.kafka|java\.net\.http)\.', code):
        raise ValueError(f"Entity depends on transport in {name}")
    # Direct mutation only. Skip abstract methods and class-level annotations.
    readonly = r'@Transactional\s*\([^)]*\breadOnly\s*=\s*true\b[^)]*\)[^;{}]*?\b(\w+)\s*\([^;{}]*?\)\s*(?:throws [^{};]+)?\{'
    for match in re.finditer(readonly, code):
        depth = 1
        for i in range(match.end(), len(code)):
            depth += (code[i] == '{') - (code[i] == '}')
            if not depth:
                break
        if re.search(r'\.(?:save|saveAll|saveAndFlush|deleteById|deleteAll|delete|persist|executeUpdate)\s*\(',
                     code[match.end():i]):
            raise ValueError(f"Direct mutation in read-only transaction {name}.{match[1]}")
    return entity


def scan_domain(modules, policy):
    event_dir = ROOT / 'backend/libs/common/src/main/java/com/opencrm/common/event'
    events = contracts((event_dir / 'EventContractRegistry.java').read_text(),
                       (event_dir / 'KafkaTopics.java').read_text(), set(policy))
    models, dependencies = {}, {}
    for service, module in modules.items():
        base = ROOT / 'backend' / module['path'] / 'src/main/java/com/opencrm' / module['package']
        entities, repositories, exposed, setters, consumes = [], {}, [], defaultdict(set), set()
        roots = policy.get(service, {}).get('aggregates', {})
        types = set()
        for path in sorted(base.rglob('*.java')):
            name = path.stem
            raw = path.read_text()
            # Preserve string contents only for registry parsing, not Java call matching.
            code = re.sub(r'""".*?"""|"(?:\\.|[^"\\])*"|/\*.*?\*/|//[^\n]*', ' ', raw, flags=re.S)
            types.add(name)
            try:
                if inspect_java(name, code, service == 'gateway-service'):
                    entities.append(str(path.relative_to(base).with_suffix('')).replace('/', '.'))
                    if re.search(r'@(Data|Setter)\b', code) or re.search(r'public void set\w+\(', code):
                        exposed.append(name)
                consumes.update(listeners(code, events))
            except ValueError as error:
                raise ValueError(f"{path.relative_to(ROOT)}: {error}") from error
            for repo, model in re.findall(r'interface\s+(\w+)\s+extends\s+(?:Jpa|Crud|ListCrud|PagingAndSorting)Repository\s*<\s*(\w+)', code):
                repositories[repo] = model
            for method in re.findall(r'\.(set(?:Status|Stage|State))\s*\(', code):
                setters[method].add(str(path.relative_to(base).with_suffix('')).replace('/', '.'))
        expected = set(roots) | {item for items in roots.values() for item in items}
        if expected - types:
            raise ValueError(f"{service} missing model types {sorted(expected - types)}")
        if service not in policy and set(exposed) - {'OutboxEvent', 'AuditEntry'}:
            raise ValueError(f"Unexpected mutable shared entity in {service}")
        models[service] = dict(aggregates=roots, entities=entities, repositories=repositories,
                               setter_review=sorted(exposed),
                               transition_callers={k: sorted(v) for k, v in setters.items()})
        dependencies[service] = dict(libraries=module['libraries'], listens=sorted(consumes))
    http = json.loads((ARCH / "http.json").read_text())
    for pair in http['pairs']:
        caller, owner = pair.split(' -> ')
        dependencies[caller].setdefault('http', {})[owner] = (
            'review' if pair in http['outside_adr017'] else 'ADR-017 pair')
    return {"aggregate-catalog": models, "domain-event-catalog": events, "context-dependencies": dependencies}
