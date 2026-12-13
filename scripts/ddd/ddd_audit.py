"""Check reviewed domain inventories and score only fresh Maven evidence."""
import argparse
import json
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict

import boundaries
from domain_inventory import ARCH, DOCS, ROOT, scan_domain

WEIGHTS = dict(boundaries=20, aggregates=20, invariants=20, events=15, direction=10, language=5, regression=10)
BLOCKERS = {'DDD-02', 'DDD-03'}
# A filtered green suite must not erase the closure or flat-pricing regression cases.
REQUIRED_CASES = {
    'com.opencrm.crm.deal.OpportunityClosureParityTest': {
        'delayedAcceptanceCannotReverseManualLoss',
        'staleAcceptanceForAnotherQuoteCannotOverwriteFrozenWin',
        'redisAcceptanceWithoutEitherQuoteIdentifierCannotWin',
        'softDeletedOpportunityCannotBeWonManuallyOrByAnAcceptance',
    },
    'com.opencrm.contract.service.SubscriptionFinancialReplayTest': {
        'flatAcceptanceShouldCreateTheSubscription',
        'flatPricingAlsoSupportsTermYearsWithoutExitArr',
    },
    'com.opencrm.pricing.execution.PricingFinancialWireTest': {'flatQuoteMatchesPricingMetrics'},
    'com.opencrm.quote.quote.QuoteFinancialWireTest': {'flatSalePreservesAcceptanceWire'},
}
SHARED = {
    'common': ['EventContractFitnessTest', 'EventContractRegistryTest', 'PublishedSchemaCompatibilityTest',
               'PublishedPayloadToleranceTest', 'DddMoneyInvariantTest', 'AccountIdTest'],
    'audit': ['AuditHashingTest', 'AuditTrailServiceTest'],
    'security': ['ApiBoundaryTest', 'SecurityBaselineFitnessTest'],
    'rules-engine': ['HybridRuleEnginePortTest', 'SharedPricingFactsTest'],
    'jev-decision': ['JevFlagOffTest', 'JevAdvisoryRunnerTest'],
}


def validate_policy(policy, services):
    if set(policy) != services:
        raise ValueError(f"Missing or unknown service mandates: {sorted(set(policy) ^ services)}")
    for service, spec in policy.items():
        dimensions = set()
        if not spec['mandate'] or not spec['checks']:
            raise ValueError(f"Missing mandate or evidence in {service}")
        for row in spec['checks']:
            dimensions.add(row['dimension'])
            evidence = set(row) - {'dimension', 'rule'}
            if len(evidence) != 1 or not evidence <= {'suites', 'gap', 'integration'} or not all(row.values()):
                raise ValueError(f"Invalid evidence in {service} {row}")
        excluded = spec['excluded']
        if (not all(excluded.values()) or dimensions & excluded.keys()
                or dimensions | excluded.keys() != set(WEIGHTS)):
            raise ValueError(f"Unaccounted or double-counted dimensions in {service}")


def report_state(path, since):
    if not path.is_file() or path.stat().st_mtime < since:
        return 'unverified'
    root = ET.parse(path).getroot()
    if root.tag != 'testsuite' or path.name != f"TEST-{root.get('name')}.xml":
        raise ValueError(f"Mismatched test evidence {path}")
    cases = root.findall('testcase')
    if any(int(root.get(k, '0')) for k in ('errors', 'failures')) or any(
            c.find('failure') is not None or c.find('error') is not None for c in cases):
        return 'failed'
    if not cases or any(c.find('skipped') is not None for c in cases):
        return 'unverified'
    executed = {c.get('name') for c in cases if c.get('classname') == root.get('name')}
    if REQUIRED_CASES.get(root.get('name'), set()) - executed:
        return 'unverified'
    return 'passed'


def score(rows, blocked):
    total = sum(WEIGHTS[d] for d in rows)
    credit = sum(WEIGHTS[d] * results.count('passed') / len(results) for d, results in rows.items())
    value = round(100 * credit / total, 1)
    if blocked or any('failed' in states for states in rows.values()):
        return value, 'Blocked'
    if any('unverified' in states for states in rows.values()):
        return value, 'Incomplete'
    return value, ('Excellent' if value >= 95 else 'Compliant' if value >= 85 else
                   'Remediation required' if value >= 70 else 'Significant risk')


def suite_index(modules):
    index = defaultdict(list)
    for module, spec in modules.items():
        base = ROOT / 'backend' / spec['path']
        tests = base / 'src/test/java'
        for path in tests.rglob('*Test.java'):
            name = '.'.join(path.relative_to(tests).with_suffix('').parts)
            index[module, path.stem].append((path, base / f'target/surefire-reports/TEST-{name}.xml'))
    return index


def evaluate(service, row, index, mode, since):
    if 'gap' in row:
        gap = row['gap']
        return ('failed' if gap in BLOCKERS else 'unverified'), f'[{gap}](../exceptions.md#{gap.lower()})'
    states, links = [], []
    for ref in row.get('suites', row.get('integration')):
        module, _, suite = ref.rpartition('/')
        matches = index.get((module or service, suite), [])
        if len(matches) != 1:
            raise ValueError(f"{service} needs exactly one source for {ref}, found {len(matches)}")
        path, report = matches[0]
        links.append(f'[{ref}](../../../{path.relative_to(ROOT)})')
        if mode == 'static' or ('integration' in row and mode == 'unit'):
            states.append('unverified')
        else:
            state = report_state(report, since)
            if state != 'passed':
                raise ValueError(f"{state} evidence for {service}/{ref} in {report}. Check failures, skips or stale reports.")
            states.append(state)
    return ('passed' if all(s == 'passed' for s in states) else 'unverified'), ', '.join(links)


