import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, of, Subject, throwError } from 'rxjs';
import { AmendmentDetailComponent } from './amendment-detail.component';
import { LifecycleAmendmentService } from '../lifecycle-amendment.service';
import { AmendmentViewDto } from '../lifecycle-amendment.models';

const CONTRACT_ID = '22222222-2222-4222-8222-222222222222';
const AMENDMENT_ID = '11111111-1111-4111-8111-111111111111';

function makeDoc(overrides: Partial<AmendmentViewDto> = {}): AmendmentViewDto {
  return {
    id: AMENDMENT_ID,
    contractId: CONTRACT_ID,
    provisionalNumber: 'P-2026-001',
    amendmentSeq: null,
    amendmentNumber: null,
    status: 'DRAFT',
    version: 1,
    contentDigest: 'c'.repeat(64),
    approvalRef: null,
    signatureEnvelopeRef: null,
    tcvDelta: '1200.00',
    arrDelta: '1200.00',
    oneTimeTotal: '0.00',
    creditTotal: '0.00',
    revisions: [],
    lines: [
      {
        changeLineRef: 'line-1',
        revisionNo: 1,
        productExternalId: 'sku-seat',
        pricebookVersion: 'pb-2026',
        configurationHash: null,
        policyDecisionId: 'dec-1',
        businessCategory: 'UPSELL',
        sourceAcceptedLineUuid: 'src-line-1',
      },
    ],
    signaturePolicy: 'CLICK_THROUGH',
    intent: 'AMEND',
    ...overrides,
  };
}

