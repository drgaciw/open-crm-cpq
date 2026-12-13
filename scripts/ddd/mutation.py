"""Verify that targeted domain rule changes are detected in a disposable reactor."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2] / 'backend'
# Module, production type, exact change, suite, required failing test.
MUTATIONS = [
    ('services/quote-service', 'quote/quote/QuoteService',
     'quote.getStatus() != QuoteStatus.SENT) {\n            throw new BusinessException("Only sent quotes can be accepted',
     'quote.getStatus() != QuoteStatus.SENT && quote.getStatus() != QuoteStatus.DRAFT) {\n            throw new BusinessException("Only sent quotes can be accepted',
     'QuoteServiceValidityExpiryTest', 'onlySentMayBeAccepted'),
    ('services/order-service', 'order/saga/engine/QuoteToRevenueSagaEngine',
     'reply.commandId() == null || !repository.hasDispatch(reply, saga.tenantId())',
     'reply.commandId() == null', 'OrderSagaWireRecoveryTest', 'wrongCommandDoesNotAdvanceOrConsumeTheValidReply'),
    ('libs/common', 'common/valueobject/Money',
     'if (!this.currencyCode.equals(other.currencyCode))', 'if (false)',
     'DddMoneyInvariantTest', 'roundedOperandsPreserveValueAndCurrency'),
]


def run(backend, modules, suites, log):
    mvn = shutil.which('mvn') or './mvnw'
    with log.open('w') as output:
        result = subprocess.run([mvn, '-B', '-o', '-Punit-tests', '-pl', ','.join(modules), '-am',
                                 '-Dsurefire.failIfNoSpecifiedTests=false', '-Dtest=' + ','.join(suites),
                                 '--no-transfer-progress', 'test'], cwd=backend,
                                stdout=output, stderr=subprocess.STDOUT, timeout=300)
    return result.returncode


def mutation_check(backend):
    log = backend.parent / 'build.log'
    modules = [m[0] for m in MUTATIONS]
    suites = [m[4] for m in MUTATIONS]
    if run(backend, modules, suites, log):
        raise RuntimeError('Control build failed. Run backend-unit first.\n' + log.read_text()[-2000:])
    for module, relative, before, after, suite, method in MUTATIONS:
        reports = backend / module / 'target/surefire-reports'
        report, = reports.glob(f'TEST-*.{suite}.xml')
        cases = ET.parse(report).getroot().findall('testcase')
        if not any(c.get('name', '').startswith(method) and c.find('skipped') is None for c in cases):
            raise RuntimeError(f'Control did not exercise {method}')
        report.unlink()
        source = backend / module / 'src/main/java/com/opencrm' / (relative + '.java')
        original = source.read_text()
        if original.count(before) != 1:
            raise RuntimeError(f'Review changed mutation site in {relative}')
        source.write_text(original.replace(before, after))
        status = run(backend, [module], [suite], log)
        source.write_text(original)
        if not status or not report.exists():
            raise RuntimeError(f'No failing report from {suite}\n' + log.read_text()[-1500:])
        failures = ET.parse(report).getroot().findall('testcase')
        if not any(c.get('name', '').startswith(method) and c.find('failure') is not None for c in failures):
            raise RuntimeError(f'Mutation survived or produced an unrelated error in {suite}')
        print(f'PASS {method} caught the mutation in {relative}')


if __name__ == '__main__':
    with tempfile.TemporaryDirectory(prefix='ddd-mutations-') as tmp:
        backend = Path(tmp) / 'backend'
        # Only module sources, Maven descriptors and the wrapper. Never write to a live checkout.
        backend.mkdir()
        for file in ('pom.xml', 'mvnw'):
            shutil.copy2(ROOT / file, backend / file)
        for tree in ('.mvn', 'libs', 'services', 'contracts'):
            shutil.copytree(ROOT / tree, backend / tree,
                            ignore=shutil.ignore_patterns('target', '.env*', 'node_modules', '.git'))
        mutation_check(backend)
