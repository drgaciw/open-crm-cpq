import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { Subject, of, throwError } from 'rxjs';
import { SellerReadinessResponseDto } from '@frontend/shared-models';
import { DealService } from '../deal.service';
import { SellerReadinessPanelComponent } from './seller-readiness-panel.component';

function readinessFixture(
  overrides: Partial<SellerReadinessResponseDto> = {},
): SellerReadinessResponseDto {
  return {
    tenantId: 'tenant-1',
    targetType: 'DEAL',
    horizon: 'CURRENT_QUARTER',
    readinessLabel: 'Qualification Readiness',
    calibratedOutcomeModelApproved: false,
    forecastProbabilityUnchanged: true,
    readinessScore: 80,
    evidenceAgeDays: 2,
    contributingFacts: [
      {
        code: 'RECENT_ACTIVITY',
        summary: 'Discovery call completed within 7 days',
        pointsAwarded: 40,
        observedAt: '2026-12-10T10:00:00Z',
      },
      {
        code: 'PRIMARY_CONTACT',
        summary: 'Primary champion contact assigned',
        pointsAwarded: 40,
        observedAt: '2026-12-09T14:00:00Z',
      },
    ],
    missingItems: ['Purchase authority / buyer role not confirmed'],
    nextPlaybookQuestion: 'Who holds final purchase authority and budget sign-off?',
    closeWonGuard: 'OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE',
    assessments: [
      {
        targetType: 'DEAL',
        targetId: 42,
        targetName: 'Acme Enterprise Renewal',
        horizon: 'CURRENT_QUARTER',
        readinessScore: 80,
        readinessLabel: 'Qualification Readiness',
        calibratedOutcomeModelApproved: false,
        forecastProbabilityUnchanged: true,
        closeWonGuard: 'OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE',
        acceptedQuoteLinked: false,
        evidenceAgeDays: 2,
        contributingFacts: [
          {
            code: 'RECENT_ACTIVITY',
            summary: 'Discovery call completed within 7 days',
            pointsAwarded: 40,
            observedAt: '2026-12-10T10:00:00Z',
          },
          {
            code: 'PRIMARY_CONTACT',
            summary: 'Primary champion contact assigned',
            pointsAwarded: 40,
            observedAt: '2026-12-09T14:00:00Z',
          },
        ],
        missingItems: ['Purchase authority / buyer role not confirmed'],
        nextPlaybookQuestion: 'Who holds final purchase authority and budget sign-off?',
      },
    ],
    evaluatedAt: '2026-12-12T12:00:00Z',
    ...overrides,
  };
}

