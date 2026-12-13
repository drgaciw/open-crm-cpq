"""Mutate production source in memory. No builds, databases or checkout writes."""
from pathlib import Path
import unittest
from unittest.mock import patch

from boundaries import CAM, QUOTE, ROUTING, PACKAGES, audit, check_file


def source(service, name):
    root = Path('backend/services') / service / 'src/main/java/com/opencrm' / PACKAGES[service]
    return (root / (name.replace('.', '/') + '.java')).read_text(encoding='utf-8')


class AggregateBoundariesTest(unittest.TestCase):
    def test_production_tree(self):
        self.assertEqual([], list(audit()))

    def assert_rejected(self, service, name, code, diagnostic):
        errors = list(check_file(service, name, code))
        self.assertTrue(any(diagnostic in error for error in errors), errors)

    def test_new_asset_cannot_map_owned_table(self):
        self.assert_rejected(CAM, 'domain.SecondAsset', '@Entity @Table(name = "assets") class SecondAsset {}',
                             'assets belongs to asset.Asset')

    def test_asset_links_must_remain_scalar(self):
        original = source(CAM, 'asset.Asset')
        for entity, scalar in [('Subscription', 'Long subscriptionId'), ('ContractLine', 'String contractLineId')]:
            with self.subTest(entity=entity):
                changed = original.replace(scalar, '@ManyToOne ' + entity + ' linked')
                self.assert_rejected(CAM, 'asset.Asset', changed, 'missing scalar')
                self.assert_rejected(CAM, 'asset.Asset', changed, 'unexpected JPA association')

    def test_same_package_entities_cannot_navigate_across_aggregates(self):
        name = 'domain.documents.AmendmentDocument'
        changed = source(CAM, name).replace('UUID contractId', 'ContractHeader contract')
        self.assert_rejected(CAM, name, changed, 'entity depends on ContractHeader')

    def test_cam_edges_are_specific_to_source_and_target(self):
        for name, target in [('asset.NewWriter', 'domain.Subscription'),
                             ('asset.AssetActivation', 'domain.documents.ContractHeader'),
                             ('asset.AssetActivation', 'repository.SubscriptionRepository'),
                             ('documents.apply.DocumentApplyOrchestrator', 'asset.AssetRepository'),
                             ('service.AcceptedQuoteSubscriptionService', 'asset.*')]:
            with self.subTest(name=name, target=target):
                self.assert_rejected(CAM, name, f'import com.opencrm.contract.{target};',
                                     'unreviewed asset dependency')

    def test_duplicate_repository_and_projection_write(self):
        self.assert_rejected(CAM, 'asset.SecondOwner', 'interface Bad extends JpaRepository<Asset, Long> {}',
                             'additional persistence owner')
        name = 'approval.recovery.ApprovalProjectionRepository'
        changed = source(QUOTE, name).replace('extends Repository<', 'extends JpaRepository<')
        self.assert_rejected(QUOTE, name, changed, 'must retain the read-only')

    def test_quote_owns_line_and_ramp_lifecycles(self):
        for name in ['quote.Quote', 'lineitem.QuoteLineItem']:
            changed = source(QUOTE, name).replace('orphanRemoval = true', 'orphanRemoval = false')
            self.assert_rejected(QUOTE, name, changed, 'missing lifecycle ownership')

    def test_delete_does_not_cascade_from_line_to_quote(self):
        name = 'lineitem.QuoteLineItem'
        changed = source(QUOTE, name).replace('@ManyToOne(', '@ManyToOne(cascade = CascadeType.REMOVE, ')
        self.assert_rejected(QUOTE, name, changed, 'child must not own parent lifecycle')

    def test_maven_cross_service_dependency(self):
        original = Path.read_text

        def change(file, **options):
            content = original(file, **options)
            if file == Path('backend/services/quote-service/pom.xml'):
                return content.replace('<dependencies>', '<dependencies><dependency>'
                                       '<artifactId>approval-routing</artifactId></dependency>', 1)
            return content

        with patch.object(Path, 'read_text', change):
            self.assertIn('quote-service: direct Maven dependency on approval-routing', list(audit()))

    def test_quote_and_approvals_share_identifiers_only(self):
        original = source(QUOTE, 'quote.Quote')
        changed = original.replace('Long approvalSubmissionId', 'ApprovalRequest request')
        self.assert_rejected(QUOTE, 'quote.Quote', changed, 'entity depends on ApprovalRequest')
        changed = source(ROUTING, 'domain.ApprovalRequest').replace('String quoteId', 'Quote quote')
        self.assert_rejected(ROUTING, 'domain.ApprovalRequest', changed, 'missing scalar')

    def test_no_import_or_inline_dependency_between_services(self):
        for service, code in [
            (QUOTE, 'import com.opencrm.approval.domain.ApprovalRequest;'),
            (ROUTING, 'class Bad { com.opencrm.quote.quote.Quote other; }'),
            (CAM, 'import static com.opencrm.quote.quote.QuoteStatus.DRAFT;'),
        ]:
            with self.subTest(service=service):
                self.assert_rejected(service, 'example.Bad', code, 'direct service dependency')

    def test_new_quote_projection_dependency(self):
        self.assert_rejected(QUOTE, 'approval.NewProjection', 'import com.opencrm.quote.quote.QuoteRepository;',
                             'unreviewed approval dependency')
        self.assert_rejected(QUOTE, 'quote.NewWriter', 'import com.opencrm.quote.approval.ApprovalService;',
                             'unreviewed approval dependency')

    def test_legacy_approval_rows_cannot_be_written_or_copied(self):
        for extra in ['approvalRepository.save(local);', 'approvalRepository::deleteAll',
                      'ApprovalRequestRepository other; other.saveAndFlush(local);']:
            changed = source(QUOTE, 'approval.ApprovalService').rstrip()[:-1] + extra + '}'
            self.assert_rejected(QUOTE, 'approval.ApprovalService', changed, 'unreviewed legacy approval operation')
        self.assert_rejected(QUOTE, 'approval.AnotherAdapter', 'ApprovalRequestRepository repository;',
                             'outside dual-read adapter')

    def test_literals_and_comments_do_not_create_edges(self):
        code = '''/* import com.opencrm.approval.domain.ApprovalRequest; */
                  // com.opencrm.contract.domain.Subscription
                  String note = "com.opencrm.quote.quote.Quote";
                  String doc = """
                       import com.opencrm.contract.asset.Asset;
                  """;'''
        self.assertEqual([], list(check_file(QUOTE, 'client.Example', code)))


if __name__ == '__main__':
    unittest.main()
