"""Offline ADR-017 inventory. Run at repository root. No requests or secret/env reads."""
import argparse
import difflib
import functools
import json
import re
from pathlib import Path

SERVICES = Path('backend/services')
BASELINE = Path('docs/architecture-audit/http.json')

# Explicit bean wiring where RestClient and the calls are in different classes.
# A new receiver must be connected to its factory before the check will pass.
BINDINGS = {
    'EnrichmentFactLedgerClient': ('gateway-service', None),
    'CpqAgentToolClients': ('gateway-service', None),
    'HttpAmendmentQuoteFactsSource.quotes': ('quote-service', 'AmendmentQuoteReadConfig'),
    'HttpAmendmentQuoteFactsSource.schedules': ('contract-asset-management', 'AmendmentQuoteReadConfig'),
    'ProductOwnershipClient': ('product-service', 'ProductServiceClientConfig'),
    'ProductConfigurationRuleClient': ('product-service', 'ProductServiceClientConfig'),
    'RestApprovalRefVerifier': ('approval-routing', None),
    'HttpConfigurationSessionStarter': ('configuration-engine', 'GuidedSellingConfiguration'),
    'RestPriceBookResolutionClient': ('pricebook-service', 'PriceBookClientConfig'),
    'RestPriceBookAsOfClient': ('pricebook-service', None),
    'ApprovalRoutingClient': ('approval-routing', 'RestClientConfig'),
    'PricingServiceClient': ('pricing-service', 'RestClientConfig'),
    'ProductServiceClient': ('configuration-engine', 'RestClientConfig'),
    'HttpAssetReadClient': ('contract-asset-management', 'RestClientConfig'),
    'HttpRenewalPolicyClient': ('contract-asset-management', 'RestClientConfig'),
    'SubscriptionScheduleClient': ('contract-asset-management', 'RestClientConfig'),
    'QuoteContinuationService': ('contract-asset-management', 'RestClientConfig'),
}
EXTERNAL = {
    'ai-service/src/main/java/com/opencrm/ai/' + path + '.java'
    for path in ('selection/catalog/OpenRouterCatalogClient', 'selection/evaluation/JevDecisionAdapter',
                 'selection/evaluation/SelectionEvaluationCli', 'selection/execution/OpenRouterExecutionClient',
                 'llm/AzureLegacyTextConfiguration')
}
ADR = {
    ('quote-service', 'pricing-service'): 'E1',
    ('quote-service', 'configuration-engine'): 'E2',
    ('quote-service', 'approval-routing'): 'E3',
    ('pricing-service', 'pricebook-service'): 'E4',
    ('configuration-engine', 'product-service'): 'E5',
    ('ai-service', 'gateway-service'): 'E6',
}
CLIENT = re.compile(r'\b(?:RestClient|RestTemplate|WebClient|HttpClient|HttpRequest|HttpServiceProxyFactory|'
                    r'FeignClient|HttpURLConnection|OkHttpClient|OpenAIOkHttpClient|HttpClients|'
                    r'(?:Get|Post|Put|Patch|Delete|Http)Exchange)\b|\.openConnection\(')
CALL = re.compile(r'(\w+)\s*\.\s*(get|post|put|patch|delete|head)\s*\(\s*\)\s*\.\s*uri\s*\((.*?)\.retrieve\s*\(', re.S)
PATH = re.compile(r'"(/(?:api|internal)/v1/[^"]+)"')


def code(text):
    # Keep quoted URL literals, including http:// defaults.
    return re.sub(r'"(?:\\.|[^"\\])*"|//[^\n]*|/\*.*?\*/',
                  lambda m: m[0] if m[0].startswith('"') else ' ', text, flags=re.S)


def check_client(path, text):
    if not CLIENT.search(text) or path.as_posix() in EXTERNAL:
        return False
    known = {k.split('.')[0] for k in BINDINGS} | {factory for _, factory in BINDINGS.values()}
    if path.stem not in known:
        raise ValueError(f'Unclassified HTTP client {path}')
    return True


