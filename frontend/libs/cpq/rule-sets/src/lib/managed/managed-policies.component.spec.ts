import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { apiResponseInterceptor, errorInterceptor, NotificationService } from '@frontend/shared-data-access';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { reflectComponentType } from '@angular/core';
import { of } from 'rxjs';
import { namedSeatPolicyTemplate } from './managed-policy.logic';
import {
  MANAGED_POLICIES_PATH,
  type ManagedCompareResponse,
  type ManagedPricingContext,
  type PolicyDefinition,
  type PolicyRevision,
} from './managed-policy.models';
import { ManagedPoliciesComponent } from './managed-policies.component';
import { ManagedPolicyService } from './managed-policy.service';

function progressed(
  id: number,
  status: PolicyRevision['status'],
  actions: string[],
  digest: string,
): PolicyRevision {
  const next = revision(id, status, actions, 'Named seat volume');
  next.digest = digest;
  return next;
}

function revision(
  id: number,
  status: PolicyRevision['status'],
  actions: string[],
  name: string,
): PolicyRevision {
  const definition = namedSeatPolicyTemplate('2026-01-01');
  definition.name = name;
  return {
    id,
    version: id,
    status,
    definition,
    digest: `digest-${id}`,
    author: 'ada',
    approver: status === 'PUBLISHED' || status === 'SUPERSEDED' ? 'grace' : null,
    actions,
  };
}

