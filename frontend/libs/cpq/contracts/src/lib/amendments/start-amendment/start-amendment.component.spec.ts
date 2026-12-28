import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { of, Subject, throwError } from 'rxjs';
import { StartAmendmentComponent } from './start-amendment.component';
import { LifecycleAmendmentService } from '../lifecycle-amendment.service';
import {
  AMENDMENT_CREATED_NAV_STATE,
  AmendmentViewDto,
  CreateAmendmentRequest,
} from '../lifecycle-amendment.models';

const CONTRACT_ID = '22222222-2222-4222-8222-222222222222';
const SUB_ID = '55555555-5555-4555-8555-555555555555';

const CREATED_DOC: AmendmentViewDto = {
  id: '99999999-9999-4999-8999-999999999999',
  contractId: CONTRACT_ID,
  provisionalNumber: 'P-NEW-1',
  amendmentSeq: null,
  amendmentNumber: null,
  status: 'DRAFT',
  version: 0,
  contentDigest: 'b'.repeat(64),
  approvalRef: null,
  signatureEnvelopeRef: null,
  tcvDelta: '500.00',
  arrDelta: '500.00',
  oneTimeTotal: '0.00',
  creditTotal: '0.00',
  revisions: [],
  lines: [],
};

describe('StartAmendmentComponent', () => {
  let fixture: ComponentFixture<StartAmendmentComponent>;
  let createAmendment: ReturnType<typeof vi.fn>;

  async function render() {
    createAmendment = vi.fn().mockReturnValue(of(CREATED_DOC));
    await TestBed.configureTestingModule({
      imports: [StartAmendmentComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: LifecycleAmendmentService, useValue: { createAmendment } },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: convertToParamMap({ id: CONTRACT_ID }) } },
        },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(StartAmendmentComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;

  it('defaults signaturePolicy to CLICK_THROUGH, excludes WET/E_SIGN, fixes intent to AMEND, and uses Opportunities copy', async () => {
    await render();
    const comp = fixture.componentInstance;

    expect(comp.form.controls.signaturePolicy.value).toBe('CLICK_THROUGH');
    expect(comp.signaturePolicies.map((p) => p.value)).toEqual(['CLICK_THROUGH', 'NOT_REQUIRED']);
    expect(comp.signaturePolicies.map((p) => p.value)).not.toContain('WET');
    expect(comp.signaturePolicies.map((p) => p.value)).not.toContain('E_SIGN');

    const intentInput = el().querySelector('[data-testid="amendment-intent-input"]') as HTMLInputElement;
    expect(intentInput.value).toBe('AMEND');
    expect(intentInput.readOnly).toBe(true);
    expect(el().textContent).toContain('Opportunities');
  });

  it('scope notice says renewal is unavailable here without stale acceptance gates', async () => {
    await render();

    const notice = el().querySelector('[data-testid="amend-first-notice"]') as HTMLElement;
    const copy = (notice.textContent ?? '').replace(/\s+/g, ' ');
    expect(copy).not.toMatch(/DRG-548|DRG-609|OQ9|gated/);
    expect(copy).toContain('Renewals are not available on this screen');
    expect(copy).toContain('amendment lines are not priced here');
    expect(copy).toContain('Opportunities');
  });

  it('keeps intent fixed to AMEND and offers no renewal action', async () => {
    await render();

    const intentInput = el().querySelector('[data-testid="amendment-intent-input"]') as HTMLInputElement;
    expect(intentInput.value).toBe('AMEND');
    expect(intentInput.readOnly).toBe(true);
    const actions = Array.from(el().querySelectorAll('button, a, [role="button"]'));
    expect(actions.length).toBeGreaterThan(0);
    expect(actions.filter((a) => /renew/i.test(a.textContent ?? ''))).toEqual([]);
  });

  it('keeps the query params when cancelling back to the amendment list', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture.componentInstance.cancel();
    expect(navigate).toHaveBeenCalledWith(['/contracts', CONTRACT_ID, 'amendments'], { queryParamsHandling: 'preserve' });
  });

  it('adds and removes amendment line rows cleanly', async () => {
    await render();
    const comp = fixture.componentInstance;
    expect(comp.linesArray.length).toBe(1);

    const addBtn = el().querySelector('[data-testid="add-amendment-line-btn"]') as HTMLButtonElement;
    addBtn.click();
    fixture.detectChanges();
    expect(comp.linesArray.length).toBe(2);
    expect(comp.linesArray.at(1).controls.action.value).toBe('ADD');

    const removeBtn = el().querySelector('[data-testid="remove-amendment-line-1"]') as HTMLButtonElement;
    removeBtn.click();
    fixture.detectChanges();
    expect(comp.linesArray.length).toBe(1);
  });

  it('submits payload with fixed AMEND intent and Idempotency-Key, and navigates to created amendment detail', async () => {
    await render();
    const comp = fixture.componentInstance;
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);

    comp.linesArray.at(0).patchValue({
      action: 'UPDATE',
      targetSubscriptionId: SUB_ID,
      sourceAcceptedLineUuid: 'src-line-1',
      observedCommercialRevision: 3,
      startQty: '10',
      deltaQty: '5',
      endQty: '15',
      effectiveFrom: '2026-12-08',
      effectiveTo: '2027-12-07',
    });
    fixture.detectChanges();

    comp.submit();

    expect(createAmendment).toHaveBeenCalledTimes(1);
    const [calledContractId, payload, idemKey] = createAmendment.mock.calls[0] as [
      string,
      CreateAmendmentRequest,
      string,
    ];
    expect(calledContractId).toBe(CONTRACT_ID);
    expect(payload.intent).toBe('AMEND');
    expect(payload.signaturePolicy).toBe('CLICK_THROUGH');
    expect(payload.lines).toHaveLength(1);
    expect(payload.lines[0].sourceAcceptedLineUuid).toBe('src-line-1');
    expect(idemKey).toBeTruthy();
    expect(navigate).toHaveBeenCalledWith(
      ['/contracts', CONTRACT_ID, 'amendments', CREATED_DOC.id],
      { queryParamsHandling: 'preserve', state: { [AMENDMENT_CREATED_NAV_STATE]: true } },
    );
  });

  it('preserves Idempotency-Key and changeLineRef on unchanged retry, regenerates key on edit, and assigns fresh changeLineRef only to new rows', async () => {
    await render();
    const comp = fixture.componentInstance;
    createAmendment.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 409,
            error: { errorCode: 'IDEMPOTENCY_CONFLICT', message: 'Conflict on retry' },
          }),
      ),
    );

    comp.linesArray.at(0).patchValue({
      action: 'ADD',
      targetSubscriptionId: SUB_ID,
      sourceAcceptedLineUuid: '',
      observedCommercialRevision: 1,
      startQty: '0',
      deltaQty: '2',
      endQty: '2',
      effectiveFrom: '2026-12-08',
    });

    comp.submit();
    fixture.detectChanges();
    const firstPayload = createAmendment.mock.calls[0][1] as CreateAmendmentRequest;
    const firstKey = createAmendment.mock.calls[0][2] as string;
    const firstLineRef = firstPayload.lines[0].changeLineRef;
    expect(firstLineRef).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,
    );
    expect(el().querySelector('[data-testid="start-amendment-error"]')?.textContent).toContain(
      'IDEMPOTENCY_CONFLICT',
    );

    // Retry without editing keeps BOTH the exact same Idempotency-Key AND the exact same payload / changeLineRef
    comp.submit();
    const retryPayload = createAmendment.mock.calls[1][1] as CreateAmendmentRequest;
    const retryKey = createAmendment.mock.calls[1][2] as string;
    expect(retryKey).toBe(firstKey);
    expect(retryPayload).toEqual(firstPayload);
    expect(retryPayload.lines[0].changeLineRef).toBe(firstLineRef);

    // Editing a header field regenerates Idempotency-Key while keeping the existing row's changeLineRef stable
    comp.form.controls.currency.setValue('EUR');
    comp.submit();
    const editedPayload = createAmendment.mock.calls[2][1] as CreateAmendmentRequest;
    const editedKey = createAmendment.mock.calls[2][2] as string;
    expect(editedKey).not.toBe(firstKey);
    expect(editedPayload.currency).toBe('EUR');
    expect(editedPayload.lines[0].changeLineRef).toBe(firstLineRef);

    // Adding a new row regenerates Idempotency-Key, preserves row 0 changeLineRef, and assigns a distinct UUID to row 1
    comp.addLine();
    comp.linesArray.at(1).patchValue({
      action: 'ADD',
      targetSubscriptionId: SUB_ID,
      sourceAcceptedLineUuid: '',
      observedCommercialRevision: 1,
      startQty: '0',
      deltaQty: '3',
      endQty: '3',
      effectiveFrom: '2026-12-08',
    });
    comp.submit();
    const multiLinePayload = createAmendment.mock.calls[3][1] as CreateAmendmentRequest;
    const multiLineKey = createAmendment.mock.calls[3][2] as string;
    expect(multiLineKey).not.toBe(editedKey);
    expect(multiLinePayload.lines).toHaveLength(2);
    expect(multiLinePayload.lines[0].changeLineRef).toBe(firstLineRef);
    expect(multiLinePayload.lines[1].changeLineRef).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,
    );
    expect(multiLinePayload.lines[1].changeLineRef).not.toBe(firstLineRef);
  });

  it('blocks submit client-side when UPDATE line omits sourceAcceptedLineUuid', async () => {
    await render();
    const comp = fixture.componentInstance;
    comp.linesArray.at(0).patchValue({
      action: 'UPDATE',
      targetSubscriptionId: SUB_ID,
      sourceAcceptedLineUuid: '',
    });

    comp.submit();
    fixture.detectChanges();

    expect(createAmendment).not.toHaveBeenCalled();
    const alert = el().querySelector('[role="alert"]')?.textContent ?? '';
    expect(alert).toContain('Line 1: Source accepted line UUID is required for UPDATE.');
    expect(alert).not.toContain('sourceAcceptedLineUuid');
  });

  const q = (testId: string) => el().querySelector(`[data-testid="${testId}"]`) as HTMLElement;
  const submitViaButton = () => {
    const button = q('create-amendment-submit') as HTMLButtonElement;
    button.focus();
    button.click();
    fixture.detectChanges();
  };

  describe('accessibility', () => {
    beforeEach(() => document.body.replaceChildren());

    async function renderAttached() {
      await render();
      document.body.appendChild(el());
    }

    const validLine = { targetSubscriptionId: SUB_ID, sourceAcceptedLineUuid: 'src-1' };

    it('names every missing required field, marks and describes the inputs, and focuses the first', async () => {
      await renderAttached();
      fixture.componentInstance.form.controls.currency.setValue('');
      submitViaButton();

      const alert = q('start-amendment-error').textContent ?? '';
      expect(alert).toContain('Currency');
      expect(alert).toContain('Line 1 Target subscription ID (UUID)');
      expect(alert).toContain('Line 1 Source accepted line UUID');
      expect(alert).not.toContain('sourceAcceptedLineUuid');
      for (const id of ['currency-input', 'line-subscription-0', 'line-source-uuid-0']) {
        const input = q(id);
        expect(input.getAttribute('aria-invalid')).toBe('true');
        const described = (input.getAttribute('aria-describedby') ?? '')
          .split(' ')
          .map((ref) => document.getElementById(ref)?.textContent ?? '')
          .join(' ');
        expect(described).toMatch(/required/i);
      }
      expect(document.activeElement).toBe(q('currency-input'));
      expect(createAmendment).not.toHaveBeenCalled();
    });

    it('does not tell a negative-capable Delta qty to be 0 or more', async () => {
      await renderAttached();
      fixture.componentInstance.linesArray.at(0).patchValue({ ...validLine, deltaQty: 'abc' });
      submitViaButton();

      const described = (q('line-delta-qty-0').getAttribute('aria-describedby') ?? '')
        .split(' ')
        .map((ref) => document.getElementById(ref)?.textContent ?? '')
        .join(' ');
      expect(described).toContain('Enter a number with up to 4 decimals.');
      expect(described).not.toContain('0 or more');
    });

    it('clears aria-invalid once an empty required field is filled', async () => {
      await renderAttached();
      fixture.componentInstance.form.controls.currency.setValue('');
      submitViaButton();
      expect(q('currency-input').getAttribute('aria-invalid')).toBe('true');

      fixture.componentInstance.form.controls.currency.setValue('USD');
      fixture.componentRef.changeDetectorRef.markForCheck();
      fixture.detectChanges();
      expect(q('currency-input').getAttribute('aria-invalid')).not.toBe('true');
    });

    it('flags effectiveTo before effectiveFrom on the field itself', async () => {
      await renderAttached();
      fixture.componentInstance.linesArray.at(0).patchValue({
        ...validLine,
        effectiveFrom: '2026-12-08',
        effectiveTo: '2026-12-01',
      });
      submitViaButton();

      expect(q('line-effective-to-0').getAttribute('aria-invalid')).toBe('true');
      expect(document.activeElement).toBe(q('line-effective-to-0'));
    });

    it('announces the submitting state, keeps focus on the button and ignores a second submit', async () => {
      await renderAttached();
      createAmendment.mockReturnValue(new Subject());
      fixture.componentInstance.linesArray.at(0).patchValue(validLine);
      submitViaButton();

      const button = q('create-amendment-submit') as HTMLButtonElement;
      expect(q('submit-status').getAttribute('role')).toBe('status');
      expect(q('submit-status').textContent).toContain('Creating amendment');
      expect(button.getAttribute('aria-disabled')).toBe('true');
      expect(button.disabled).toBe(false);
      expect(document.activeElement).toBe(button);
      button.click();
      expect(createAmendment).toHaveBeenCalledTimes(1);
    });

    it('shows an API error as an alert and moves focus to it', async () => {
      await renderAttached();
      createAmendment.mockReturnValue(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 500,
              error: { errorCode: 'SERVER_BROKE', message: 'Try again later' },
            }),
        ),
      );
      fixture.componentInstance.linesArray.at(0).patchValue(validLine);
      submitViaButton();

      const alert = q('start-amendment-error');
      expect(alert.getAttribute('role')).toBe('alert');
      expect(alert.textContent).toContain('SERVER_BROKE');
      expect(document.activeElement).toBe(alert);
      expect(q('submit-status').textContent?.trim()).toBe('');
    });

    it('keeps focus on the page after removing a line', async () => {
      await renderAttached();
      q('add-amendment-line-btn').click();
      fixture.detectChanges();
      const remove = q('remove-amendment-line-1');
      remove.focus();
      remove.click();
      fixture.detectChanges();

      expect(document.activeElement).toBe(q('add-amendment-line-btn'));
    });

    it('lets field subscripts grow so wrapped hints do not overlap the next row', async () => {
      await render();
      const fields = Array.from(el().querySelectorAll('.line-grid mat-form-field'));
      expect(fields.length).toBeGreaterThan(0);
      for (const field of fields) {
        expect(field.querySelector('.mat-mdc-form-field-subscript-dynamic-size')).not.toBeNull();
      }
    });

    it('uses on-screen labels in the field error and in cross-field banner messages', async () => {
      await renderAttached();
      const comp = fixture.componentInstance;
      comp.linesArray.at(0).patchValue({ targetSubscriptionId: SUB_ID });
      submitViaButton();
      expect(q('amendment-line-0').textContent).toContain('Source accepted line UUID is required for UPDATE.');
      expect(q('start-amendment-error').textContent).not.toContain('sourceAcceptedLineUuid');

      comp.linesArray.at(0).patchValue({ ...validLine, effectiveFrom: '2026-12-08', effectiveTo: '2026-12-01' });
      submitViaButton();
      expect(q('start-amendment-error').textContent).toContain('Line 1: Effective to cannot be before Effective from.');
    });

    it('explains the disabled Remove line button visibly and keeps it keyboard reachable', async () => {
      await renderAttached();
      const remove = q('remove-amendment-line-0') as HTMLButtonElement;
      expect(remove.getAttribute('aria-disabled')).toBe('true');
      expect(remove.disabled).toBe(false);
      const hintId = remove.getAttribute('aria-describedby') ?? '';
      expect(document.getElementById(hintId)?.textContent).toContain('An amendment needs at least one line.');
      remove.click();
      expect(fixture.componentInstance.linesArray.length).toBe(1);

      q('add-amendment-line-btn').click();
      fixture.detectChanges();
      for (const id of ['remove-amendment-line-0', 'remove-amendment-line-1']) {
        expect(q(id).getAttribute('aria-disabled')).not.toBe('true');
        expect(q(id).getAttribute('aria-describedby')).toBeNull();
      }
      expect(el().textContent).not.toContain('An amendment needs at least one line.');
    });
  });
});