describe('SellerReadinessPanelComponent (DRG-684 A5.1 / A5.2)', () => {
  let fixture: ComponentFixture<SellerReadinessPanelComponent>;
  let getSellerReadiness: ReturnType<typeof vi.fn>;

  async function createComponent(
    inputs: { dealId?: number; leadId?: number; horizon?: string } = { dealId: 42 },
  ): Promise<HTMLElement> {
    await TestBed.configureTestingModule({
      imports: [SellerReadinessPanelComponent],
      providers: [
        provideNoopAnimations(),
        {
          provide: DealService,
          useValue: { getSellerReadiness },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(SellerReadinessPanelComponent);
    if (inputs.dealId !== undefined) {
      fixture.componentRef.setInput('dealId', inputs.dealId);
    }
    if (inputs.leadId !== undefined) {
      fixture.componentRef.setInput('leadId', inputs.leadId);
    }
    if (inputs.horizon !== undefined) {
      fixture.componentRef.setInput('horizon', inputs.horizon);
    }
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('A5.1: displays 80 / 100 Qualification Readiness strictly separate from forecast probability and shows uncalibrated badge', async () => {
    getSellerReadiness = vi.fn(() => of(readinessFixture()));
    const host = await createComponent({ dealId: 42, horizon: 'CURRENT_QUARTER' });

    expect(getSellerReadiness).toHaveBeenCalledWith({
      dealId: 42,
      leadId: undefined,
      horizon: 'CURRENT_QUARTER',
    });

    const scoreText = host.querySelector('[data-testid="readiness-score"]')?.textContent?.trim();
    expect(scoreText).toBe('80 / 100');
    expect(scoreText).not.toContain('%');

    const labelText = host.querySelector('[data-testid="readiness-label"]')?.textContent?.trim();
    expect(labelText).toContain('Qualification Readiness');
    expect(labelText).toContain('not a win probability');

    expect(host.querySelector('[data-testid="readiness-target"]')?.textContent).toContain(
      'Opportunity — Acme Enterprise Renewal',
    );
    expect(host.querySelector('[data-testid="readiness-horizon"]')?.textContent).toContain(
      'CURRENT_QUARTER',
    );
    expect(host.querySelector('[data-testid="readiness-evidence-age"]')?.textContent).toContain(
      '2 days',
    );

    const badge = host.querySelector('[data-testid="readiness-uncalibrated-badge"]');
    expect(badge).toBeTruthy();
    expect(badge?.textContent).toContain('opportunity forecast probability and weighted pipeline totals remain unchanged');

    const facts = host.querySelectorAll('[data-testid="readiness-facts"] li');
    expect(facts.length).toBe(2);
    expect(facts[0].textContent).toContain('Discovery call completed within 7 days');
    expect(facts[0].textContent).toContain('+40 pts');
  });

  it('A5.2: renders missing buyer role distinctly from negative facts, highlights next playbook question, and keeps OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE visible', async () => {
    getSellerReadiness = vi.fn(() => of(readinessFixture()));
    const host = await createComponent({ dealId: 42 });

    const missingSection = host.querySelector('[data-testid="readiness-missing-items"]');
    expect(missingSection?.textContent).toContain('Missing evidence (unverified, not negative)');
    expect(missingSection?.textContent).toContain('Purchase authority / buyer role not confirmed');
    expect(missingSection?.textContent).not.toMatch(/-\d+\s*pts/);

    const playbook = host.querySelector('[data-testid="readiness-playbook-question"]');
    expect(playbook?.textContent).toContain('Next playbook question');
    expect(playbook?.textContent).toContain('Who holds final purchase authority and budget sign-off?');

    const guard = host.querySelector('[data-testid="readiness-close-won-guard"]');
    expect(guard?.textContent).toContain('OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE');
    expect(guard?.textContent).toContain('accepted quote is required');
    expect(host.textContent).not.toContain('Linked quote');
  });

  it('renders accessible loading state (role="status") while readiness request is pending', async () => {
    const pending$ = new Subject<SellerReadinessResponseDto>();
    getSellerReadiness = vi.fn(() => pending$.asObservable());
    const host = await createComponent({ dealId: 42 });

    const loadingEl = host.querySelector('[data-testid="readiness-loading"]');
    expect(loadingEl?.getAttribute('role')).toBe('status');
    expect(loadingEl?.getAttribute('aria-live')).toBe('polite');
    expect(loadingEl?.querySelector('[role="progressbar"]')?.getAttribute('aria-label')).toBe(
      'Loading seller readiness',
    );

    pending$.next(readinessFixture());
    pending$.complete();
    fixture.detectChanges();

    expect(host.querySelector('[data-testid="readiness-loading"]')).toBeNull();
    expect(host.querySelector('[data-testid="readiness-score"]')?.textContent?.trim()).toBe('80 / 100');
  });

  it('renders empty state (role="status") when no readiness score or assessments are returned', async () => {
    getSellerReadiness = vi.fn(() =>
      of(
        readinessFixture({
          readinessScore: null,
          assessments: [],
          contributingFacts: [],
          missingItems: [],
          nextPlaybookQuestion: null,
        }),
      ),
    );
    const host = await createComponent({ dealId: 42 });

    const emptyEl = host.querySelector('[data-testid="readiness-empty"]');
    expect(emptyEl?.getAttribute('role')).toBe('status');
    expect(emptyEl?.textContent).toContain('No qualification readiness evidence is available yet');
  });

  it('renders 403 forbidden alert (role="alert") without leaking score data', async () => {
    getSellerReadiness = vi.fn(() =>
      throwError(() => ({ status: 403, error: { message: 'Access denied' } })),
    );
    const host = await createComponent({ dealId: 42 });

    const alertEl = host.querySelector('[data-testid="readiness-forbidden"]');
    expect(alertEl?.getAttribute('role')).toBe('alert');
    expect(alertEl?.textContent).toContain('do not have permission');
    expect(host.querySelector('[data-testid="readiness-score"]')).toBeNull();
  });

  it('renders error alert (role="alert") and retries cleanly on click', async () => {
    getSellerReadiness = vi
      .fn()
      .mockReturnValueOnce(
        throwError(() => ({ status: 503, error: { message: 'Analytics temporarily unavailable' } })),
      )
      .mockReturnValueOnce(of(readinessFixture()));
    const host = await createComponent({ dealId: 42 });

    const errorEl = host.querySelector('[data-testid="readiness-error"]');
    expect(errorEl?.getAttribute('role')).toBe('alert');
    expect(errorEl?.textContent).toContain('Analytics temporarily unavailable');

    const retryBtn = host.querySelector<HTMLButtonElement>('[data-testid="readiness-retry"]');
    retryBtn?.click();
    fixture.detectChanges();

    expect(getSellerReadiness).toHaveBeenCalledTimes(2);
    expect(host.querySelector('[data-testid="readiness-error"]')).toBeNull();
    expect(host.querySelector('[data-testid="readiness-score"]')?.textContent?.trim()).toBe('80 / 100');
  });
});