describe('Managed policy history access', () => {
  let fixture: ComponentFixture<ManagedPoliciesComponent>;
  let http: HttpTestingController;
  let root: HTMLElement;
  const notify = vi.fn();

  beforeEach(() => {
    notify.mockClear();
    TestBed.configureTestingModule({
      imports: [ManagedPoliciesComponent],
      providers: [
        provideNoopAnimations(),
        provideHttpClient(withInterceptors([apiResponseInterceptor, errorInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: { error: notify } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ManagedPoliciesComponent);
    root = fixture.nativeElement;
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  it('shows a single sign-in prompt for a missing tenant and opens the editor only after retry succeeds', () => {
    const request = http.expectOne({ method: 'GET', url: MANAGED_POLICIES_PATH });
    request.flush(
      { errorCode: 'TENANT_REQUIRED', message: 'Tenant is not on the verified token', traceId: 'trace-1' },
      { status: 403, statusText: 'Forbidden' },
    );
    fixture.detectChanges();
    expect(notify).not.toHaveBeenCalled();
    expect(root.textContent).toContain('Sign in');
    expect(root.textContent).not.toContain('TENANT_REQUIRED');
    expect(root.textContent).not.toContain('No managed revisions yet');
    expect(root.textContent).not.toContain('Working copy');
    expect(root.querySelector('input')).toBeNull();

    clickButton(root, 'Try again');
    fixture.detectChanges();
    expect(root.textContent).toContain('Loading revision history');
    expect(root.textContent).not.toContain('Working copy');
    const retry = http.expectOne({ method: 'GET', url: MANAGED_POLICIES_PATH });
    retry.flush([revision(1, 'DRAFT', ['submit'], 'Seat policy')]);
    fixture.detectChanges();
    expect(root.textContent).toContain('Seat policy');
    expect(root.textContent).toContain('Working copy');
    expect(root.textContent).not.toContain('Try again');
  });

  it('shows the empty history only after a successful read', () => {
    expect(root.textContent).not.toContain('No managed revisions yet');
    http.expectOne(MANAGED_POLICIES_PATH).flush([]);
    fixture.detectChanges();
    expect(root.textContent).toContain('No managed revisions yet');
    expect(root.textContent).toContain('Working copy');
  });

  it('keeps the editor closed and preserves a support reference even when the error message is blank', () => {
    http.expectOne(MANAGED_POLICIES_PATH).flush(
      { message: '', traceId: 'trace-2' }, { status: 500, statusText: 'Server Error' },
    );
    fixture.detectChanges();
    expect(root.textContent).toContain('Could not load policy history');
    expect(root.textContent).toContain('trace-2');
    expect(root.textContent).not.toContain('Working copy');
  });

  it.each([
    [403, 'ACTOR_REQUIRED', 'Sign in'],
    [403, 'ROLE_FORBIDDEN', 'administrator'],
    [503, 'SERVICE_UNAVAILABLE', 'History unavailable'],
  ] as const)('handles HTTP %s %s without presenting a blank editor', (status, errorCode, prompt) => {
    http.expectOne(MANAGED_POLICIES_PATH).flush(
      { errorCode, message: 'History unavailable' }, { status, statusText: 'Error' },
    );
    fixture.detectChanges();
    expect(root.textContent).toContain(prompt);
    expect(root.textContent).not.toContain('Working copy');
    expect(notify).not.toHaveBeenCalled();
  });
});

describe('ManagedPoliciesComponent', () => {
  let fixture: ComponentFixture<ManagedPoliciesComponent>;
  let list: ReturnType<typeof vi.fn>;
  let create: ReturnType<typeof vi.fn>;
  let submit: ReturnType<typeof vi.fn>;
  let approve: ReturnType<typeof vi.fn>;
  let publish: ReturnType<typeof vi.fn>;
  let compare: ReturnType<typeof vi.fn>;
  let liveEnabled: boolean;

  async function render(rows: PolicyRevision[]): Promise<void> {
    list = vi.fn(() => of(rows));
    create = vi.fn((definition: PolicyDefinition) =>
      of(revision(50, 'DRAFT', ['submit', 'compare'], definition.name)),
    );
    submit = vi.fn((id: number, digest: string) =>
      of(progressed(id, 'SUBMITTED', ['approve', 'compare'], digest)),
    );
    approve = vi.fn((id: number, digest: string) =>
      of(progressed(id, 'APPROVED', ['publish', 'compare'], digest)),
    );
    publish = vi.fn((id: number, digest: string) => of(progressed(id, 'PUBLISHED', ['compare'], digest)));
    compare = vi.fn((_id: number, _digest: string, contexts: ManagedPricingContext[]) =>
      of(compareResponse(contexts, liveEnabled)),
    );
    TestBed.resetTestingModule();
    await TestBed.configureTestingModule({
      imports: [ManagedPoliciesComponent],
      providers: [
        provideNoopAnimations(),
        {
          provide: ManagedPolicyService,
          useValue: { list, create, submit, approve, publish, compare },
        },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(ManagedPoliciesComponent);
    fixture.detectChanges();
  }

  beforeEach(() => {
    liveEnabled = false;
  });

  it('is a standalone element with selector cpq-managed-policies and no inputs', () => {
    const mirror = reflectComponentType(ManagedPoliciesComponent);
    expect(mirror?.selector).toBe('cpq-managed-policies');
    expect(mirror?.isStandalone).toBe(true);
    expect(mirror?.inputs).toEqual([]);
  });

  it('shows revision history and the saved review without a rule script', async () => {
    await render([
      revision(1, 'DRAFT', ['submit', 'compare'], 'Draft seat'),
      revision(2, 'PUBLISHED', ['compare'], 'Published seat'),
      revision(3, 'SUPERSEDED', ['compare'], 'Old seat'),
    ]);
    const root = fixture.nativeElement as HTMLElement;

    expect(list).toHaveBeenCalledTimes(1);
    expect(root.querySelector('h1')?.textContent).toContain('Managed pricing policies');
    expect(root.querySelector('[data-testid="history-list"]')?.tagName).toBe('UL');
    expect(root.textContent).toContain('DRAFT');
    expect(root.textContent).toContain('PUBLISHED');
    expect(root.textContent).toContain('SUPERSEDED');
    expect(root.textContent).toContain('Saving a new draft invalidates previous pending approvals');

    clickButton(root, 'Published seat');
    fixture.detectChanges();

    const review = root.querySelector('[data-testid="review-panel"]');
    expect(review?.textContent).toContain('ada');
    expect(review?.textContent).toContain('grace');
    expect(review?.textContent).toContain('digest-2');
    expect(review?.textContent).toContain('SAAS_SEAT_NAMED');
    expect(review?.textContent).toContain('Revisions are immutable');
    expect(root.textContent?.toLowerCase()).not.toContain('drools');
    expect(root.textContent?.toLowerCase()).not.toMatch(/\bdrl\b/);

    const source = readFileSync(join(__dirname, 'managed-policies.component.ts'), 'utf8');
    expect(source.toLowerCase()).not.toContain('drools');
    expect(source.toLowerCase()).not.toMatch(/\bdrl\b/);
  });

  it('reads the named-seat template, nested conditions, tiers, floor, and stacking as they change', async () => {
    await render([]);
    const root = fixture.nativeElement as HTMLElement;
    clickButton(root, 'Use named seat template');
    fixture.detectChanges();

    const example = root.querySelector('[data-testid="policy-example"]');
    expect(example?.getAttribute('aria-live')).toBe('polite');
    expect(example?.textContent).toContain('From 100 units, 7% off.');
    expect(example?.textContent).toContain('From 500 units, 12% off.');
    expect(example?.textContent).toContain('From 1000 units, 18% off.');
    expect(example?.textContent).toContain('DISC_VOLUME_NAMED_SEAT');
    expect(root.textContent).toContain('Policy key');
    expect(root.textContent).toContain('Line item type');
    expect(root.textContent).toContain('Floor');

    clickButton(root, 'Add all-of group');
    fixture.detectChanges();
    setInput(root, 'condition-value-0', 'SEAT');
    button(root, 'add-any-root').click();
    fixture.detectChanges();
    setInput(root, 'condition-value-1-0', 'NA');
    fixture.detectChanges();
    expect(example?.textContent).toContain(
      'all of the following: product is SEAT; any of the following: region is NA',
    );

    (root.querySelector('[data-testid="tier-graduated-0-1"] button') as HTMLButtonElement).click();
    setInput(root, 'floor-0', '10');
    (root.querySelector('[data-testid="conflict-stack-0"] button') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(example?.textContent).toContain('From 500 units, the marginal unit price is 12.');
    expect(example?.textContent).toContain('The unit price floor is 10.');
    expect(example?.textContent).toContain('This decision stacks with other stacking decisions.');
  });

  it('compares one pricing context and then many, showing delta, currency, and live pricing', async () => {
    await render([revision(2, 'PUBLISHED', ['submit', 'publish', 'compare'], 'Published seat')]);
    const root = fixture.nativeElement as HTMLElement;
    clickButton(root, 'Published seat');
    fixture.detectChanges();

    expect(button(root, 'compare-button').getAttribute('data-availability')).toBe('blocked');
    setInput(root, 'context-customer-0', 'cust-1');
    setInput(root, 'context-product-0-0', 'seat');
    fixture.detectChanges();
    button(root, 'compare-button').click();
    fixture.detectChanges();

    expect(compare).toHaveBeenCalledTimes(1);
    const firstContexts = compare.mock.calls[0]?.[2] as ManagedPricingContext[];
    expect(firstContexts).toHaveLength(1);
    expect(firstContexts[0]?.customerExternalId).toBe('cust-1');
    expect(firstContexts[0]?.lineItems[0]?.productExternalId).toBe('seat');
    expect(root.querySelectorAll('[data-testid="compare-row"]')).toHaveLength(1);
    const prices = root.querySelector('[data-testid="compare-row"]')?.textContent;
    expect(prices).toContain('50,000.00');
    expect(prices).toContain('44,000.00');
    expect(root.querySelector('[data-testid="compare-results"]')?.textContent).toContain('Candidate minus baseline');
    expect(root.textContent).toContain('-12');
    expect(root.textContent).toContain('USD');
    expect(root.querySelector('[data-testid="live-flag"]')?.textContent).toContain('Live pricing is off');

    clickButton(root, 'Add pricing context');
    fixture.detectChanges();
    setInput(root, 'context-customer-1', 'cust-2');
    setInput(root, 'context-product-1-0', 'seat-eu');
    setInput(root, 'context-currency-1', 'EUR');
    fixture.detectChanges();
    button(root, 'compare-button').click();
    fixture.detectChanges();

    const secondContexts = compare.mock.calls[1]?.[2] as ManagedPricingContext[];
    expect(secondContexts).toHaveLength(2);
    expect(secondContexts[1]?.currency).toBe('EUR');
    expect(root.querySelectorAll('[data-testid="compare-row"]')).toHaveLength(2);
    expect(compare.mock.calls[0]?.[0]).toBe(2);
    expect(compare.mock.calls[0]?.[1]).toBe('digest-2');
  });

  it('keeps unavailable actions out of the blocker list and blocks publish when live pricing is off', async () => {
    await render([revision(1, 'DRAFT', ['approve'], 'Pending seat')]);
    const root = fixture.nativeElement as HTMLElement;
    clickButton(root, 'Pending seat');
    fixture.detectChanges();

    expect(button(root, 'submit-button').getAttribute('data-availability')).toBe('disabled');
    expect(button(root, 'approve-button').getAttribute('data-availability')).toBe('ready');
    expect(root.querySelector('[data-testid="unavailable-actions"]')?.textContent).toContain(
      'Unavailable: Submit for review is not available for this revision.',
    );
    expect(root.querySelector('[data-testid="blockers"]')?.textContent).not.toContain('not available');

    setInput(root, 'policy-key', 'pending-seat-edited');
    fixture.detectChanges();
    expect(button(root, 'approve-button').getAttribute('data-availability')).toBe('blocked');
    expect(root.querySelector('[data-testid="blockers"]')?.textContent).toContain(
      'Blocked: Save a new draft before this action. Saved revisions are immutable.',
    );
    expect(root.querySelector('[data-testid="unavailable-actions"]')?.textContent).toContain(
      'Submit for review is not available',
    );

    await render([revision(4, 'DRAFT', ['submit', 'publish', 'compare'], 'Draft seat')]);
    const next = fixture.nativeElement as HTMLElement;
    clickButton(next, 'Draft seat');
    fixture.detectChanges();
    expect(button(next, 'submit-button').getAttribute('data-availability')).toBe('blocked');
    expect(next.querySelector('[data-testid="blockers"]')?.textContent).toContain(
      'Blocked: Compare this draft successfully before submitting.',
    );
    expect(next.querySelector('[data-testid="unavailable-actions"]')?.textContent).not.toContain(
      'Submit for review is not available',
    );

    setInput(next, 'context-customer-0', 'cust-1');
    setInput(next, 'context-product-0-0', 'seat');
    fixture.detectChanges();
    button(next, 'compare-button').click();
    fixture.detectChanges();
    expect(button(next, 'submit-button').getAttribute('data-availability')).toBe('ready');
    expect(button(next, 'publish-button').getAttribute('data-availability')).toBe('blocked');
    expect(next.querySelector('[data-testid="blockers"]')?.textContent).toContain(
      'Blocked: Live pricing is off for this tenant, so publish is blocked.',
    );

    liveEnabled = true;
    button(next, 'compare-button').click();
    fixture.detectChanges();
    expect(button(next, 'publish-button').getAttribute('data-availability')).toBe('ready');
    expect(next.querySelector('[data-testid="live-flag"]')?.textContent).toContain('Live pricing is on');
  });

  it('submits, approves, and publishes the saved digest', async () => {
    await render([revision(4, 'DRAFT', ['submit', 'approve', 'publish', 'compare'], 'Draft seat')]);
    const root = fixture.nativeElement as HTMLElement;
    clickButton(root, 'Draft seat');
    setInput(root, 'context-customer-0', 'cust-1');
    setInput(root, 'context-product-0-0', 'seat');
    fixture.detectChanges();
    liveEnabled = true;
    button(root, 'compare-button').click();
    fixture.detectChanges();

    button(root, 'submit-button').click();
    fixture.detectChanges();
    button(root, 'approve-button').click();
    fixture.detectChanges();
    button(root, 'publish-button').click();
    fixture.detectChanges();

    expect(submit).toHaveBeenCalledWith(4, 'digest-4');
    expect(approve).toHaveBeenCalledWith(4, 'digest-4');
    expect(publish).toHaveBeenCalledWith(4, 'digest-4');
  });

  it('prepares rollback by cloning the saved snapshot, not the unsaved edit', async () => {
    await render([
      revision(2, 'PUBLISHED', ['compare'], 'Published seat'),
      revision(3, 'SUPERSEDED', ['compare'], 'Old seat'),
    ]);
    const root = fixture.nativeElement as HTMLElement;
    clickButton(root, 'Published seat');
    fixture.detectChanges();
    expect(button(root, 'rollback-button').getAttribute('data-availability')).toBe('ready');

    setInput(root, 'policy-name', 'Unsaved edit');
    fixture.detectChanges();
    expect(button(root, 'rollback-button').getAttribute('data-availability')).toBe('ready');
    button(root, 'rollback-button').click();
    fixture.detectChanges();

    expect(create).toHaveBeenCalledTimes(1);
    const body = create.mock.calls[0]?.[0] as PolicyDefinition;
    expect(body.name).toBe('Published seat');
    expect(body.rules[0]?.lineItemType).toBe('SAAS_SEAT_NAMED');
    expect(body).not.toHaveProperty('id');
    expect(body).not.toHaveProperty('author');
  });
});

function compareResponse(contexts: ManagedPricingContext[], enabled: boolean): ManagedCompareResponse {
  return {
    results: contexts.map((ctx) => ({
      currency: ctx.currency ?? 'USD',
      delta: ctx.currency === 'EUR' ? 4 : -12,
      baseline: { success: true, waterfall: { netPrice: 50000 } },
      candidate: { success: true, waterfall: { netPrice: 44000 } },
    })),
    totals: { USD: -12, ...(contexts.some((ctx) => ctx.currency === 'EUR') ? { EUR: 4 } : {}) },
    liveEnabled: enabled,
  };
}

function button(root: HTMLElement, testId: string): HTMLButtonElement {
  const found = root.querySelector(`[data-testid="${testId}"]`);
  if (!(found instanceof HTMLButtonElement)) {
    throw new Error(`missing button ${testId}`);
  }
  return found;
}

function clickButton(root: ParentNode, text: string): void {
  const found = Array.from(root.querySelectorAll('button')).find((item) => item.textContent?.includes(text));
  if (!found) {
    throw new Error(`missing button ${text}`);
  }
  found.click();
}

function setInput(root: HTMLElement, testId: string, value: string): void {
  const found = root.querySelector(`[data-testid="${testId}"]`);
  if (!(found instanceof HTMLInputElement)) {
    throw new Error(`missing input ${testId}`);
  }
  found.value = value;
  found.dispatchEvent(new Event('input'));
}
