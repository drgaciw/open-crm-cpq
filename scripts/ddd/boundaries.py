"""Verify aggregate mapping and Java dependency boundaries from the repository root."""
from pathlib import Path
import re
import sys

CAM = 'contract-asset-management'
QUOTE = 'quote-service'
ROUTING = 'approval-routing'
PACKAGES = {CAM: 'contract', QUOTE: 'quote', ROUTING: 'approval'}

# Type relative to service package -> owned table, scalar references.
# Quote's local historical table and the routing service's authoritative table
# deliberately have the same name in different schemas.
MODELS = {
    CAM: {
        'asset.Asset': ('assets', 'String contractLineId,Long subscriptionId'),
        'asset.AssetHistoryEntry': ('asset_history', 'String assetId,String sourceAmendmentId'),
        'asset.AssetLifecycleChange': ('asset_lifecycle_changes', 'String contractLineId,Long subscriptionId'),
        'domain.Subscription': ('subscriptions', 'UUID contractId,UUID contractLineId'),
        'domain.SubscriptionRatePeriod': ('subscription_rate_periods', 'Long subscriptionId'),
        'domain.documents.ContractHeader': ('contracts', 'UUID priorContractId'),
        'domain.documents.ContractLine': ('contract_lines', 'UUID contractId'),
        'domain.documents.AmendmentDocument': ('amendment_documents', 'UUID contractId'),
        'domain.documents.AmendmentDocumentLine': ('amendment_document_lines', 'UUID documentId,UUID targetSubscriptionId'),
        'domain.documents.AmendmentDocumentRevision': ('amendment_document_revisions', 'UUID documentId'),
        'domain.documents.AmendmentDocumentEvent': ('amendment_document_events', 'UUID documentId'),
        'domain.documents.AmendmentApplicationUnit': ('amendment_application_units', ''),
        'domain.documents.DocumentApplyLedgerEntry': ('document_apply_ledger', ''),
        'documents.AmendmentCommercialEnvelope': ('amendment_commercial_envelopes', ''),
        'documents.AmendmentOperationReceipt': ('amendment_operation_receipts', ''),
    },
    QUOTE: {
        'quote.Quote': ('quotes', 'Long approvalSubmissionId,ApprovalState approvalState'),
        'lineitem.QuoteLineItem': ('quote_line_items', 'Quote quote'),
        'ramp.QuoteRampStep': ('quote_ramp_steps', 'QuoteLineItem lineItem'),
        'approval.ApprovalRequest': ('approval_requests', 'Long quoteId'),
    },
    ROUTING: {'domain.ApprovalRequest': ('approval_requests', 'String quoteId')},
}

# Existing application-layer collaborations, each pinned to a source and target.
CAM_EDGES = {
    'asset.AssetActivation': {'domain.Subscription', 'domain.SubscriptionRatePeriod'},
    'asset.InstalledBaseReadScope': {'domain.Subscription'},
    'asset.AssetChangeApply': {'documents.apply.ApplyLine', 'domain.Subscription'},
    'asset.AssetLifecycleDueRunner': {'documents.apply.AssetLifecycleReadiness'},
    'asset.AssetLifecycleDueJob': {'documents.apply.AssetLifecycleReadiness'},
    'service.AcceptedQuoteSubscriptionService': {'asset.AssetActivation'},
    'documents.apply.DocumentApplyOrchestrator': {'asset.AssetChangeApply'},
    'documents.apply.DocumentBlockedUnitRecoveryService': {'asset.AssetChangeApply'},
}
QUOTE_EDGES = {
    'approval.AmendmentApprovalBff': {'quote.Quote', 'quote.QuoteRepository'},
    'approval.ApprovalMatrixBff': {'quote.Quote', 'quote.QuoteRepository'},
    'approval.ApprovalService': {'quote.Quote', 'quote.QuoteRepository'},
    'approval.QuotePolicyEvaluation': {'quote.Quote'},
    'approval.QuotePolicyExceptionService': {'quote.Quote', 'quote.QuoteRepository'},
    'approval.QuoteVersionFactsFactory': {'quote.Quote', 'lineitem.QuoteLineItem', 'ramp.QuoteRampStep'},
    'approval.QuoteVisibility': {'quote.Quote', 'quote.QuoteRepository'},
    'approval.RoutingQuotePolicyEvaluation': {'quote.Quote'},
    'approval.recovery.ApprovalProjectionReconciler': {'quote.Quote'},
    'approval.recovery.ApprovalProjectionRepository': {'quote.Quote'},
    'approval.recovery.ApprovalProjectionWriter': {'quote.*'},
    'approval.suggestion.ApprovalTierShadowReconciler': {'quote.QuoteRepository'},
    'approval.suggestion.ApprovalTierSuggestionService': {'quote.Quote', 'quote.QuoteRepository'},
    'approval.suggestion.QuoteTierFeatures': {'quote.Quote'},
    'evidence.EvidenceChainService': {'approval.ApprovalService'},
}
CHILDREN = {
    'quote.Quote': {'QuoteLineItem'},
    'lineitem.QuoteLineItem': {'Quote', 'QuoteRampStep'},
    'ramp.QuoteRampStep': {'QuoteLineItem'},
}
LEGACY_READS = {
    'findByQuoteIdAndDeletedFalseOrderByCreatedAtDesc', 'findByStatusAndDeletedFalse',
    'findByStatusForTenant', 'findByIdAndDeletedFalse', 'findVisibleById',
}