def generate_scorecard(modules, policy, inventories, mode, since):
    index = suite_index(modules)
    if set(SHARED) != set(modules) - set(policy):
        raise ValueError("Review shared kernel coverage for new or removed modules")
    for library, suites in SHARED.items():
        evaluate(library, {'suites': suites}, index, mode, since)
    summary = ['# DDD evidence scorecard', '',
               f'Profile **{mode}**. [Scoring rules](README.md#scoring) apply to the listed checks only. '
               'Incomplete coverage prevents a compliance verdict. P0 findings override the score.', '',
               '| Service | Evidence points | Passed | Unverified | Open P0 checks | Result |',
               '|---|---:|---:|---:|---:|---|']
    pages = {}
    for service, spec in sorted(policy.items()):
        rows = defaultdict(list)
        edges = inventories['context-dependencies'][service]
        roots = ', '.join(spec['aggregates']) or 'None'
        detail = ['# ' + service, '', spec['mandate'], '', f'Candidate roots and process managers include **{roots}**.',
                  '', '## Validation evidence', '', '| Dimension | Rule | Status | Evidence |', '|---|---|---|---|']
        for row in spec['checks']:
            state, links = evaluate(service, row, index, mode, since)
            rows[row['dimension']].append(state)
            label = "open P0" if state == 'failed' else state
            detail.append(f"| {row['dimension']} | {row['rule']} | {label} | {links} |")
        for dimension, reason in spec['excluded'].items():
            detail.append(f"| {dimension} | {reason} | N/A | — |")
        states = sum(rows.values(), [])
        points, decision = score(rows, 'failed' in states)
        summary.append(f"| [{service}](services/{service}.md) | {points:g} | {states.count('passed')} | "
                       f"{states.count('unverified')} | {states.count('failed')} | {decision} |")
        detail += ['', '## Dependencies', '']
        for key, label in [('http', 'HTTP providers'), ('listens', 'Declared Kafka inputs'), ('libraries', 'Reactor libraries')]:
            names = ', '.join(edges.get(key, [])) or 'None recorded'
            detail.append(f"- **{label}** — {names}")
        detail += ['', '[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)']
        pages[f'services/{service}.md'] = '\n'.join(detail) + '\n'
    pages['compliance-scorecard.md'] = '\n'.join(summary) + '\n'
    return pages


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--profile', choices=['static', 'unit', 'integration'], default='static')
    parser.add_argument('--since', type=float, help='Unix timestamp recorded just before Maven verification')
    parser.add_argument('--write', action='store_true', help='Refresh reviewed inventories or verified unit reports')
    args = parser.parse_args()
    if args.profile != 'static' and (not args.since or args.since < 0):
        parser.error("Record --since before running Maven to reject stale evidence")
    modules = json.loads((ARCH / 'service-catalog.json').read_text())
    policy = json.loads((DOCS / 'invariant-catalog.json').read_text())
    validate_policy(policy, {k for k, v in modules.items() if 'port' in v})
    errors = list(boundaries.audit(ROOT / 'backend/services'))
    if errors:
        raise ValueError('\n'.join(errors))
    inventories = scan_domain(modules, policy)
    output = {name + '.json': json.dumps(data, indent=2, sort_keys=True) + '\n'
              for name, data in inventories.items()}
    pages = generate_scorecard(modules, policy, inventories, args.profile, args.since)
    if args.profile == 'unit':
        output.update(pages)
    for name, text in output.items():
        path = DOCS / name
        if args.write and (name.endswith('.json') == (args.profile == 'static')):
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text)
        elif not path.exists() or path.read_text() != text:
            errors.append(f"Review DDD drift in {name}. See docs/ddd-audit/README.md before refreshing.")
    if errors:
        raise ValueError('\n'.join(errors))
    if args.profile == 'integration':
        report = ROOT / 'ci-reports/ddd-integration.md'
        report.parent.mkdir(exist_ok=True)
        summary = pages.pop('compliance-scorecard.md').replace('](README.md', '](../docs/ddd-audit/README.md')
        for service in policy:
            summary = summary.replace(f'](services/{service}.md)', f'](#{service})')
        detail = '\n'.join(pages.values()).replace('](../../../backend/', '](../backend/')
        detail = detail.replace('](../exceptions.md', '](../docs/ddd-audit/exceptions.md')
        detail = detail.replace('](../compliance-scorecard.md)', '](#ddd-evidence-scorecard)')
        report.write_text(summary + '\n' + detail.replace('](../aggregate-catalog.json)', '](../docs/ddd-audit/aggregate-catalog.json)'))
    print(f"DDD {args.profile}: {len(policy)} services, {len(modules)-len(policy)} libraries, "
          f"{len(inventories['domain-event-catalog'])} message contracts, "
          f"{sum(len(s['checks']) for s in policy.values())} checks. Known P0s remain open.")


if __name__ == '__main__':
    try:
        main()
    except (ValueError, ET.ParseError, OSError) as error:
        sys.exit(str(error))