def calls(name, text):
    matches = list(CALL.finditer(text))
    if len(matches) != len(re.findall(r'\.\s*uri\s*\(', text)):
        raise ValueError(f'Unresolved HTTP call in {name}')
    result = []
    for match in matches:
        receiver, verb, args = match.groups()
        paths = PATH.findall(args)
        query = args
        # Resolve all alternatives of the current helper and builder idioms.
        if '+ action' in args:
            paths = [base + action for base in paths for action in re.findall(r'decide\("([\w-]+)"', text)]
        elif args.startswith('uriTemplate'):
            paths = PATH.findall(re.search(r'String uriTemplate\s*=([^;]+);', text)[1])
        elif args.startswith('path)'):
            paths = re.findall(r'fromPath\("([^"]+)"', text)
            query = text
        elif args.startswith('uri,'):
            paths = re.findall(r'requireVisible\("[^"]+",\s*"([^"]+)"', text)
        elif args.startswith('uri)'):
            paths = re.findall(r'postForBody\("([^"]+)"', text)
        elif not paths:
            for key, literal in re.findall(r'String (\w+_PATH)\s*=\s*"([^"]+)"', text):
                if key in args:
                    paths.append(literal)
        if not paths:
            raise ValueError(f'Unresolved URI in {name}: {args[:100]}')
        for path in paths:
            result.append(dict(receiver=receiver, method=verb.upper(), path=path,
                               query=sorted(set(re.findall(r'queryParam\("([^"]+)"', query))),
                               idempotency_header='"Idempotency-Key"' in args))
    return result


@functools.lru_cache(maxsize=None)
def properties(service):
    # Only scalar defaults in the first Spring configuration document are relevant.
    parents, values = [], {}
    for line in (SERVICES / service / 'src/main/resources/application.yml').read_text().splitlines():
        if line == '---':
            break
        match = re.fullmatch(r'( *)([\w.-]+):\s*(.*)', line)
        if not match:
            continue
        indent, key, value = match.groups()
        while parents and parents[-1][0] >= len(indent):
            parents.pop()
        parents.append((len(indent), key))
        values['.'.join(k for _, k in parents)] = value
    return values


def transport(owner, client, receiver, text, sources):
    key = client + '.' + receiver
    target, factory = BINDINGS[key if key in BINDINGS else client]
    path, config = sources[owner, factory or client]
    section = config
    if factory == 'RestClientConfig':
        qualifier = re.search(r'@Qualifier\("(\w+)"\)\s+RestClient\s+' + receiver + r'\b', text)
        if not qualifier:
            qualifier = re.search(r'new ' + client + r'\((\w+)\)', config)
        if not qualifier:
            raise ValueError('Missing bean wiring for ' + key)
        section = config.split('@Bean("' + qualifier[1] + '")', 1)[1].split('@Bean', 1)[0]
    values = re.findall(r'@Value\("\$\{([^"]+)\}"\)\s+String\s+(\w+)', section)
    if factory == 'AmendmentQuoteReadConfig':
        args = re.findall(r'client\((\w+), outboundAuth\)', config)
        arg = args[['quotes', 'schedules'].index(receiver)]
        values = [v for v in values if v[1] == arg]
    if len(values) != 1:
        raise ValueError('Unresolved URL binding in ' + str(path))
    declaration = values[0][0]
    prop, _, fallback = declaration.partition(':')
    settings = properties(owner)
    expression = settings.get(prop, fallback)
    resolved = set()
    while expression.startswith('${'):
        if expression in resolved:
            raise ValueError('Cyclic URL property ' + prop)
        resolved.add(expression)
        name, _, default = expression[2:-1].partition(':')
        expression = settings.get(name, default)
    if expression and not re.fullmatch(r'https?://[\w.-]+:\d+/?', expression):
        raise ValueError('Unexpected or sensitive URL default for ' + prop)
    if expression and expression.rstrip('/').split(':')[-1] != properties(target)['server.port']:
        raise ValueError(f'{client} {prop} points to {expression}, expected {target}')
    auth = re.findall(r'\.requestInterceptor\(\w+\.(relayUserToken|serviceToken)\(\)\)', section)
    if len(auth) != 1:
        raise ValueError('Missing or ambiguous outbound auth in ' + key)

    factory_source = config
    shared = 'ServiceHttp.requestFactory()' in section
    if shared:
        location, = Path('backend/libs').glob('*/src/main/java/**/ServiceHttp.java')
        factory_source = code(location.read_text())

    def seconds(kind):
        match = re.search(r'set' + kind + r'Timeout\(Duration\.ofSeconds\((\d+)\)', factory_source)
        if not match and f'{kind.upper()}_TIMEOUT.toMillis()' in factory_source:
            match = re.search(kind.upper() + r'_TIMEOUT\s*=\s*Duration\.ofSeconds\((\d+)\)', factory_source)
        if not match or int(match[1]) <= 0:
            raise ValueError('Unrecognized timeout in ' + str(path))
        return int(match[1])

    if '.requestFactory(' not in section:
        raise ValueError('Missing request factory in ' + key)
    base_args = re.findall(r'\.baseUrl\(([^\n]+?)\)(?=\s*(?:\.|;))', section)
    if len(base_args) != 1 or not re.fullmatch(r'\w+(?:\.trim\(\))?', base_args[0]):
        raise ValueError('Unrecognized base URL expression in ' + key)
    return dict(target=target, factory=path.as_posix(), property=prop, url_default=expression or None,
                shared_timeout_factory=shared,
                base_argument=base_args[0], property_source=settings.get(prop, declaration), auth=auth[0],
                conditional_auth='ObjectProvider<OutboundAuth>' in config,
                connect_seconds=seconds('Connect'), read_seconds=seconds('Read'),
                retry_markers=sorted(set(re.findall(r'@Retry\w*|RetryTemplate|\.retry(?:When)?\(', text + config))),
                breaker_markers=sorted(set(re.findall(r'CircuitBreaker\w*', text + config))))