# Ignore examples inside documentation and literals. Keep quoted @Table names
# separately so replica mappings are checked even in previously unseen packages.
TOKENS = re.compile(r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'', re.S)
JPA = r'@(?:jakarta\.persistence\.)?'
REFERENCE = re.compile(r'\bcom\.opencrm\.(contract|quote|approval)\.([\w.]+\*?)')


def repositories(service):
    """The source roots use different repository layouts and two abbreviated names."""
    result = {}
    for entity in MODELS[service]:
        package, _, name = entity.rpartition('.')
        if service == ROUTING or package == 'domain':
            package = 'repository'
        elif package in {'documents', 'domain.documents'}:
            package = 'repository.documents'
        stem = {'AssetHistoryEntry': 'AssetHistory', 'DocumentApplyLedgerEntry': 'DocumentApplyLedger'}.get(name, name)
        result[package + '.' + stem + 'Repository'] = name
    return result


def repository_errors(service, source, code):
    owners = repositories(service)
    bindings = re.findall(r'\b(\w*Repository)\s*<\s*(?:[\w.]+\.)?(\w+)\s*,', code)
    if service == QUOTE and source == 'approval.recovery.ApprovalProjectionRepository':
        if bindings != [('Repository', 'Quote')] or not re.search(r'@Transactional\s*\(\s*readOnly\s*=\s*true', code):
            yield 'approval projection must retain the read-only Quote query interface'
        if re.search(r'@Modifying\b|\b(?:save|delete|remove)\w*\s*\(', code):
            yield 'approval projection exposes a write'
        return
    if source in owners and ('JpaRepository', owners[source]) not in bindings:
        yield f'expected repository for {owners[source]}'
    for _, model in bindings:
        if model in owners.values() and owners.get(source) != model:
            yield f'additional persistence owner for {model}'


def model_errors(service, source, text, code):
    models = MODELS[service]
    tables = {table: name for name, (table, _) in models.items()}
    for table in re.findall(JPA + r'Table\s*\([^)]*?\bname\s*=\s*"([^"]+)"', text):
        if table.lower() in tables and tables[table.lower()] != source:
            yield f'{table} belongs to {tables[table.lower()]}'
    if source not in models:
        return
    if re.search(r'\b\w+Repository\b', code):
        yield 'entity must not depend on a repository'
    table, fields = models[source]
    simple = source.split('.')[-1]
    if not (re.search(JPA + r'Entity\b', code) and re.search(r'\bclass\s+' + simple + r'\b', code)
            and re.search(JPA + r'Table\s*\([^)]*?\bname\s*=\s*"' + table + '"', text)):
        yield f'expected entity {simple} mapped to {table}'
    for field in filter(None, fields.split(',')):
        if not re.search(r'\b' + field.replace(' ', r'\s+') + r'\b', code):
            yield f'missing scalar or parent reference {field}'
    # CAM and approval roots hold IDs. Quote owns only its lines and ramp steps.
    permitted = CHILDREN.get(source, set())
    for model in models:
        other = model.split('.')[-1]
        if other != simple and other not in permitted and re.search(r'\b' + other + r'\b', code):
            yield f'entity depends on {other} across aggregate boundary'
    associations = re.findall(JPA + r'(?:OneToMany|ManyToOne|OneToOne|ManyToMany)\b', code)
    if len(associations) != len(permitted):
        yield 'unexpected JPA association count'
    if source in {'lineitem.QuoteLineItem', 'ramp.QuoteRampStep'}:
        if not re.search(JPA + r'ManyToOne\b', code) or re.search(
                JPA + r'ManyToOne\s*\([^)]*CascadeType\.(?:REMOVE|ALL)', code):
            yield 'child must not own parent lifecycle'
    for child, collection in [('quote.Quote', 'QuoteLineItem'), ('lineitem.QuoteLineItem', 'QuoteRampStep')]:
        if source == child and not re.search(
                JPA + r'OneToMany\s*\((?=[^)]*orphanRemoval\s*=\s*true)(?=[^)]*CascadeType\.ALL)'
                r'[^)]*\)[^;]*\bList\s*<\s*' + collection + r'\s*>', code):
            yield f'missing lifecycle ownership of {collection}'


