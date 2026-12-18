import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of, Subject, throwError } from 'rxjs';
import { PricingExecutionService } from '@frontend/cpq-pricing-data-access';
import { PricingContext, PricingResult } from '@frontend/shared-models';
import { SimulatorPageComponent } from './simulator-page.component';
import {
  MOCK_PRICING_EXECUTE_OK,
  mockExecuteOk,
} from '../pricing-simulator.mock';

describe('Single simulator defaults', () => {
  let fixture: ComponentFixture<SimulatorPageComponent>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [SimulatorPageComponent],
      providers: [provideNoopAnimations(), provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(SimulatorPageComponent);
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  function demoCatalog({ matched = true, customerName = 'DEMO-Account-001' } = {}) {
    http.expectOne(r => r.url === '/api/v1/price-books' && r.params.get('region') === 'DEMO-NA')
      .flush({ content: [{ id: 17, region: 'DEMO-NA', currency: 'USD' }] });
    http.expectOne(r => r.url === '/api/v1/pricing-customers').flush({ content: [
      { name: 'Other customer', externalId: 'unrelated' },
      { name: customerName, externalId: 'seeded-id', region: 'NA' },
    ] });
    http.expectOne(r => r.url === '/api/v1/price-books/17/list-price'
      && r.params.get('sku') === 'DEMO-SKU-002' && r.params.get('currency') === 'USD')
      .flush({ matched });
    fixture.detectChanges();
  }

  it('never submits fixture IDs while loading or when there is no demo book', () => {
    const page = fixture.componentInstance;
    expect(page.form.getRawValue()).toMatchObject({ customerExternalId: '', productExternalId: '' });
    page.onSimulate();
    page.onAuditedExecute();
    http.expectNone(r => r.method === 'POST');
    http.expectOne(r => r.url === '/api/v1/price-books').flush({ content: [] });
    expect(page.form.invalid).toBe(true);
    page.form.patchValue({ customerExternalId: 'my-customer', productExternalId: 'my-sku' });
    expect(page.form.valid).toBe(true);
  });

  it('sends the seeded customer external ID and matching named seat to simulate only', () => {
    demoCatalog();
    fixture.nativeElement.querySelector('[data-testid="simulator-simulate"]').click();
    const req = http.expectOne('/api/v1/pricing/simulate');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toMatchObject({
      customerExternalId: 'seeded-id', region: 'DEMO-NA', currency: 'USD',
      lineItems: [{ productExternalId: 'DEMO-SKU-002', lineItemType: 'SAAS_SEAT_NAMED', quantity: 5 }],
    });
    req.flush(MOCK_PRICING_EXECUTE_OK);
    expect(fixture.componentInstance.result()?.success).toBe(true);
  });

  it('leaves the form empty when the seat has no price', () => {
    demoCatalog({ matched: false });
    expect(fixture.componentInstance.form.invalid).toBe(true);
  });

  it('never selects a different customer if the demo account is missing', () => {
    demoCatalog({ customerName: 'Other account' });
    expect(fixture.componentInstance.form.controls.customerExternalId.value).toBe('');
    fixture.componentInstance.onSimulate();
    http.expectNone(r => r.method === 'POST');
  });

  it('allows manual simulation if catalog access is unavailable', () => {
    http.expectOne(r => r.url === '/api/v1/price-books').flush({}, { status: 403, statusText: 'Forbidden' });
    const page = fixture.componentInstance;
    page.form.patchValue({ customerExternalId: 'manual', productExternalId: 'my-sku' });
    page.onSimulate();
    const request = http.expectOne('/api/v1/pricing/simulate');
    expect(request.request.body).toMatchObject({
      customerExternalId: 'manual', region: 'NA', lineItems: [{ productExternalId: 'my-sku' }],
    });
    request.flush(MOCK_PRICING_EXECUTE_OK);
  });

  it('does not replace user input when the catalog arrives late', () => {
    const input = fixture.nativeElement.querySelector('input[formControlName="customerExternalId"]');
    input.value = 'my-customer';
    input.dispatchEvent(new Event('input'));
    demoCatalog();
    expect(fixture.componentInstance.form.getRawValue()).toMatchObject({
      customerExternalId: 'my-customer', productExternalId: '', region: 'NA',
    });
  });
});

describe('SimulatorPageComponent', () => {
  let fixture: ComponentFixture<SimulatorPageComponent>;
  let component: SimulatorPageComponent;
  let simulateMock: ReturnType<typeof vi.fn>;
  let executeMock: ReturnType<typeof vi.fn>;
  let simulateBulkMock: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    simulateMock = vi.fn();
    executeMock = vi.fn();
    simulateBulkMock = vi.fn();
    await TestBed.configureTestingModule({
      imports: [SimulatorPageComponent],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: PricingExecutionService,
          useValue: {
            simulate: simulateMock,
            execute: executeMock,
            simulateBulk: simulateBulkMock,
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(SimulatorPageComponent);
    component = fixture.componentInstance;
    TestBed.inject(HttpTestingController).expectOne(r => r.url === '/api/v1/price-books').flush({ content: [] });
    component.form.patchValue({ customerExternalId: 'CUST-GOLD-001', productExternalId: 'PROD-001' });
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('renders page header and empty result state', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Pricing Simulator');
    expect(compiled.textContent).toContain('POST /api/v1/pricing/simulate');
    expect(compiled.textContent).not.toContain('POST /api/v1/pricing/execute');
    expect(compiled.querySelector('[data-testid="simulator-simulate"]')?.textContent).toContain('Simulate');
    expect(compiled.querySelector('[data-testid="simulator-audited-execute"]')?.textContent).toContain(
      'Audited execute',
    );
    expect(compiled.querySelector('[data-testid="simulator-compare-link"]')?.getAttribute('href')).toBe(
      '/rule-sets',
    );
    expect(compiled.querySelector('app-page-header')).toBeTruthy();
    expect(compiled.textContent).toContain('No simulation yet');
    expect(component.result()).toBeNull();
    expect(component.error()).toBeNull();
    expect(simulateMock).not.toHaveBeenCalled();
    expect(executeMock).not.toHaveBeenCalled();
  });

  it('shows the Single and Bulk modes and opens Single by default', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    const tabs = Array.from(compiled.querySelectorAll('[role="tab"]'));
    expect(tabs.map((tab) => tab.textContent?.trim())).toEqual(['Single', 'Bulk']);
    expect(tabs[0]?.getAttribute('aria-selected')).toBe('true');
    expect(tabs[1]?.getAttribute('aria-selected')).toBe('false');
    expect(compiled.textContent).toContain('No simulation yet');
    expect(simulateMock).not.toHaveBeenCalled();
    expect(executeMock).not.toHaveBeenCalled();
  });

  it('calls PricingExecutionService.simulate and shows a non-audited success panel', () => {
    const ok = mockExecuteOk({
      customerExternalId: 'CUST-GOLD-001',
      quoteExternalId: 'Q-SIM-001',
      region: 'NA',
      currency: 'USD',
      durationInMonths: 12,
      subscriptionType: 'NEW',
      lineItems: [
        {
          productExternalId: 'PROD-001',
          lineItemType: 'SAAS_SEAT_NAMED',
          quantity: 5,
        },
      ],
    });
    simulateMock.mockReturnValue(of(ok));

    component.onSimulate();
    fixture.detectChanges();

    expect(simulateMock).toHaveBeenCalledTimes(1);
    expect(executeMock).not.toHaveBeenCalled();
    const ctx = simulateMock.mock.calls[0][0] as PricingContext;
    expect(ctx.customerExternalId).toBe('CUST-GOLD-001');
    expect(ctx.lineItems[0]?.productExternalId).toBe('PROD-001');

    const result = component.result();
    expect(result).not.toBeNull();
    expect(result!.success).toBe(true);
    expect(result!.approvalState).toBe(MOCK_PRICING_EXECUTE_OK.approvalState);
    expect(component.error()).toBeNull();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Simulation OK');
    expect(compiled.textContent).toContain('not audited');
    expect(compiled.textContent).toContain('PROD-001');
    expect(compiled.querySelector('.success-banner')).toBeTruthy();
  });

  // SLDS 2 contract: §5.5 brand primary is a flat button; §5.7 panels are cards; §5.4 table header band.
  it('uses the SLDS 2 brand button, card panels and data-table header', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    const simulate = compiled.querySelector<HTMLButtonElement>('app-page-header button');
    expect(simulate?.getAttribute('mat-flat-button')).not.toBeNull();
    expect(simulate?.getAttribute('mat-raised-button')).toBeNull();
    expect(compiled.querySelectorAll('mat-card.panel')).toHaveLength(2);

    simulateMock.mockReturnValue(of(mockExecuteOk(component['toContext']())));
    component.onSimulate();
    fixture.detectChanges();
    expect(compiled.querySelectorAll('.metric .metric-label')).toHaveLength(3);
    expect(Array.from(compiled.querySelectorAll('.line-table th')).map((th) => th.textContent?.trim()))
      .toEqual(['Product', 'Qty', 'List', 'Unit', 'Final']);
  });

  it('passes quantity and list override into the simulate context', () => {
    simulateMock.mockReturnValue(
      of(
        mockExecuteOk({
          customerExternalId: 'CUST-GOLD-001',
          quoteExternalId: 'Q-SIM-001',
          region: 'NA',
          currency: 'USD',
          durationInMonths: 12,
          subscriptionType: 'NEW',
          lineItems: [
            {
              productExternalId: 'PROD-OVERRIDE',
              lineItemType: 'SAAS_SEAT_NAMED',
              quantity: 10,
              listPriceOverride: 50,
            },
          ],
        }),
      ),
    );

    component.form.patchValue({
      quantity: 10,
      listPriceOverride: 50,
      productExternalId: 'PROD-OVERRIDE',
    });
    component.onSimulate();
    fixture.detectChanges();

    const ctx = simulateMock.mock.calls[0][0] as PricingContext;
    expect(ctx.lineItems[0]?.lineItemType).toBe('SAAS_SEAT_NAMED');
    expect(ctx.lineItems[0]?.productExternalId).toBe('PROD-OVERRIDE');
    expect(ctx.lineItems[0]?.quantity).toBe(10);
    expect(ctx.lineItems[0]?.listPriceOverride).toBe(50);

    const line = component.result()!.lineResults![0];
    expect(line.productExternalId).toBe('PROD-OVERRIDE');
    expect(line.quantity).toBe(10);
    expect(line.listPrice).toBe(50);
    expect(line.finalPrice).toBe(500);
  });

  it.each([
    ['quantity', 2.5, 3, 'Enter a whole quantity.'],
    ['durationInMonths', 7.5, 7, 'Enter a whole number of months.'],
  ] as const)('blocks fractional %s before execution', (field, invalid, valid, message) => {
    simulateMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
    const control = component.form.controls[field];
    const host = fixture.nativeElement as HTMLElement;
    const simulate = host.querySelector<HTMLButtonElement>('app-page-header button')!;

    control.setValue(invalid);
    control.markAsTouched();
    fixture.detectChanges();
    expect.soft(simulate.disabled).toBe(true);
    expect.soft(host.querySelector('mat-error')?.textContent ?? '').toContain(message);
    component.onSimulate();
    expect.soft(simulateMock).not.toHaveBeenCalled();
    expect.soft(executeMock).not.toHaveBeenCalled();

    control.setValue(valid);
    fixture.detectChanges();
    expect(simulate.disabled).toBe(false);
  });

  it('formats each result in its submitted currency while draft currency changes', () => {
    const eur = new Subject<PricingResult>();
    simulateMock.mockReturnValueOnce(eur).mockReturnValueOnce(of(MOCK_PRICING_EXECUTE_OK));
    const host = fixture.nativeElement as HTMLElement;
    const net = () => host.querySelector('.metric-value')?.textContent?.trim();
    const arr = () => host.querySelectorAll('.metric-value')[1]?.textContent?.trim();
    const linePrices = () => [...host.querySelectorAll('tbody tr:first-child td')].slice(2);

    component.form.controls.currency.setValue('EUR');
    component.onSimulate();
    component.form.controls.currency.setValue('GBP');
    eur.next(MOCK_PRICING_EXECUTE_OK);
    eur.complete();
    fixture.detectChanges();
    expect.soft(net()).toContain('€');
    expect.soft(arr()).toContain('€');
    expect.soft(linePrices()).toHaveLength(3);
    expect.soft(linePrices().every(cell => cell.textContent?.includes('€'))).toBe(true);

    component.form.controls.currency.setValue('USD');
    fixture.detectChanges();
    expect.soft(net()).toContain('€');
    expect(simulateMock).toHaveBeenCalledTimes(1);
    expect(executeMock).not.toHaveBeenCalled();
    expect(simulateMock.mock.calls[0][0].currency).toBe('EUR');

    component.form.controls.currency.setValue('GBP');
    component.onSimulate();
    fixture.detectChanges();
    expect(net()).toContain('£');
    expect(simulateMock.mock.calls[1][0].currency).toBe('GBP');
  });

  it('shows error empty-state when execute HTTP fails', () => {
    simulateMock.mockReturnValue(
      throwError(() => ({ message: 'Gateway unreachable' })),
    );

    component.onSimulate();
    fixture.detectChanges();

    expect(component.result()).toBeNull();
    expect(component.error()).toBe('Gateway unreachable');
    expect(component.loading()).toBe(false);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Simulation failed');
    expect(compiled.textContent).toContain('Gateway unreachable');
    expect(compiled.querySelector('app-empty-state')).toBeTruthy();
    expect(compiled.querySelector('.success-banner')).toBeFalsy();
  });

  it('appends errorCode to HTTP failure empty-state as message [CODE]', () => {
    simulateMock.mockReturnValue(
      throwError(() => ({
        error: {
          message: 'Pricing simulate rejected',
          errorCode: 'PRICING_CONTEXT_INVALID',
        },
      })),
    );

    component.onSimulate();
    fixture.detectChanges();

    expect(component.result()).toBeNull();
    expect(component.error()).toBe(
      'Pricing simulate rejected [PRICING_CONTEXT_INVALID]',
    );

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Simulation failed');
    expect(compiled.textContent).toContain(
      'Pricing simulate rejected [PRICING_CONTEXT_INVALID]',
    );
  });

  it('shows error empty-state when execute returns success=false', () => {
    const failed: PricingResult = {
      success: false,
      errorMessage: 'No matching price book',
    };
    simulateMock.mockReturnValue(of(failed));

    component.onSimulate();
    fixture.detectChanges();

    expect(component.result()).toBeNull();
    expect(component.error()).toBe('No matching price book');

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Simulation failed');
    expect(compiled.textContent).toContain('No matching price book');
  });

  it('dismisses error empty-state', () => {
    component.setErrorForTest('Boom');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Boom');

    component.clearError();
    fixture.detectChanges();
    expect(component.error()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('No simulation yet');
  });

  it('does not simulate when form is invalid', () => {
    component.form.patchValue({ customerExternalId: '' });
    component.onSimulate();
    fixture.detectChanges();

    expect(simulateMock).not.toHaveBeenCalled();
    expect(executeMock).not.toHaveBeenCalled();
    expect(component.result()).toBeNull();
    expect(component.form.invalid).toBe(true);
  });

  it.each(['customerExternalId', 'productExternalId'] as const)(
    'blocks Single simulation for whitespace-only %s',
    (field) => {
      simulateMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
      component.form.controls[field].setValue(' \t ');
      fixture.detectChanges();

      const submit = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(
        '[data-testid="simulator-simulate"]',
      );
      expect(submit?.disabled).toBe(true);
      component.onSimulate();
      expect(simulateMock).not.toHaveBeenCalled();
      expect(executeMock).not.toHaveBeenCalled();
    },
  );

  it('trims padded nonblank IDs when executing the default context', () => {
    simulateMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
    component.form.patchValue({
      customerExternalId: '  CUST-GOLD-001  ',
      productExternalId: '\tPROD-001 ',
    });

    expect(component.form.valid).toBe(true);
    component.onSimulate();
    expect(simulateMock).toHaveBeenCalledWith({
      customerExternalId: 'CUST-GOLD-001',
      quoteExternalId: 'Q-SIM-001',
      region: 'NA',
      currency: 'USD',
      durationInMonths: 12,
      subscriptionType: 'NEW',
      lineItems: [{ productExternalId: 'PROD-001', lineItemType: 'SAAS_SEAT_NAMED', quantity: 5 }],
    } satisfies PricingContext);
    expect(executeMock).not.toHaveBeenCalled();
  });

  it('sends a named seat, a 12 month term, and the DEMO-NA price book on simulate', () => {
    simulateMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
    const lineType = component.form.get('lineItemType');
    expect(lineType).not.toBeNull();
    if (!lineType) {
      return;
    }
    lineType.setValue('SAAS_SEAT_NAMED');
    component.form.patchValue({ region: 'DEMO-NA', durationInMonths: 12, quantity: 100 });
    component.onSimulate();

    expect(simulateMock).toHaveBeenCalledTimes(1);
    const ctx = simulateMock.mock.calls[0][0] as PricingContext;
    expect(ctx.region).toBe('DEMO-NA');
    expect(ctx.durationInMonths).toBe(12);
    expect(ctx.lineItems[0]).toMatchObject({ lineItemType: 'SAAS_SEAT_NAMED', quantity: 100 });
    expect(executeMock).not.toHaveBeenCalled();
  });

  describe.each(['simulate', 'execute'] as const)('while %s is pending', (mode) => {
    it.each(['success', 'business failure', 'transport error'] as const)(
      'blocks overlapping clicks and form submissions and allows retry after %s',
      (outcome) => {
        const host = fixture.nativeElement as HTMLElement;
        const simulate = host.querySelector<HTMLButtonElement>('[data-testid="simulator-simulate"]');
        const execute = host.querySelector<HTMLButtonElement>('[data-testid="simulator-audited-execute"]');
        const form = host.querySelector('form');
        if (!simulate || !execute || !form) {
          throw new Error('Expected the Single form with Simulate and Audited execute buttons');
        }
        const [first, other] = mode === 'simulate' ? [simulate, execute] : [execute, simulate];
        const pending = new Subject<PricingResult>();
        simulateMock.mockReturnValue(pending);
        executeMock.mockReturnValue(pending);

        // Send all events before Angular updates either button's disabled binding.
        first.click();
        first.click();
        other.click();
        form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
        fixture.detectChanges();

        expect(simulateMock).toHaveBeenCalledTimes(mode === 'simulate' ? 1 : 0);
        expect(executeMock).toHaveBeenCalledTimes(mode === 'execute' ? 1 : 0);
        expect(simulateBulkMock).not.toHaveBeenCalled();
        expect(simulate.disabled).toBe(true);
        expect(execute.disabled).toBe(true);

        if (outcome === 'transport error') {
          pending.error({ message: 'Gateway unreachable' });
        } else {
          pending.next(outcome === 'success' ? MOCK_PRICING_EXECUTE_OK : { success: false });
          pending.complete();
        }
        fixture.detectChanges();
        expect(simulate.disabled).toBe(false);
        expect(execute.disabled).toBe(false);

        simulateMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
        executeMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
        other.click();
        expect(simulateMock).toHaveBeenCalledTimes(1);
        expect(executeMock).toHaveBeenCalledTimes(1);
        expect(component.result()).toEqual(MOCK_PRICING_EXECUTE_OK);
        expect(component.error()).toBeNull();
      },
    );
  });

  it('keeps audited execute as a separate labeled action', () => {
    executeMock.mockReturnValue(of(MOCK_PRICING_EXECUTE_OK));
    const button = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(
      '[data-testid="simulator-audited-execute"]',
    );
    expect(button).not.toBeNull();
    if (!button) {
      return;
    }
    button.click();
    fixture.detectChanges();

    expect(executeMock).toHaveBeenCalledTimes(1);
    expect(simulateMock).not.toHaveBeenCalled();
    const ctx = executeMock.mock.calls[0][0] as PricingContext;
    expect(ctx.lineItems[0]?.lineItemType).toBe('SAAS_SEAT_NAMED');
    expect(ctx.durationInMonths).toBe(12);
    expect(fixture.nativeElement.textContent).toContain('Audited execute OK');
  });

});