def provider(operations, method, path, query):
    def shape(value):
        return re.sub(r'\{[^}]+\}', '{}', value)

    candidates = [(key, methods) for key, methods in operations.items() if shape(key) == shape(path)]
    if len(candidates) != 1:
        raise ValueError('Missing or ambiguous provider path ' + path)
    key, methods = candidates[0]
    verb = method.lower()
    qualifiers = [f'x-{verb}-{q}' for q in query if f'x-{verb}-{q}' in methods]
    operation = methods.get(qualifiers[0] if qualifiers else verb)
    if not operation or len(qualifiers) > 1:
        raise ValueError(f'Missing or ambiguous handler {method} {path}')
    params = {p['name']: p for p in operation.get('parameters', []) if p['in'] == 'query'}
    missing = {k for k, p in params.items() if p.get('required')} - set(query)
    extra = set(query) - set(params)
    if missing or extra:
        raise ValueError(f'{method} {path} query mismatch missing={missing} extra={extra}')
    return dict(path=key, operationId=operation['operationId'])


def cycles(edges):
    adjacency = {}
    for a, b in edges:
        adjacency.setdefault(a, set()).add(b)
    result = []

    def visit(path):
        for target in adjacency.get(path[-1], ()):
            if target == path[0]:
                result.append(path + [target])
            elif target > path[0] and target not in path:
                visit(path + [target])

    for service in adjacency:
        visit([service])
    return sorted(result)


def verify(expected, actual):
    if expected != actual:
        lines = [json.dumps(value, indent=2).splitlines() for value in (expected, actual)]
        delta = list(difflib.unified_diff(*lines, fromfile='baseline', tofile='current', lineterm=''))
        raise ValueError('HTTP architecture drift. Review ADR-017 and regenerate with --write.\n' +
                         '\n'.join(delta[:100]))


def gateway(path, method):
    # Resolve the actual agent/ledger gateway hops, including the special CE rewrite.
    raw = (SERVICES / 'gateway-service/src/main/resources/application.yml').read_text().split('\n---')[0]
    for route in re.split(r'(?m)^\s*- id: ', raw)[1:]:
        methods = re.search(r'- Method=(\S+)', route)
        if methods and method not in methods[1].split(','):
            continue
        paths = re.search(r'- Path=(\S+)', route)
        if not paths or not any(path == p or p.endswith('/**') and path.startswith(p[:-2])
                                for p in paths[1].split(',')):
            continue
        target = re.search(r'uri: \$\{(\w+)_URI:', route)
        if not target:
            raise ValueError('Gateway does not forward ' + path)
        rewrite = re.search(r'RewritePath=(\S+),\s+(\S+)', route)
        if rewrite:
            path = re.sub(rewrite[1], rewrite[2], path)
        return target[1].lower().replace('_', '-'), path
    raise ValueError('No gateway route for ' + path)