def dependency_errors(service, source, code):
    for package, target in set(REFERENCE.findall(code)):
        if package != PACKAGES[service]:
            yield f'direct service dependency com.opencrm.{package}.{target}'
            continue
        if service == CAM:
            if (source.startswith('asset.') != target.startswith('asset.')
                    and target not in CAM_EDGES.get(source, ())):
                yield f'unreviewed asset dependency {target}'
        elif service == QUOTE:
            # Include static imports and fully qualified class member accesses.
            edge = '.'.join(target.split('.')[:2])
            protected = {'quote.Quote', 'quote.QuoteRepository', 'lineitem.QuoteLineItem',
                         'lineitem.QuoteLineItemRepository', 'ramp.QuoteRampStep', 'ramp.QuoteRampStepRepository',
                         'quote.*', 'lineitem.*', 'ramp.*'}
            if ((source.startswith('approval.') and edge in protected)
                    or (not source.startswith('approval.') and edge in {'approval.ApprovalService', 'approval.*'})):
                if edge not in QUOTE_EDGES.get(source, ()):
                    yield f'unreviewed approval dependency {target}'
    if service != QUOTE:
        return
    if source not in {'approval.ApprovalRequest', 'approval.ApprovalRequestRepository', 'approval.ApprovalService'}:
        if re.search(r'\bApprovalRequest(?:Repository)?\b', code):
            yield 'legacy approval persistence accessed outside dual-read adapter'
    if source == 'approval.ApprovalService':
        receivers = set(re.findall(r'\bApprovalRequestRepository\s+(\w+)', code))
        for receiver in receivers:
            for method in re.findall(r'\b' + receiver + r'\s*(?:\.|::)\s*(\w+)', code):
                if method not in LEGACY_READS:
                    yield f'unreviewed legacy approval operation {method}'
    if source == 'approval.ApprovalRequestRepository' and re.search(r'@Modifying\b|\b(?:save|delete|remove)\w*\s*\(', code):
        yield 'legacy approval repository exposes a write'


def check_file(service, source, java):
    text = TOKENS.sub(lambda m: ' ' if m[0].startswith('/') else m[0], java)
    code = TOKENS.sub(' ', java)
    expected = 'com.opencrm.' + PACKAGES[service] + '.' + source.rpartition('.')[0]
    known = source in MODELS[service] or source in repositories(service)
    if known and not re.search(r'\bpackage\s+' + re.escape(expected) + r'\s*;', code):
        yield f'expected package {expected}'
    code = re.sub(r'\bpackage\s+[\w.]+\s*;', '', code)
    yield from repository_errors(service, source, code)
    yield from model_errors(service, source, text, code)
    yield from dependency_errors(service, source, code)


def audit(root=Path('backend/services')):
    for service, package in PACKAGES.items():
        module = root / service
        java = module / 'src/main/java'
        base = java / 'com/opencrm' / package
        seen = set()
        for path in sorted(java.rglob('*.java')):
            relative = path.relative_to(base) if path.is_relative_to(base) else path.relative_to(java)
            source = '.'.join(relative.with_suffix('').parts)
            seen.add(source)
            for issue in sorted(check_file(service, source, path.read_text(encoding='utf-8'))):
                yield f'{path}: {issue}'
        expected = MODELS[service].keys() | repositories(service).keys()
        for missing in sorted(expected - seen):
            yield f'{service}: missing owner {missing}'
        pom = (module / 'pom.xml').read_text(encoding='utf-8')
        pom = re.sub(r'<!--.*?-->', '', pom, flags=re.S)
        for other in sorted(PACKAGES.keys() - {service}):
            if re.search(r'<artifactId>\s*' + other + r'\s*</artifactId>', pom):
                yield f'{service}: direct Maven dependency on {other}'


if __name__ == '__main__':
    issues = list(audit())
    if issues:
        sys.exit('\n'.join(issues))
    print(f'Aggregate boundaries passed for {sum(map(len, MODELS.values()))} entity mappings in {len(MODELS)} modules')
