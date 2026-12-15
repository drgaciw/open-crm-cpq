import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { of, Subject } from 'rxjs';
import { LeadDetailComponent } from './lead-detail.component';
import { LeadService } from '../lead.service';
import { JevSuggestion, LeadDto } from '@frontend/shared-models';
import { DecisionAuditService } from '@frontend/shared-data-access';

function highlightFields(el: HTMLElement): Record<string, string> {
  const fields: Record<string, string> = {};
  el.querySelectorAll('app-page-header .page-header-highlights .highlight').forEach((item) => {
    const label = item.querySelector('.highlight-label')?.textContent?.trim() ?? '';
    fields[label] = (item.querySelector('.highlight-value')?.textContent ?? '').replace(/\s+/g, ' ').trim();
  });
  return fields;
}

/** H-CRM-020: the list badge says "New" but the detail chip printed the raw enum "NEW". */
describe('LeadDetailComponent status', () => {
  const selectedLead = signal<LeadDto | null>(null);

  async function render(
    status: LeadDto['status'],
    serviceOverrides: Partial<LeadService> = {},
    lossReason?: string,
  ): Promise<ComponentFixture<LeadDetailComponent>> {
    await TestBed.configureTestingModule({
      imports: [LeadDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: LeadService,
          useValue: {
            selectedLead,
            loading: signal(false),
            error: signal<string | null>(null),
            getById: vi.fn(),
            ...serviceOverrides,
          },
        },
        { provide: MatDialog, useValue: { open: vi.fn(() => ({ afterClosed: () => of(lossReason) })) } },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(LeadDetailComponent);
    fixture.componentRef.setInput('id', '7');
    selectedLead.set({ id: 7, title: 'Fresh lead', status } as LeadDto);
    fixture.detectChanges();
    return fixture;
  }

  afterEach(() => vi.restoreAllMocks());

  it('names the progressbar while the lead detail loads', async () => {
    const fixture = await render('NEW', { loading: signal(true) });
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[role="progressbar"]')?.getAttribute('aria-label')).toBe('Loading lead details');
    expect(el.querySelector('h1')).toBeNull();
  });

  it.each([
    ['NEW', 'Mark Contacted', 'markContacted', 'Marking lead contacted', 'Mark Lost', 'close'],
    ['CONTACTED', 'Qualify', 'qualify', 'Qualifying lead', 'Mark Lost', 'close'],
    ['QUALIFIED', 'Convert to Deal', 'convertToDeal', 'Converting lead to deal', 'Mark Lost', 'close'],
    ['CONTACTED', 'Mark Lost', 'markLost', 'Marking lead lost', 'Qualify', 'check_circle'],
  ] as const)('scopes pending progress on a %s lead to %s', async (
    status, action, serviceAction, progressName, otherAction, otherIcon,
  ) => {
    if (serviceAction === 'convertToDeal') vi.spyOn(window, 'confirm').mockReturnValue(true);
    const pending = new Subject<LeadDto>();
    const send = vi.fn(() => pending);
    const fixture = await render(status, { [serviceAction]: send }, 'Owned reason');
    const el = fixture.nativeElement as HTMLElement;
    const button = (name: string) => {
      const control = Array.from(el.querySelectorAll<HTMLButtonElement>('.action-bar button'))
        .find((control) => control.textContent?.trim().endsWith(name));
      assert.exists(control);
      return control;
    };

    button(action).click();
    fixture.detectChanges();

    expect(send).toHaveBeenCalledOnce();
    expect(button(action).disabled).toBe(true);
    expect(button(otherAction).disabled).toBe(true);
    expect(button(otherAction).querySelector('[role="progressbar"]')).toBeNull();
    expect(button(otherAction).querySelector('mat-icon')?.textContent?.trim()).toBe(otherIcon);
    expect(button(action).getAttribute('aria-label')).toBe(action);
    expect(button(action).querySelector('[role="progressbar"]')?.getAttribute('aria-label')).toBe(progressName);

    pending.error(new Error('Synthetic test rejection'));
    fixture.detectChanges();
    expect(button(action).disabled).toBe(false);
    expect(button(otherAction).disabled).toBe(false);
    expect(el.querySelector('.action-bar [role="progressbar"]')).toBeNull();
  });

  it('renders the SLDS record highlights panel with key lead fields', async () => {
    const fixture = await render('QUALIFIED');
    selectedLead.set({
      id: 7, title: 'Fresh lead', status: 'QUALIFIED', priority: 'HIGH', estimatedValue: 1500,
      contactId: 3, contactName: 'Ada Lovelace', organizationId: 9, organizationName: 'Northwind', source: 'Webinar',
    } as LeadDto);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const header = el.querySelector('app-page-header') as HTMLElement;
    // e2e hooks: `.detail-header app-status-badge` / `.detail-header mat-chip`
    expect(header.classList).toContain('detail-header');
    expect(header.querySelector('.page-header-object-label')?.textContent?.trim()).toBe('Lead');
    expect(header.querySelector('h1.page-header-title')?.textContent?.trim()).toBe('Fresh lead');
    expect(header.querySelector('.page-header-status app-status-badge')?.textContent?.trim()).toBe('Qualified');
    const fields = highlightFields(el);
    expect(Object.keys(fields)).toEqual(['Score', 'Priority', 'Estimated Value', 'Contact', 'Account', 'Source']);
    expect(fields['Score']).toBe('—');
    expect(fields['Priority']).toBe('High');
    expect(fields['Estimated Value']).toBe('$1,500.00');
    expect(fields['Contact']).toBe('Ada Lovelace');
    expect(fields['Account']).toBe('Northwind');
    expect(fields['Source']).toBe('Webinar');
    // lifecycle and record actions live in the header actions
    const actions = Array.from(header.querySelectorAll('.page-header-actions button')).map((b) => b.textContent?.trim() ?? '');
    expect(actions.some((t) => t.endsWith('Convert to Deal'))).toBe(true);
    expect(actions.some((t) => t.endsWith('Mark Lost'))).toBe(true);
    expect(actions.some((t) => t.endsWith('Edit'))).toBe(true);
    expect(el.querySelector('app-agent-panel')).toBeTruthy();
  });

  it('shows the score advisory chip and records an override with its reason, without changing the lead', async () => {
    localStorage.clear();
    const fixture = await render('CONTACTED');
    const scoreSuggestion: JevSuggestion = {
      value: '3', confidence: 0.82, probabilities: { '2': 0.18, '3': 0.82 }, rubricVersion: 'lead-score-v1',
      model: 'typesafe/jev-1.13', advisory: true, computedAt: '2026-12-05T10:00:00Z',
    };
    selectedLead.set({ id: 7, title: 'Fresh lead', status: 'CONTACTED', score: 55, scoreSuggestion } as LeadDto);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const chip = el.querySelector('[data-testid="lead-score"] [data-testid="advisory-chip"]');
    expect.soft(chip?.textContent).toContain('Suggests: Likely');

    const panelButton = (name: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('app-agent-panel button'))
      .find((b) => b.textContent?.trim() === name);
    panelButton('Override')?.click();
    fixture.detectChanges();
    const reason = el.querySelector<HTMLInputElement>('[data-testid="advisory-override-reason"]');
    assert.exists(reason);
    reason.value = 'Champion left the account';
    reason.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    panelButton('Record override')?.click();
    fixture.detectChanges();

    const audit = TestBed.inject(DecisionAuditService);
    expect.soft(audit.entries().slice(-1)[0]).toMatchObject({
      recordType: 'LEAD', recordId: '7', area: 'lead-score', outcome: 'OVERRIDDEN', reason: 'Champion left the account',
    });
    expect.soft(el.querySelector('[data-testid="advisory-recorded"]')?.textContent).toContain('You overrode this advisory');
    expect(selectedLead()?.score).toBe(55);
  });

  it('prompts before qualifying a lead the score advisory rates unlikely, and Qualify anyway proceeds', async () => {
    localStorage.clear();
    const qualify = vi.fn(() => of({ id: 7, title: 'Fresh lead', status: 'QUALIFIED' } as LeadDto));
    const fixture = await render('CONTACTED', { qualify });
    const scoreSuggestion: JevSuggestion = {
      value: '1', confidence: 0.8, probabilities: { '1': 0.8, '3': 0.2 }, rubricVersion: 'lead-score-v1',
      model: 'typesafe/jev-1.13', advisory: true, computedAt: '2026-12-05T11:00:00Z',
    };
    selectedLead.set({ id: 7, title: 'Fresh lead', status: 'CONTACTED', scoreSuggestion } as LeadDto);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const actionButton = (name: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button'))
      .find((b) => b.textContent?.trim().endsWith(name));

    actionButton('Qualify')?.click();
    fixture.detectChanges();
    expect.soft(qualify).not.toHaveBeenCalled();
    expect.soft(el.querySelector('[data-testid="advisory-prompt"]')?.textContent).toContain('Jev suggests Unlikely');

    actionButton('Qualify anyway')?.click();
    fixture.detectChanges();
    expect.soft(qualify).toHaveBeenCalledWith(7);
    expect(el.querySelector('[data-testid="advisory-prompt"]')).toBeNull();
  });

  it('does not prompt when the score advisory agrees with qualifying', async () => {
    localStorage.clear();
    const qualify = vi.fn(() => of({ id: 7, title: 'Fresh lead', status: 'QUALIFIED' } as LeadDto));
    const fixture = await render('CONTACTED', { qualify });
    const scoreSuggestion: JevSuggestion = {
      value: '4', confidence: 0.9, probabilities: { '4': 0.9 }, rubricVersion: 'lead-score-v1',
      model: 'typesafe/jev-1.13', advisory: true, computedAt: '2026-12-05T12:00:00Z',
    };
    selectedLead.set({ id: 7, title: 'Fresh lead', status: 'CONTACTED', scoreSuggestion } as LeadDto);
    fixture.detectChanges();
    fixture.componentInstance.onQualify();
    expect(qualify).toHaveBeenCalledWith(7);
  });

  it('shows the status in words, like the list badge', async () => {
    const el = (await render('NEW')).nativeElement as HTMLElement;
    const badge = el.querySelector('app-status-badge');
    expect(badge?.textContent?.trim()).toBe('New');
    expect(el.textContent).not.toMatch(/\bNEW\b/);
  });

  it('navigates to the guided quote wizard with lead entry context (DRG-706)', async () => {
    const fixture = await render('QUALIFIED');
    selectedLead.set({
      id: 7,
      title: 'Fresh lead',
      status: 'QUALIFIED',
      organizationId: 9,
      organizationName: 'Northwind',
    } as LeadDto);
    fixture.detectChanges();

    const router = TestBed.inject(Router);
    const navSpy = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    const btn = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(
      '[data-testid="start-quote-wizard"]',
    );
    expect(btn).toBeTruthy();
    btn?.click();

    expect(navSpy).toHaveBeenCalledWith(['/quotes', 'wizard'], {
      queryParams: {
        source: 'lead',
        leadId: '7',
        organizationId: '9',
        customerName: 'Northwind',
      },
    });
  });

  it('hides the quote wizard entry button for LOST leads (DRG-706)', async () => {
    const fixture = await render('LOST');
    const btn = (fixture.nativeElement as HTMLElement).querySelector(
      '[data-testid="start-quote-wizard"]',
    );
    expect(btn).toBeNull();
  });
});

describe('LeadDetailComponent stale-record regression (C1)', () => {
  let fixture: ComponentFixture<LeadDetailComponent>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [LeadDetailComponent],
      providers: [
        LeadService,
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideNoopAnimations(),
        { provide: MatDialog, useValue: { open: vi.fn(() => ({ afterClosed: () => of(undefined) })) } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(LeadDetailComponent);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('does not render previously loaded lead A when navigating to failing lead B, even after dismissing error', () => {
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/leads/7').flush({
      id: 7,
      uuid: 'u-7',
      title: 'Fresh Lead Alpha',
      status: 'NEW',
      priority: 'HIGH',
      createdAt: '',
      updatedAt: '',
    });
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    expect(host.textContent).toContain('Fresh Lead Alpha');

    fixture.componentRef.setInput('id', '999');
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/leads/999').flush(
      { message: 'Lead missing', errorCode: 'LEAD_NOT_FOUND' },
      { status: 404, statusText: 'Not Found' },
    );
    fixture.detectChanges();

    expect(host.querySelector('.error-banner[role="alert"]')?.textContent).toContain('Lead missing');
    expect(host.textContent).not.toContain('Fresh Lead Alpha');

    const dismissBtn = Array.from(host.querySelectorAll<HTMLButtonElement>('.error-banner button'))
      .find((b) => b.textContent?.trim() === 'Dismiss');
    dismissBtn?.click();
    fixture.detectChanges();

    expect(host.textContent).not.toContain('Fresh Lead Alpha');
  });
});
