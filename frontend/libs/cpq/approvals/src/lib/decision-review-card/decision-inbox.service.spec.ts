import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';
import { DecisionInboxService } from './decision-inbox.service';
import { DecisionReviewCardView } from './decision-inbox.models';

function sampleCard(
  overrides: Partial<DecisionReviewCardView> = {},
): DecisionReviewCardView {
  return {
    cardId: 'card-1',
    tenantId: 'tenant-a',
    subjectType: 'QUOTE',
    subjectId: 'Q-100',
    subjectRevision: 1,
    decisionQuestion: 'Approve 22% discount for Quote Q-100?',
    businessRuleResult: {
      verdict: 'APPROVAL_REQUIRED',
      requiredTier: 'DEAL_DESK',
      reasonCodes: ['DISCOUNT_EXCEEDS_GUARDRAIL'],
    },
    modelAdvice: {
      recommendedActionId: 'PROPOSE_DRAFT',
      approvedActionLabel: 'Propose Draft Revision',
      confidence: 0.84,
      modelId: 'typesafe/jev-1.13',
      advisoryEvaluationId: 'eval-1',
      autoInvoked: false,
    },
    permittedActions: [
      'PROPOSE_DRAFT',
      'REQUEST_EVIDENCE',
      'ACKNOWLEDGE',
      'DISMISS',
    ],
    authorizedEvidence: [
      {
        citationId: 'cit-1',
        title: 'Standard Price Book',
        documentRef: 'doc:pb-2026',
        excerpt: 'List $100/seat',
        url: null,
      },
    ],
    redactedEvidenceCount: 1,
    missingInformation: ['Multi-year commitment confirmation'],
    alternatives: ['Reduce discount to 15%'],
    revisionDiff: [],
    status: 'OPEN',
    expiresAt: '2026-12-15T18:00:00Z',
    createdAt: '2026-12-12T18:00:00Z',
    ...overrides,
  };
}

describe('DecisionInboxService (DRG-1074 N6.1..N6.3)', () => {
  let service: DecisionInboxService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        DecisionInboxService,
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });
    service = TestBed.inject(DecisionInboxService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('lists decision inbox cards and unwraps ApiResponse envelope', () => {
    service.listCards();
    const req = httpMock.expectOne('/api/v1/approvals/decision-inbox');
    expect(req.request.method).toBe('GET');
    req.flush({ success: true, data: [sampleCard()] });

    expect(service.cards()).toHaveLength(1);
    expect(service.openCards()).toHaveLength(1);
    expect(service.loading()).toBe(false);
  });

  it('captures 409 STALE_CARD_REVISION with revisionDiff and marks card STALE (N6.2)', async () => {
    service.cards.set([sampleCard()]);

    const promise = firstValueFrom(
      service.submitAction('card-1', {
        action: 'ACKNOWLEDGE',
        expectedSubjectRevision: 1,
        idempotencyKey: 'idem-1',
      }),
    );

    const req = httpMock.expectOne('/api/v1/approvals/decision-inbox/card-1/actions');
    req.flush(
      {
        success: false,
        errorCode: 'STALE_CARD_REVISION',
        message: 'Stale revision',
        data: {
          cardId: 'card-1',
          expectedSubjectRevision: 1,
          currentSubjectRevision: 2,
          revisionDiff: [
            { field: 'discountPct', previousValue: '22%', currentValue: '28%' },
          ],
          message: 'Decision card revision 1 is stale; current subject revision is 2',
        },
      },
      { status: 409, statusText: 'Conflict' },
    );

    await expect(promise).rejects.toBeDefined();
    expect(service.staleConflict()?.currentSubjectRevision).toBe(2);
    expect(service.staleConflict()?.revisionDiff).toHaveLength(1);
    expect(service.cards()[0].status).toBe('STALE');
  });

  it('submits DISMISS with separate dismissalReasonCode and updates card status to DISMISSED', async () => {
    service.cards.set([sampleCard()]);

    const promise = firstValueFrom(
      service.submitAction('card-1', {
        action: 'DISMISS',
        expectedSubjectRevision: 1,
        idempotencyKey: 'idem-dismiss-1',
        dismissalReasonCode: 'IRRELEVANT_ADVICE',
        comment: 'Covered by MSA',
      }),
    );

    const req = httpMock.expectOne('/api/v1/approvals/decision-inbox/card-1/actions');
    expect(req.request.body.dismissalReasonCode).toBe('IRRELEVANT_ADVICE');
    req.flush({
      success: true,
      data: {
        dispositionId: 'disp-1',
        cardId: 'card-1',
        subjectRevision: 1,
        action: 'DISMISS',
        routedOwningService: 'approval-routing:advisory-dismissed',
        commercialMutationCreated: false,
        approvalCreated: false,
        externalCommunicationSent: false,
        duplicateReplay: false,
        telemetryId: 'tel-1',
        dismissalReasonCode: 'IRRELEVANT_ADVICE',
        recordedAt: '2026-12-12T18:05:00Z',
      },
    });

    const resp = await promise;
    expect(resp.commercialMutationCreated).toBe(false);
    expect(resp.telemetryId).toBe('tel-1');
    expect(service.cards()[0].status).toBe('DISMISSED');
  });
});
