import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { vi } from 'vitest';
import { DecisionReviewCardComponent } from './decision-review-card.component';
import {
  DecisionReviewCardView,
  StaleRevisionConflictView,
  SubmitDecisionInboxActionRequest,
} from './decision-inbox.models';

function buildCard(
  overrides: Partial<DecisionReviewCardView> = {},
): DecisionReviewCardView {
  return {
    cardId: 'card-n6',
    tenantId: 'tenant-a',
    subjectType: 'QUOTE',
    subjectId: 'Q-500',
    subjectRevision: 3,
    decisionQuestion: 'How should Quote Q-500 handle the 25% enterprise discount?',
    businessRuleResult: {
      verdict: 'APPROVAL_REQUIRED',
      requiredTier: 'DEAL_DESK',
      reasonCodes: ['DISCOUNT_EXCEEDS_GUARDRAIL'],
    },
    modelAdvice: {
      recommendedActionId: 'PROPOSE_DRAFT',
      approvedActionLabel: 'Propose Draft Revision',
      confidence: 0.88,
      modelId: 'typesafe/jev-1.13',
      advisoryEvaluationId: 'eval-500-v3',
      autoInvoked: false,
    },
    permittedActions: ['PROPOSE_DRAFT', 'REQUEST_EVIDENCE', 'DISMISS'],
    authorizedEvidence: [
      {
        citationId: 'cit-open',
        title: 'Enterprise Price Book',
        documentRef: 'doc:pb-2026',
        excerpt: 'Standard tier discount limit 15%',
        url: null,
      },
    ],
    redactedEvidenceCount: 2,
    missingInformation: ['Executive sponsor confirmation'],
    alternatives: ['Split into 24-month ramp'],
    revisionDiff: [],
    status: 'OPEN',
    expiresAt: '2026-12-20T18:00:00Z',
    createdAt: '2026-12-12T18:00:00Z',
    ...overrides,
  };
}

describe('DecisionReviewCardComponent (DRG-1074 N6.1..N6.3)', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DecisionReviewCardComponent],
      providers: [provideNoopAnimations()],
    }).compileComponents();
  });

  it('N6.1 & N6.3: separates business rule from action-ID-only model advice, shows only permitted actions, and hides restricted citations', () => {
    const fixture = TestBed.createComponent(DecisionReviewCardComponent);
    fixture.componentRef.setInput('card', buildCard());
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    expect(
      el.querySelector('[data-testid="business-rule-verdict"]')?.textContent,
    ).toContain('APPROVAL_REQUIRED');
    expect(
      el.querySelector('[data-testid="model-advice-label"]')?.textContent,
    ).toContain('Propose Draft Revision');
    expect(
      el.querySelector('[data-testid="model-advice-meta"]')?.textContent,
    ).toContain('PROPOSE_DRAFT');

    // Only permitted actions are rendered — no APPROVE button for a seller without approval authority
    expect(el.querySelector('[data-testid="action-btn-PROPOSE_DRAFT"]')).not.toBeNull();
    expect(el.querySelector('[data-testid="action-btn-REQUEST_EVIDENCE"]')).not.toBeNull();
    expect(el.querySelector('[data-testid="action-btn-APPROVE"]')).toBeNull();

    // Restricted citations are represented solely as a count notice — zero leaked metadata
    expect(
      el.querySelector('[data-testid="redacted-evidence-notice"]')?.textContent,
    ).toContain('2 restricted source citation(s) hidden');
  });

  it('N6.1 & N6.2: emits stable idempotencyKey on repeated clicks and blocks submission when stale conflict arrives', () => {
    const fixture = TestBed.createComponent(DecisionReviewCardComponent);
    fixture.componentRef.setInput('card', buildCard());
    const submitted = vi.fn<(req: SubmitDecisionInboxActionRequest) => void>();
    fixture.componentInstance.actionSubmitted.subscribe(submitted);
    fixture.detectChanges();

    const draftBtn = fixture.nativeElement.querySelector(
      '[data-testid="action-btn-PROPOSE_DRAFT"]',
    ) as HTMLButtonElement;
    draftBtn.click();
    draftBtn.click();

    expect(submitted).toHaveBeenCalledTimes(2);
    expect(submitted.mock.calls[0][0].idempotencyKey).toBe(
      submitted.mock.calls[1][0].idempotencyKey,
    );
    expect(submitted.mock.calls[0][0].expectedSubjectRevision).toBe(3);

    // Stale revision conflict blocks actions and surfaces the revision diff
    const conflict: StaleRevisionConflictView = {
      cardId: 'card-n6',
      expectedSubjectRevision: 3,
      currentSubjectRevision: 4,
      revisionDiff: [
        { field: 'discountPct', previousValue: '25%', currentValue: '30%' },
      ],
      message: 'Revision 3 is stale',
    };
    fixture.componentRef.setInput('staleConflict', conflict);
    fixture.detectChanges();

    expect(
      fixture.nativeElement.querySelector('[data-testid="stale-revision-banner"]'),
    ).not.toBeNull();
    expect(
      fixture.nativeElement.querySelector('[data-testid="revision-diff-section"]')
        ?.textContent,
    ).toContain('discountPct');
    expect(draftBtn.disabled).toBe(true);
  });

  it('N6.2: DISMISS requires selecting a separate evaluation-quality dismissal reason before submitting', () => {
    const fixture = TestBed.createComponent(DecisionReviewCardComponent);
    fixture.componentRef.setInput('card', buildCard());
    const submitted = vi.fn<(req: SubmitDecisionInboxActionRequest) => void>();
    fixture.componentInstance.actionSubmitted.subscribe(submitted);
    fixture.detectChanges();

    const dismissOpenBtn = fixture.nativeElement.querySelector(
      '[data-testid="action-btn-DISMISS"]',
    ) as HTMLButtonElement;
    dismissOpenBtn.click();
    fixture.detectChanges();

    const confirmBtn = fixture.nativeElement.querySelector(
      '[data-testid="confirm-dismiss-btn"]',
    ) as HTMLButtonElement;
    expect(confirmBtn.disabled).toBe(true);

    fixture.componentInstance.selectedDismissalReason.set('MISSING_CONTEXT');
    fixture.detectChanges();
    expect(confirmBtn.disabled).toBe(false);

    confirmBtn.click();
    expect(submitted).toHaveBeenCalledTimes(1);
    expect(submitted.mock.calls[0][0].action).toBe('DISMISS');
    expect(submitted.mock.calls[0][0].dismissalReasonCode).toBe('MISSING_CONTEXT');
  });
});