def internal_handlers(path, text):
    """Supplement browser OpenAPI paths with /internal endpoints from Spring controllers."""
    if '/internal/v1/' not in text or '@RestController' not in text:
        return {}
    constants = dict(re.findall(r'String (\w+)\s*=\s*"([^"]+)"', text))
    prefix = re.search(r'@RequestMapping\("([^"]+)"\)', text)
    prefix = prefix[1] if prefix else ''
    operations = {}
    for found in re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping(?:\(([^)]*)\))?', text):
        verb, args = found.groups()
        values = re.findall(r'"([^"]+)"', args or '') or [constants.get(args, '')]
        for value in values:
            route = prefix + value
            if not route.startswith('/internal/v1/'):
                continue
            declaration = re.search(r'public\s+([\w<>, .]+)\s+(\w+)\((.*?)\)\s*\{', text[found.end():], re.S)
            if not declaration:
                raise ValueError('No signature for ' + route)
            params = []
            for query in re.finditer(r'@RequestParam(?:\(([^)]*)\))?\s+(?:@\w+\([^)]*\)\s+)?\w+\s+(\w+)', declaration[3]):
                params.append(dict(name=query[2], required='false' not in (query[1] or ''), **{'in': 'query'}))
            handler = dict(operationId=path.stem + '_' + declaration[2], parameters=params,
                           signature=' '.join(declaration[0][:-1].split()))
            operations.setdefault(route, {})[verb.lower()] = handler
    return operations


def http_inventory():
    properties.cache_clear()
    sources, providers, internal, controllers = {}, {}, {}, {}
    for file in sorted(SERVICES.glob('*/src/main/java/**/*.java')):
        path = file.relative_to(SERVICES)
        owner = path.parts[0]
        raw = file.read_text()
        if '@RestController' in raw:
            controllers[owner, path.stem] = path.as_posix()
        if not CLIENT.search(raw) and '/internal/v1/' not in raw:
            continue
        text = code(raw)
        if check_client(path, text):
            sources[owner, path.stem] = (path, text)
        for route, methods in internal_handlers(path, text).items():
            for method, handler in methods.items():
                key = f'{owner} {method.upper()} {route}'
                if key in internal:
                    raise ValueError('Ambiguous internal mapping ' + key)
                internal[key] = dict(source=path.as_posix(), **handler)

    clients, operations = {}, []
    for (owner, name), (path, text) in sources.items():
        for call in calls(name, text):
            key = owner + '/' + name + '.' + call['receiver']
            if key not in clients:
                spec = transport(owner, name, call['receiver'], text, sources)
                target = spec['target']
                clients[key] = dict(caller=owner, source=path.as_posix(),
                                    adr017_pair=ADR.get((owner, target)), **spec)
            client = clients[key]
            target, route, method = client['target'], call['path'], call['method']
            if target == 'gateway-service':
                target, route = gateway(route, method)
            if route.startswith('/internal/'):
                if client['auth'] != 'serviceToken':
                    raise ValueError('Internal call without service authentication ' + key)
                handler = internal.get(f'{target} {method} {route}')
                if not handler:
                    raise ValueError('No provider for ' + route)
                paths = {route: {method.lower(): handler}}
            else:
                if target not in providers:
                    contract = Path('backend/contracts') / (target + '.openapi.json')
                    providers[target] = json.loads(contract.read_text())['paths']
                paths = providers[target]
            mapped = provider(paths, method, route, call['query'])
            controller = mapped['operationId'].split('_', 1)[0]
            source = controllers[target, controller]
            operations.append(dict(client=key, **call, provider=dict(service=target, source=source, **mapped)))

    all_edges = {(v['caller'], v['target']) for v in clients.values()}
    default_edges = {(v['caller'], v['target']) for v in clients.values() if v['url_default']}
    if not all_edges:
        raise ValueError('No HTTP clients discovered. Run from repository root.')
    return dict(pairs=sorted(' -> '.join(edge) for edge in all_edges),
                outside_adr017=sorted(' -> '.join(edge) for edge in all_edges - ADR.keys()),
                default_url_cycles=cycles(default_edges), all_url_cycles=cycles(all_edges),
                clients=clients, operations=operations, internal_providers=internal)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--write', action='store_true', help='replace the reviewed baseline')
    parser.add_argument('--baseline', type=Path, default=BASELINE)
    args = parser.parse_args()
    current = http_inventory()
    if args.write:
        args.baseline.parent.mkdir(parents=True, exist_ok=True)
        args.baseline.write_text(json.dumps(current, indent=2) + '\n')
    else:
        verify(json.loads(args.baseline.read_text()), current)
    print(f"HTTP inventory: {len(current['pairs'])} service pairs, {len(current['operations'])} operations, "
          f"{len(current['outside_adr017'])} pairs outside ADR-017, {len(current['all_url_cycles'])} possible cycles")


if __name__ == '__main__':
    try:
        main()
    except (ValueError, KeyError, OSError) as error:
        raise SystemExit(str(error)) from error
