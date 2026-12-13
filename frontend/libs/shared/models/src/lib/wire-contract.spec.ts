import type { QuoteLineItemDto, QuoteDto } from './quote.model';
import type { OrganizationDto } from './organization.model';
import type { LeadDto } from './lead.model';
import type {
  PriceBookDto,
  PriceBookEntryDto,
  FinancialMetrics,
  PricingContext,
  PricingLineResult,
} from './pricing.model';
import { approvalRequestDtoStatusValues as routingStatuses } from './generated/approval-routing';
import { APPROVAL_REQUEST_STATUSES } from './approval.model';
import { dealDtoStageValues } from './generated/crm-service';
import { STAGE_LABELS } from './deal.model';

it('preserves published dates, financial measures and continuation provenance in the wire types', () => {
  const lead: Partial<LeadDto> = { qualifiedAt: '2026-01-01T00:00:00Z' };
  const account: Partial<OrganizationDto> = { parentOrganizationId: 4 };
  const book: Partial<PriceBookDto> = {
    costBookId: 12,
    status: 'PUBLISHED',
    versionNumber: 3,
    publishedAt: lead.qualifiedAt,
  };
  const entry: Partial<PriceBookEntryDto> = {
    effectiveStartDate: '2026-01-01',
    effectiveEndDate: '2026-12-31',
    unitOfMeasure: 'seat',
  };
  const pricing: Partial<PricingContext> = {
    pricingDate: entry.effectiveStartDate,
    termStartDate: entry.effectiveStartDate,
  };
  const metrics: FinancialMetrics = {
    exitArr: 2379,
    marginFraction: 0.350125,
    marginSource: 'cost-basis',
  };
  const quote: Partial<QuoteDto> = {
    observedRevision: 3,
    subscriptionEffectiveDate: pricing.termStartDate,
    continuationOperation: 'EXTENSION',
  };
  const line: Partial<QuoteLineItemDto> = {
    sourceSubscriptionLineUuid: 'source',
  };
  const snapshots: (keyof QuoteLineItemDto)[] = [
    'initialProration',
    'hybridMigration',
  ];
  const calculated: (keyof PricingLineResult)[] = [
    'contractedPrice',
    'pricedPeriods',
  ];
  expect(
    JSON.parse(
      JSON.stringify({
        book,
        lead,
        account,
        entry,
        pricing,
        metrics,
        quote,
        line,
        snapshots,
        calculated,
      }),
    ),
  ).toMatchObject({
    book: { status: 'PUBLISHED' },
    metrics: { marginFraction: 0.350125 },
    quote: { subscriptionEffectiveDate: '2026-01-01' },
  });
});

it('keeps service-specific approval states separate and labels every opportunity stage', () => {
  expect(routingStatuses).toContain('CANCELLED');
  expect(APPROVAL_REQUEST_STATUSES).not.toContain('CANCELLED');
  expect(Object.keys(STAGE_LABELS)).toEqual(dealDtoStageValues);
});
