import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { type Observer, of, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { PricingExecutionService } from '@frontend/cpq-pricing-data-access';
import { BulkPricingSimulationResponse, CRM_STATUS_TONES, PricingContext } from '@frontend/shared-models';
import { BulkSimulatorComponent } from './bulk-simulator.component';
import {
  MOCK_BULK_CONTEXTS,
  MOCK_PRICING_CONTEXT,
  mockBulkPartialResponse,
} from '../pricing-simulator.mock';

/**
 * BC-03-10A BulkSimulatorComponent:
 * - invalid JSON → alert matching /invalid json/i, simulateBulk not called
 * - fewer than 2 contexts → alert matching /at least 2 pricing contexts/i
 * - summary test id `bulk-summary` with
 *   "Total requests: N", "Successful requests: N", "Failed requests: N"
 * - result rows in `[data-testid="data-table"]` with quote ids, status
 *   words Success / Failed, the success product id, and the failure message
 */

const INVALID_JSON = /invalid json/i;
const TOO_FEW_CONTEXTS = /at least 2 pricing contexts/i;

describe('BulkSimulatorComponent', () => {
  let fixture: ComponentFixture<BulkSimulatorComponent>;
  let simulateBulkMock: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    simulateBulkMock = vi.fn().mockReturnValue(of(mockBulkPartialResponse()));

    await TestBed.configureTestingModule({
      imports: [BulkSimulatorComponent],
      providers: [
        provideNoopAnimations(),
        {
          provide: PricingExecutionService,
          useValue: {
            simulateBulk: simulateBulkMock,
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(BulkSimulatorComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  function host(): HTMLElement {
    const root = (fixture.nativeElement as HTMLElement).querySelector(
      '[data-testid="bulk-simulator"]',
    );
    expect(root).toBeTruthy();
    return root as HTMLElement;
  }

  function jsonInput(): HTMLTextAreaElement {
    const textarea = host().querySelector(
      '[data-testid="bulk-json-input"]',
    );
    expect(textarea).toBeInstanceOf(HTMLTextAreaElement);
    return textarea as HTMLTextAreaElement;
  }

  function setJson(raw: string): void {
    const textarea = jsonInput();
    textarea.value = raw;
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    fixture.detectChanges();
  }

  function clickControl(testId: string): void {
    const button = host().querySelector(`[data-testid="${testId}"]`);
    expect(button).toBeInstanceOf(HTMLButtonElement);
    (button as HTMLButtonElement).click();
    fixture.detectChanges();
  }

  function alertText(): string {
    return host().querySelector('[role="alert"]')?.textContent ?? '';
  }

  function readContexts(raw: string): PricingContext[] {
    const parsed: unknown = JSON.parse(raw);
    if (Array.isArray(parsed)) {
      return parsed as PricingContext[];
    }
    const wrapped = parsed as { contexts?: PricingContext[] };
    return wrapped.contexts ?? [];
  }

  function component(): BulkSimulatorComponent {
    return fixture.componentInstance;
  }

  it('exposes the bulk simulator root and hides the result table before a run (BC-03-10A)', () => {
    // Arrange
    const root = host();

    // Act — initial detectChanges already ran

    // Assert
    expect(root.querySelector('[data-testid="bulk-json-input"]')).toBeTruthy();
    expect(root.querySelector('[data-testid="bulk-simulate"]')).toBeTruthy();
    expect(root.querySelector('[data-testid="bulk-load-sample"]')).toBeTruthy();
    expect(root.querySelector('[data-testid="data-table"]')).toBeNull();
    expect(root.querySelector('[data-testid="bulk-summary"]')).toBeNull();
    expect(root.querySelector('[role="alert"]')).toBeNull();
    expect(simulateBulkMock).not.toHaveBeenCalled();
  });

  it.each(['{not json', '', '   '])(
    'rejects invalid JSON %j and does not call simulateBulk (BC-03-10A)',
    (raw) => {
      // Arrange
      setJson(raw);

      // Act
      clickControl('bulk-simulate');

      // Assert
      expect(alertText()).toMatch(INVALID_JSON);
      expect(host().querySelector('[data-testid="data-table"]')).toBeNull();
      expect(simulateBulkMock).not.toHaveBeenCalled();
    },
  );

  it.each([
    {
      label: 'an empty array',
      json: '[]',
    },
    {
      label: 'a one-context array',
      json: JSON.stringify([MOCK_PRICING_CONTEXT]),
    },
    {
      label: 'a contexts wrapper with one entry',
      json: JSON.stringify({ contexts: [MOCK_PRICING_CONTEXT] }),
    },
    {
      label: 'a single context object',
      json: JSON.stringify(MOCK_PRICING_CONTEXT),
    },
  ])(
    'rejects $label and does not call simulateBulk (BC-03-10A)',
    ({ json }) => {
      // Arrange
      setJson(json);

      // Act
      clickControl('bulk-simulate');

      // Assert
      expect(alertText()).toMatch(TOO_FEW_CONTEXTS);
      expect(alertText()).not.toMatch(INVALID_JSON);
      expect(host().querySelector('[data-testid="data-table"]')).toBeNull();
      expect(simulateBulkMock).not.toHaveBeenCalled();
    },
  );

  it('calls simulateBulk once with contexts parsed from a JSON array (BC-03-10A)', () => {
    // Arrange
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));

    // Act
    clickControl('bulk-simulate');

    // Assert
    expect(simulateBulkMock).toHaveBeenCalledTimes(1);
    expect(simulateBulkMock).toHaveBeenCalledWith({
      contexts: MOCK_BULK_CONTEXTS,
    });
    expect(alertText()).toBe('');
  });

  it('calls simulateBulk once with contexts parsed from a contexts wrapper (BC-03-10A)', () => {
    // Arrange
    setJson(JSON.stringify({ contexts: MOCK_BULK_CONTEXTS }));

    // Act
    clickControl('bulk-simulate');

    // Assert
    expect(simulateBulkMock).toHaveBeenCalledTimes(1);
    expect(simulateBulkMock).toHaveBeenCalledWith({
      contexts: MOCK_BULK_CONTEXTS,
    });
    expect(alertText()).toBe('');
  });

  it('renders summary counts and result rows for a partial bulk response (BC-03-10A)', () => {
    // Arrange
    const response = mockBulkPartialResponse();
    simulateBulkMock.mockReturnValue(of(response));
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));

    // Act
    clickControl('bulk-simulate');

    // Assert
    expect(simulateBulkMock).toHaveBeenCalledTimes(1);

    const summary = host().querySelector('[data-testid="bulk-summary"]');
    expect(summary).toBeTruthy();
    const summaryText = summary?.textContent ?? '';
    expect(summaryText).toMatch(/Total requests:\s*2/);
    expect(summaryText).toMatch(/Successful requests:\s*1/);
    expect(summaryText).toMatch(/Failed requests:\s*1/);

    expect(host().querySelector('[data-testid="data-table"]')).toBeTruthy();
    expect(host().querySelector('[role="alert"]')).toBeNull();

    const rows = component().rows();
    expect(rows).toHaveLength(2);
    expect(rows[0].quoteExternalId).toBe('Q-SIM-001');
    expect(rows[0].status).toBe('Success');
    expect(rows[0].productExternalId).toBe('PROD-001');
    expect(rows[1].quoteExternalId).toBe('Q-SIM-002');
    expect(rows[1].status).toBe('Failed');
    expect(rows[1].errorMessage).toBe('No matching price book');
  });

  it.each([
    {
      input: {
        ...MOCK_BULK_CONTEXTS[1],
        lineItems: [null, ...MOCK_BULK_CONTEXTS[1].lineItems],
      },
      label: 'Q-SIM-002',
      product: 'PROD-002',
    },
  ])('keeps the failed row visible for $label with malformed input', ({ input, label, product }) => {
    const contexts = [MOCK_PRICING_CONTEXT, input];
    setJson(JSON.stringify(contexts));

    clickControl('bulk-simulate');

    expect(simulateBulkMock).toHaveBeenCalledExactlyOnceWith({ contexts });
    const rows = component().rows();
    expect(rows).toHaveLength(2);
    expect(rows[0].quoteExternalId).toBe('Q-SIM-001');
    expect(rows[0].status).toBe('Success');
    expect(rows[1].quoteExternalId).toContain(label);
    expect(rows[1].status).toBe('Failed');
    expect(rows[1].errorMessage).toBe('No matching price book');
    if (product) {
      expect(rows[1].productExternalId).toContain(product);
    }
  });

  it.each([
    { label: 'null', input: null, reason: /Context 2: expected an object but got null/ },
    { label: 'a string', input: 'oops', reason: /Context 2: expected an object but got string/ },
    { label: 'a number', input: 7, reason: /Context 2: expected an object but got number/ },
    { label: 'an array', input: [], reason: /Context 2: expected an object but got an array/ },
    {
      label: 'a context without lineItems',
      input: { quoteExternalId: 'Q-X' },
      reason: /Context 2: lineItems is missing or not an array/,
    },
    {
      label: 'a context with empty lineItems',
      input: { ...MOCK_BULK_CONTEXTS[1], lineItems: [] },
      reason: /Context 2: lineItems is empty/,
    },
    {
      label: 'a context with non-array lineItems',
      input: { ...MOCK_BULK_CONTEXTS[1], lineItems: 'PROD-001' },
      reason: /Context 2: lineItems is missing or not an array/,
    },
  ])('reports the affected context for $label and sends no request', ({ input, reason }) => {
    setJson(JSON.stringify([MOCK_PRICING_CONTEXT, input]));

    clickControl('bulk-simulate');

    expect(simulateBulkMock).not.toHaveBeenCalled();
    expect(alertText()).toMatch(/invalid pricing contexts/i);
    expect(alertText()).toMatch(reason);
    expect(alertText()).not.toMatch(/Context 1/);
    expect(host().querySelector('[data-testid="data-table"]')).toBeNull();
    expect(host().querySelector('[data-testid="bulk-request-error"]')).toBeNull();
  });

  it('lists every invalid context, capped, with the 1-based index of each', () => {
    const contexts = [
      MOCK_PRICING_CONTEXT,
      null,
      MOCK_BULK_CONTEXTS[1],
      { lineItems: [] },
      ...Array.from({ length: 6 }, () => null),
    ];
    setJson(JSON.stringify(contexts));

    clickControl('bulk-simulate');

    const items = Array.from(
      host().querySelectorAll('[data-testid="bulk-validation-issues"] li'),
    ).map((li) => li.textContent?.trim());
    expect(items).toHaveLength(6);
    expect(items[0]).toBe('Context 2: expected an object but got null.');
    expect(items[1]).toBe('Context 4: lineItems is empty.');
    expect(items[5]).toBe('...and 3 more.');
    expect(simulateBulkMock).not.toHaveBeenCalled();
  });

  it('shows a request-level failure distinctly from validation, with status and code', () => {
    simulateBulkMock.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 503,
            error: { errorCode: 'PRICING_UNAVAILABLE', message: 'Pricing engine down' },
          }),
      ),
    );
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));

    clickControl('bulk-simulate');

    expect(simulateBulkMock).toHaveBeenCalledTimes(1);
    const request = host().querySelector('[data-testid="bulk-request-error"]');
    expect(request?.textContent).toBe(
      'Bulk simulation failed (HTTP 503, PRICING_UNAVAILABLE): Pricing engine down',
    );
    expect(host().querySelector('[data-testid="bulk-validation-error"]')).toBeNull();
    expect(component().validationError()).toBeNull();
    expect(component().rows()).toEqual([]);
    expect(host().querySelector('[data-testid="data-table"]')).toBeNull();
  });

  it('reports a transport failure (status 0) as a network error', () => {
    simulateBulkMock.mockReturnValue(
      throwError(() => new HttpErrorResponse({ status: 0, error: new ProgressEvent('error') })),
    );
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));

    clickControl('bulk-simulate');

    expect(
      host().querySelector('[data-testid="bulk-request-error"]')?.textContent,
    ).toMatch(/^Bulk simulation failed \(network error\)/);
  });

  it('falls back to a plain message when the failure carries no status or code', () => {
    simulateBulkMock.mockReturnValue(throwError(() => new Error('boom')));
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));

    clickControl('bulk-simulate');

    expect(
      host().querySelector('[data-testid="bulk-request-error"]')?.textContent,
    ).toBe('Bulk simulation failed: boom');
  });

  it('clears a request error on the next run and a validation error on a request error', () => {
    simulateBulkMock.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })));
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
    clickControl('bulk-simulate');
    expect(host().querySelector('[data-testid="bulk-request-error"]')).toBeTruthy();

    setJson('{bad');
    clickControl('bulk-simulate');
    expect(host().querySelector('[data-testid="bulk-request-error"]')).toBeNull();
    expect(alertText()).toMatch(INVALID_JSON);

    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
    clickControl('bulk-simulate');
    expect(alertText()).toBe('');
  });

  describe('bulk request ownership', () => {
    // Keep the observer callable even after unsubscribe to exercise the ordering guard.
    function holdBulkRequest() {
      const unsubscribe = vi.fn();
      let callbacks!: Pick<Observer<BulkPricingSimulationResponse>, 'next' | 'error'>;
      simulateBulkMock.mockReturnValueOnce({
        subscribe(observer: typeof callbacks) {
          callbacks = observer;
          return { unsubscribe };
        },
      });
      clickControl('bulk-simulate');
      return { ...callbacks, unsubscribe };
    }

    function expectNoExport() {
      fixture.detectChanges();
      expect(component().response()).toBeNull();
      expect(component().rows()).toEqual([]);
      expect(component().resultsJson()).toBe('');
      expect(host().querySelector('[data-testid="bulk-download-results"]')).toBeNull();
      expect(host().querySelector('[data-testid="bulk-copy-results"]')).toBeNull();
    }

    it.each(['success', 'failure'])('ignores late %s after a newer three-row response', (outcome) => {
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      const old = holdBulkRequest();
      const duplicate = { ...MOCK_BULK_CONTEXTS[0], customerExternalId: 'NEW' };
      setJson(JSON.stringify([...MOCK_BULK_CONTEXTS, duplicate]));
      const current = holdBulkRequest();
      const partial = mockBulkPartialResponse();
      const response = {
        ...partial,
        totalRequests: 3,
        successfulRequests: 2,
        results: [...partial.results, partial.results[0]],
      };
      current.next(response);
      if (outcome === 'success') old.next(partial);
      else old.error(new Error('obsolete failure'));
      fixture.detectChanges();

      expect(component().response()).toBe(response);
      expect(component().rows().map(row => row.customerExternalId)).toEqual([
        ...MOCK_BULK_CONTEXTS.map(context => context.customerExternalId), 'NEW',
      ]);
      expect(component().resultsJson()).toBe(JSON.stringify(response, null, 2));
      expect(host().querySelector('[data-testid="bulk-summary"]')?.textContent).toContain('Total requests: 3');
      expect(alertText()).toBe('');
      expect(old.unsubscribe).toHaveBeenCalledOnce();
    });

    it('cancels a repeated request without losing the latest failure or blocking retry', () => {
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      const old = holdBulkRequest();
      const current = holdBulkRequest();
      current.error(new Error('current failure'));
      old.next(mockBulkPartialResponse());
      expectNoExport();
      expect(alertText()).toContain('current failure');
      expect(old.unsubscribe).toHaveBeenCalledOnce();

      clickControl('bulk-simulate');
      expect(component().response()).toEqual(mockBulkPartialResponse());
      expect(alertText()).toBe('');
    });

    it.each(['edit', 'clear', 'sample', 'invalid'])('invalidates pending work on %s', (change) => {
      setJson(JSON.stringify(Array(51).fill(MOCK_PRICING_CONTEXT)));
      const old = holdBulkRequest();
      expect(component().overCap()).toBe(true);
      if (change === 'sample') clickControl('bulk-load-sample');
      else setJson(change === 'clear' ? '' : '{');
      if (change === 'invalid') clickControl('bulk-simulate');
      old.next(mockBulkPartialResponse());
      old.error(new Error('obsolete'));
      expectNoExport();
      expect(component().overCap()).toBe(false);
      expect(component().requestError()).toBeNull();
      if (change === 'invalid') expect(alertText()).toMatch(INVALID_JSON);
      else expect(alertText()).toBe('');
      expect(old.unsubscribe).toHaveBeenCalledOnce();
    });

    it('removes the previous export immediately when the input changes', () => {
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      clickControl('bulk-simulate');
      expect(component().resultsJson()).toBeTruthy();
      setJson('');
      expectNoExport();
    });

    it('invalidates pending simulation on upload and ignores file reads after a newer edit', () => {
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      const old = holdBulkRequest();
      const read = vi.spyOn(FileReader.prototype, 'readAsText').mockImplementation(() => undefined);
      const upload = host().querySelector('[data-testid="bulk-file-input"]') as HTMLInputElement;
      Object.defineProperty(upload, 'files', { value: [new File(['[]'], 'old.json')] });
      upload.dispatchEvent(new Event('change'));
      expect(old.unsubscribe).toHaveBeenCalledOnce();
      old.next(mockBulkPartialResponse());
      expectNoExport();
      const reader = read.mock.contexts[0] as FileReader;
      Object.defineProperty(reader, 'result', { value: '[]' });
      setJson('newer edit');
      reader.dispatchEvent(new ProgressEvent('load'));
      expect(component().jsonText()).toBe('newer edit');
    });

    it('cancels pending work when the component is destroyed', () => {
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      const old = holdBulkRequest();
      const instance = component();
      fixture.destroy();
      old.next(mockBulkPartialResponse());
      expect(old.unsubscribe).toHaveBeenCalledOnce();
      expect(instance.response()).toBeNull();
    });
  });

  it('exposes a named keyboard scroll region with all ten headers in cell order', async () => {
    setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
    clickControl('bulk-simulate');
    const table = host().querySelector<HTMLElement>('[data-testid="data-table"]');
    if (!table) throw new Error('Expected the bulk results table');
    expect(table.getAttribute('role')).toBe('region');
    expect(table.getAttribute('aria-label')).toBe('Bulk simulation results');
    expect(table.tabIndex).toBe(0);
    table.focus();
    expect(document.activeElement).toBe(table);
    expect(Array.from(table.querySelectorAll('[role="columnheader"]'), cell => cell.textContent?.trim()))
      .toEqual(['Quote', 'Customer', 'Region', 'Subscription', 'Status', 'Product', 'Net', 'ARR', 'Approval', 'Error']);
    await vi.waitFor(() => {
      fixture.detectChanges();
      const cells = table.querySelectorAll('.virtual-row:first-child td');
      const row = component().rows()[0];
      expect(Array.from(cells, cell => cell.textContent?.trim())).toEqual([
        row.quoteExternalId, row.customerExternalId, row.region, row.subscriptionType, row.status,
        row.productExternalId, String(row.net), String(row.arr), row.approvalState, row.errorMessage,
      ]);
    });
  });

  describe('duplicate identifiers', () => {
    function okResult(net: number, productExternalId: string) {
      return {
        success: true,
        waterfall: { netPrice: net },
        lineResults: [{ productExternalId }],
      } as unknown as BulkPricingSimulationResponse['results'][number];
    }

    function respond(results: BulkPricingSimulationResponse['results']): void {
      simulateBulkMock.mockReturnValue(
        of({
          totalRequests: results.length,
          successfulRequests: results.filter((r) => r.success).length,
          failedRequests: results.filter((r) => !r.success).length,
          totalExecutionTimeMs: 1,
          results,
        }),
      );
    }

    function ctx(overrides: Partial<PricingContext>, productExternalId: string): PricingContext {
      return {
        ...MOCK_PRICING_CONTEXT,
        ...overrides,
        lineItems: [{ productExternalId, lineItemType: 'SUBSCRIPTION', quantity: 1 }],
      };
    }

    it('maps each result to its own input when customer IDs repeat', () => {
      const contexts = [
        ctx({ customerExternalId: 'CUST-DUP', quoteExternalId: 'Q-A' }, 'P-A'),
        ctx({ customerExternalId: 'CUST-DUP', quoteExternalId: 'Q-B' }, 'P-B'),
        ctx({ customerExternalId: 'CUST-DUP', quoteExternalId: 'Q-C' }, 'P-C'),
      ];
      respond([
        okResult(10, 'P-A'),
        { success: false, errorMessage: 'second failed' },
        okResult(30, 'P-C'),
      ]);
      setJson(JSON.stringify(contexts));

      clickControl('bulk-simulate');

      const rows = component().rows();
      expect(rows.map((r) => [r.quoteExternalId, r.status, r.net, r.errorMessage])).toEqual([
        ['Q-A', 'Success', 10, ''],
        ['Q-B', 'Failed', '', 'second failed'],
        ['Q-C', 'Success', 30, ''],
      ]);
      expect(rows.every((r) => r.customerExternalId === 'CUST-DUP')).toBe(true);
    });

    it('maps each result to its own input when quote IDs repeat', () => {
      const contexts = [
        ctx({ customerExternalId: 'CUST-1', quoteExternalId: 'Q-DUP' }, 'P-1'),
        ctx({ customerExternalId: 'CUST-2', quoteExternalId: 'Q-DUP' }, 'P-2'),
        ctx({ customerExternalId: 'CUST-3', quoteExternalId: 'Q-DUP' }, 'P-3'),
      ];
      respond([
        { success: false, errorMessage: 'first failed' },
        okResult(20, 'P-2'),
        okResult(30, 'P-3'),
      ]);
      setJson(JSON.stringify(contexts));

      clickControl('bulk-simulate');

      const rows = component().rows();
      expect(rows.map((r) => [r.customerExternalId, r.status, r.net, r.productExternalId])).toEqual([
        ['CUST-1', 'Failed', '', 'P-1'],
        ['CUST-2', 'Success', 20, 'P-2'],
        ['CUST-3', 'Success', 30, 'P-3'],
      ]);
      expect(rows[0].errorMessage).toBe('first failed');
      expect(rows[1].errorMessage).toBe('');
    });

    it('tracks rows by index so repeated quote IDs stay distinct', () => {
      const rows = [
        { quoteExternalId: 'Q-DUP' },
        { quoteExternalId: 'Q-DUP' },
      ];
      const keys = rows.map((_, index) => component().trackByIndex(index));
      expect(new Set(keys).size).toBe(rows.length);
    });
  });

  it('loads a sample of at least two contexts into the JSON input (BC-03-10A)', () => {
    // Arrange
    expect(jsonInput().value.trim()).toBe('');

    // Act
    clickControl('bulk-load-sample');

    // Assert
    const contexts = readContexts(jsonInput().value);
    expect(contexts.length).toBeGreaterThanOrEqual(2);
    expect(contexts).toEqual(MOCK_BULK_CONTEXTS);
    expect(simulateBulkMock).not.toHaveBeenCalled();
    expect(host().querySelector('[data-testid="data-table"]')).toBeNull();
  });

  it('runs a wrapped JSON file and downloads the exact partial response', async () => {
    const response = mockBulkPartialResponse();
    simulateBulkMock.mockReturnValue(of(response));
    const upload = host().querySelector('[data-testid="bulk-file-input"]') as HTMLInputElement;
    const content = JSON.stringify({ contexts: MOCK_BULK_CONTEXTS });
    Object.defineProperty(upload, 'files', {
      value: [new File([content], 'contexts.json', { type: 'application/json' })],
    });
    upload.dispatchEvent(new Event('change'));

    await vi.waitFor(() => {
      fixture.detectChanges();
      expect(jsonInput().value).toBe(content);
    });

    clickControl('bulk-simulate');
    expect(simulateBulkMock).toHaveBeenCalledExactlyOnceWith({ contexts: MOCK_BULK_CONTEXTS });

    const createUrl = vi.fn().mockReturnValue('blob:bulk-result');
    const revokeUrl = vi.fn();
    let downloadedName = '';
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      downloadedName = this.download;
    });
    vi.stubGlobal('URL', { createObjectURL: createUrl, revokeObjectURL: revokeUrl });
    try {
      clickControl('bulk-download-results');
      expect(downloadedName).toBe('bulk-pricing-simulation-results.json');
      expect(revokeUrl).toHaveBeenCalledExactlyOnceWith('blob:bulk-result');
      const blob = createUrl.mock.calls[0]?.[0] as Blob;
      const json = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(String(reader.result));
        reader.onerror = () => reject(reader.error);
        reader.readAsText(blob);
      });
      expect(JSON.parse(json)).toEqual(response);
    } finally {
      vi.unstubAllGlobals();
    }
  });

  describe('CDK enhancements', () => {
    it('applies cdkTextareaAutosize with min/max rows to the JSON input textarea', () => {
      const textarea = jsonInput();
      expect(textarea.hasAttribute('cdktextareaautosize')).toBe(true);
      expect(textarea.getAttribute('cdkautosizeminrows')).toBe('4');
      expect(textarea.getAttribute('cdkautosizemaxrows')).toBe('20');
    });

    it('renders app-copy-button in the summary with the results JSON after a run', () => {
      simulateBulkMock.mockReturnValue(of(mockBulkPartialResponse()));
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      clickControl('bulk-simulate');

      const copyBtn = host().querySelector('[data-testid="bulk-copy-results"]');
      expect(copyBtn).toBeTruthy();
      expect(component().resultsJson()).toBeTruthy();
      expect(JSON.parse(component().resultsJson())).toEqual(mockBulkPartialResponse());
    });

    it('renders results inside a CdkVirtualScrollViewport', () => {
      simulateBulkMock.mockReturnValue(of(mockBulkPartialResponse()));
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      clickControl('bulk-simulate');

      const viewport = host().querySelector('[data-testid="bulk-virtual-viewport"]');
      expect(viewport).toBeTruthy();
      expect(viewport?.tagName.toLowerCase()).toBe('cdk-virtual-scroll-viewport');

      const header = host().querySelector('[data-testid="data-table"] .virtual-header');
      expect(header).toBeTruthy();
      const headerText = header?.textContent ?? '';
      expect(headerText).toContain('Quote');
      expect(headerText).toContain('Status');
      expect(headerText).toContain('Error');
    });

    it('tones the Status pill through CRM_STATUS_TONES', () => {
      expect(component().statusTone('Success')).toEqual(CRM_STATUS_TONES.success);
      expect(component().statusTone('Failed')).toEqual(CRM_STATUS_TONES.danger);
    });

    it('renders Simulate bulk as the brand flat button (SLDS 2 §5.5)', () => {
      const button = host().querySelector('[data-testid="bulk-simulate"]');
      expect(button?.getAttribute('mat-flat-button')).not.toBeNull();
      expect(button?.getAttribute('mat-raised-button')).toBeNull();
    });

    it('sizes the virtual viewport height to fit rows up to 400px', () => {
      expect(component().viewportHeight()).toBe(0);

      simulateBulkMock.mockReturnValue(of(mockBulkPartialResponse()));
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      clickControl('bulk-simulate');

      expect(component().viewportHeight()).toBe(2 * 36);
    });

    it('clears resultsJson when simulation fails', () => {
      simulateBulkMock.mockReturnValue(of(mockBulkPartialResponse()));
      setJson(JSON.stringify(MOCK_BULK_CONTEXTS));
      clickControl('bulk-simulate');
      expect(component().resultsJson()).toBeTruthy();

      setJson('{bad');
      clickControl('bulk-simulate');
      expect(component().resultsJson()).toBe('');
    });
  });
});