describe('AmendmentDetailComponent', () => {
  let fixture: ComponentFixture<AmendmentDetailComponent>;
  let serviceMock: {
    getAmendment: ReturnType<typeof vi.fn>;
    submitAmendment: ReturnType<typeof vi.fn>;
    recordApproval: ReturnType<typeof vi.fn>;
    acceptAmendment: ReturnType<typeof vi.fn>;
    sendForSignature: ReturnType<typeof vi.fn>;
    executeAmendment: ReturnType<typeof vi.fn>;
    withdrawAmendment: ReturnType<typeof vi.fn>;
  };

  async function render(doc$: Observable<AmendmentViewDto> = of(makeDoc())) {
    serviceMock = {
      getAmendment: vi.fn().mockReturnValue(doc$),
      submitAmendment: vi.fn().mockReturnValue(of(makeDoc({ status: 'IN_REVIEW', version: 2 }))),
      recordApproval: vi.fn().mockReturnValue(of(makeDoc({ status: 'APPROVED', version: 3 }))),
      acceptAmendment: vi.fn().mockReturnValue(of(makeDoc({ status: 'ACCEPTED', version: 4 }))),
      sendForSignature: vi
        .fn()
        .mockReturnValue(of(makeDoc({ status: 'OUT_FOR_SIGNATURE', version: 4 }))),
      executeAmendment: vi
        .fn()
        .mockReturnValue(of(makeDoc({ status: 'EXECUTED', amendmentNumber: 'C-A001', version: 5 }))),
      withdrawAmendment: vi.fn().mockReturnValue(of(makeDoc({ status: 'WITHDRAWN', version: 2 }))),
    };

    await TestBed.configureTestingModule({
      imports: [AmendmentDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: LifecycleAmendmentService, useValue: serviceMock },
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: convertToParamMap({ id: CONTRACT_ID, amendmentId: AMENDMENT_ID }),
            },
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(AmendmentDetailComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;

  it('shows DRAFT submit action and surfaces 409 LEGAL_REVIEW_REQUIRED banner without mutating status', async () => {
    await render(of(makeDoc({ status: 'DRAFT', version: 1 })));
    serviceMock.submitAmendment.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 409,
            error: {
              errorCode: 'LEGAL_REVIEW_REQUIRED',
              message: 'Non-price header edit requires legal review',
            },
          }),
      ),
    );

    const submitBtn = el().querySelector('[data-testid="submit-amendment-btn"]') as HTMLButtonElement;
    expect(submitBtn).toBeTruthy();
    expect(el().querySelector('[data-testid="execute-amendment-btn"]')).toBeNull();

    submitBtn.click();
    fixture.detectChanges();

    expect(serviceMock.submitAmendment).toHaveBeenCalledWith(AMENDMENT_ID, 1, expect.any(String));
    expect(fixture.componentInstance.amendment()?.status).toBe('DRAFT');
    const alert = el().querySelector('[data-testid="amendment-action-error"]');
    expect(alert?.textContent).toContain('LEGAL_REVIEW_REQUIRED');
    expect(alert?.textContent).toContain('Non-price header edit requires legal review');
  });

  it('keeps the query params when going back to the amendment list', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture.componentInstance.backToList();
    expect(navigate).toHaveBeenCalledWith(['/contracts', CONTRACT_ID, 'amendments'], { queryParamsHandling: 'preserve' });
  });

  it('validates approvalRef on IN_REVIEW before calling recordApproval', async () => {
    await render(of(makeDoc({ status: 'IN_REVIEW', version: 2 })));

    const approveBtn = el().querySelector('[data-testid="record-approval-btn"]') as HTMLButtonElement;
    approveBtn.click();
    fixture.detectChanges();

    expect(serviceMock.recordApproval).not.toHaveBeenCalled();
    expect(el().querySelector('[data-testid="amendment-action-error"]')?.textContent).toContain(
      'VALIDATION_REJECTED',
    );

    fixture.componentInstance.approvalRefControl.setValue('APR-2026-01');
    approveBtn.click();
    fixture.detectChanges();

    expect(serviceMock.recordApproval).toHaveBeenCalledWith(
      AMENDMENT_ID,
      2,
      'APR-2026-01',
      expect.any(String),
    );
    expect(fixture.componentInstance.amendment()?.status).toBe('APPROVED');
  });

  it('wires accept, send-for-signature, execute, and withdraw actions according to status', async () => {
    await render(of(makeDoc({ status: 'APPROVED', version: 3 })));
    (el().querySelector('[data-testid="accept-amendment-btn"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(serviceMock.acceptAmendment).toHaveBeenCalledWith(AMENDMENT_ID, 3, expect.any(String));
    expect(fixture.componentInstance.amendment()?.status).toBe('ACCEPTED');

    (el().querySelector('[data-testid="execute-amendment-btn"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(serviceMock.executeAmendment).toHaveBeenCalledWith(AMENDMENT_ID, 4, expect.any(String));
    expect(fixture.componentInstance.amendment()?.status).toBe('EXECUTED');
    expect(el().querySelector('[data-testid="withdraw-amendment-btn"]')).toBeNull();
  });

  it('supports send-for-signature and withdraw from APPROVED state', async () => {
    await render(of(makeDoc({ status: 'APPROVED', version: 3 })));
    (el().querySelector('[data-testid="send-signature-btn"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(serviceMock.sendForSignature).toHaveBeenCalledWith(AMENDMENT_ID, 3, expect.any(String));

    (el().querySelector('[data-testid="withdraw-amendment-btn"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(serviceMock.withdrawAmendment).toHaveBeenCalledWith(AMENDMENT_ID, 4, expect.any(String));
    expect(fixture.componentInstance.amendment()?.status).toBe('WITHDRAWN');
  });

  it('renders role=alert error banner on 404/503 load failure', async () => {
    await render(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 404,
            error: { errorCode: 'NOT_FOUND', message: 'Amendment not found' },
          }),
      ),
    );
    const alert = el().querySelector('[data-testid="amendment-load-error"]');
    expect(alert?.textContent).toContain('NOT_FOUND');
    expect(alert?.textContent).toContain('Amendment not found');
  });

  const live = () => el().querySelector('[data-testid="amendment-status"]')!;
  const button = (id: string) => el().querySelector<HTMLButtonElement>(`[data-testid="${id}"]`)!;

  function clickFocused(btn: HTMLButtonElement) {
    document.body.appendChild(el());
    btn.focus();
    btn.click();
    fixture.detectChanges();
  }

  const expectFocusKept = () => {
    expect(document.activeElement?.getAttribute('aria-label')).toBe('Amendment status');
    el().remove();
  };

  it.each([
    ['IN_REVIEW', 'record-approval-btn', 'Approval recorded.'],
    ['APPROVED', 'accept-amendment-btn', 'Amendment accepted.'],
    ['ACCEPTED', 'execute-amendment-btn', 'Amendment executed.'],
    ['DRAFT', 'withdraw-amendment-btn', 'Amendment withdrawn.'],
    ['DRAFT', 'submit-amendment-btn', 'Submitted for review.'],
    ['APPROVED', 'send-signature-btn', 'Sent for signature.'],
  ] as const)('announces success and keeps focus from %s via %s', async (status, id, message) => {
    await render(of(makeDoc({ status })));
    fixture.componentInstance.approvalRefControl.setValue('APR-1');
    const region = live();
    clickFocused(button(id));
    expect(live()).toBe(region);
    expect(live().getAttribute('role')).toBe('status');
    expect(live().textContent).toContain(message);
    expectFocusKept();
  });

  it('links disabled actions to the busy status and announces no success on failure', async () => {
    await render(of(makeDoc({ status: 'APPROVED' })));
    const pending = new Subject<AmendmentViewDto>();
    serviceMock.acceptAmendment.mockReturnValue(pending);
    clickFocused(button('accept-amendment-btn'));
    expect(live().textContent).toContain('Updating amendment');
    expect(button('accept-amendment-btn').getAttribute('aria-describedby')).toBe(live().id);
    pending.error(new HttpErrorResponse({ status: 409 }));
    fixture.detectChanges();
    expect(live().textContent?.trim()).toBe('');
    expect(button('accept-amendment-btn').hasAttribute('aria-describedby')).toBe(false);
    expectFocusKept();
  });

  it('clears an earlier success notice when approval validation fails', async () => {
    await render(of(makeDoc({ status: 'DRAFT' })));
    button('submit-amendment-btn').click();
    fixture.detectChanges();
    button('record-approval-btn').click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="amendment-action-error"]')).toBeTruthy();
    expect(live().textContent?.trim()).toBe('');
  });

  it.each([
    ['DRAFT', 'submit-amendment-btn', 'submitAmendment'],
    ['APPROVED', 'send-signature-btn', 'sendForSignature'],
    ['IN_REVIEW', 'record-approval-btn', 'recordApproval'],
    ['ACCEPTED', 'execute-amendment-btn', 'executeAmendment'],
    ['DRAFT', 'withdraw-amendment-btn', 'withdrawAmendment'],
  ] as const)(
    'explains the disabled state and announces only the failure from %s via %s',
    async (status, id, method) => {
      await render(of(makeDoc({ status })));
      const pending = new Subject<AmendmentViewDto>();
      serviceMock[method].mockReturnValue(pending);
      fixture.componentInstance.approvalRefControl.setValue('APR-1');
      button(id).click();
      fixture.detectChanges();
      expect(button(id).disabled).toBe(true);
      expect(button(id).getAttribute('aria-describedby')).toBe(live().id);
      pending.error(new HttpErrorResponse({ status: 409 }));
      fixture.detectChanges();
      expect(el().querySelector('[data-testid="amendment-action-error"]')).toBeTruthy();
      expect(live().textContent?.trim()).toBe('');
      expect(fixture.componentInstance.amendment()?.status).toBe(status);
    },
  );

  it('announces loading in a status region', async () => {
    await render(new Subject<AmendmentViewDto>());
    expect(live().getAttribute('role')).toBe('status');
    expect(live().textContent).toContain('Loading amendment document');
  });

  it('shows the 503 load error and Retry reloads while keeping focus', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 503 })));
    const alert = el().querySelector('[data-testid="amendment-load-error"]')!;
    expect(alert.textContent).toContain('unavailable');
    serviceMock.getAmendment.mockReturnValue(of(makeDoc()));
    clickFocused(alert.querySelector('button')!);
    expect(serviceMock.getAmendment).toHaveBeenCalledTimes(2);
    expect(button('submit-amendment-btn')).toBeTruthy();
    expectFocusKept();
  });

  it('shows the empty state when there are no lines', async () => {
    await render(of(makeDoc({ lines: [] })));
    expect(el().textContent).toContain('No amendment lines');
  });

  it('does not present lines as openable records', async () => {
    await render();
    expect(el().textContent).not.toContain('Press Enter to open the record');
    expect(el().querySelector('tr[mat-row][tabindex]')).toBeNull();
    expect(el().querySelector('table')?.getAttribute('aria-label')).toBe('Amendment lines');
  });
});
