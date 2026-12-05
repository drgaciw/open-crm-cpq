import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { of } from 'rxjs';
import { DASHBOARD_STAGE_TONES, DashboardComponent } from './dashboard.component';
import { CRM_STATUS_TONES, CrmStatusToneName, DealStage } from '@frontend/shared-models';
import { StatusBadgeComponent } from '@frontend/shared-ui';
import { LeadService } from '@frontend/crm-leads';

describe('DashboardComponent', () => {
  let fixture: ComponentFixture<DashboardComponent>;
  let component: DashboardComponent;
  let httpMock: HttpTestingController;
  let getStatusCountsSpy: ReturnType<typeof vi.fn>;

  function flushSuccess(): void {
    httpMock
      .expectOne('/api/v1/deals/pipeline')
      .flush([{ stage: 'PROSPECTING', count: 1, totalAmount: 1000 }]);
    httpMock
      .expectOne((req) => req.url === '/api/v1/deals')
      .flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 5 });
    httpMock
      .expectOne((req) => req.url === '/api/v1/leads')
      .flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 5 });
  }

  /** Cancel/flush any in-flight requests left after a forkJoin error. */
  function drainOutstanding(): void {
    httpMock.match(() => true).forEach((req) => {
      if (!req.cancelled) {
        req.flush({}, { status: 503, statusText: 'Service Unavailable' });
      }
    });
  }

  beforeEach(async () => {
    getStatusCountsSpy = vi.fn(() => of({ NEW: 2, QUALIFIED: 1 }));

    await TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: LeadService,
          useValue: {
            getStatusCounts: getStatusCountsSpy,
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(DashboardComponent);
    component = fixture.componentInstance;
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    drainOutstanding();
    httpMock.verify();
    vi.restoreAllMocks();
  });

  it('ADR-032: shows totals in the base currency and how many deals were not converted', () => {
    fixture.detectChanges();
    httpMock.expectOne('/api/v1/deals/pipeline').flush([
      { stage: 'PROSPECTING', count: 3, totalAmount: 2085000, weightedAmount: 208500, baseCurrency: 'EUR', unconvertedCount: 1 },
      { stage: 'WON', count: 1, totalAmount: 1000, weightedAmount: 1000, baseCurrency: 'EUR', unconvertedCount: 0 },
    ]);
    httpMock.expectOne((req) => req.url === '/api/v1/deals').flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 5 });
    httpMock.expectOne((req) => req.url === '/api/v1/leads').flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 5 });
    fixture.detectChanges();

    expect(component.baseCurrency()).toBe('EUR');
    expect(component.unconvertedCount()).toBe(1);
    const note = (fixture.nativeElement as HTMLElement).querySelector('[data-testid="unconverted-note"]');
    expect(note?.textContent).toContain('1 deal not converted to EUR');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('€2,085,000');
  });

  it('ADR-032: no note and USD fallback when the backend omits the new fields', () => {
    fixture.detectChanges();
    flushSuccess();
    fixture.detectChanges();

    expect(component.baseCurrency()).toBe('USD');
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-testid="unconverted-note"]')).toBeNull();
  });

  it('renders app-page-header', () => {
    fixture.detectChanges();
    flushSuccess();
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('app-page-header')).toBeTruthy();
    expect(el.textContent).toContain('Dashboard');
  });

  it('UI-CRM-SLDS: KPI icons use semantic token classes instead of inline hex', () => {
    fixture.detectChanges();
    flushSuccess();
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('.kpi-icon--info')).toBeTruthy();
    expect(el.querySelector('.kpi-icon--success')).toBeTruthy();
    expect(el.querySelector('.kpi-icon--warning')).toBeTruthy();
    expect(el.querySelector('.kpi-icon--brand')).toBeTruthy();
    expect(el.querySelector('.kpi-icon[style*="color"]')).toBeNull();
  });

  it('loading spinner wrapper exposes role=status and aria-live=polite', () => {
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const loadingEl = el.querySelector('.loading') as HTMLElement;
    expect(loadingEl).toBeTruthy();
    expect(loadingEl.getAttribute('role')).toBe('status');
    expect(loadingEl.getAttribute('aria-live')).toBe('polite');

    flushSuccess();
  });

  it('UI-CRM-SLDS §5.10: empty recent lists use app-empty-state with role=status', () => {
    fixture.detectChanges();
    flushSuccess();
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const empties = el.querySelectorAll('app-empty-state');
    expect(empties.length).toBe(2);
    empties.forEach((node) => {
      expect(node.querySelector('[role="status"]')).toBeTruthy();
    });
    expect(el.textContent).toContain('No recent deals.');
    expect(el.textContent).toContain('No recent leads.');
  });

  it('UI-CRM-SLDS §5.8: recent deal stages and lead statuses render as status pills with human labels', () => {
    fixture.detectChanges();
    httpMock.expectOne('/api/v1/deals/pipeline').flush([]);
    httpMock.expectOne((req) => req.url === '/api/v1/deals').flush({
      content: [{ id: 7, name: 'Acme renewal', stage: 'NEEDS_ANALYSIS', amount: 1200, currency: 'USD' }],
      totalElements: 1, totalPages: 1, number: 0, size: 5,
    });
    httpMock.expectOne((req) => req.url === '/api/v1/leads').flush({
      content: [
        { id: 1, title: 'Inbound A', status: 'NEW', createdAt: '2026-12-01T00:00:00Z' },
        { id: 2, title: 'Inbound B', status: 'CONTACTED', createdAt: '2026-12-01T00:00:00Z' },
        { id: 3, title: 'Inbound C', status: 'QUALIFIED', createdAt: '2026-12-01T00:00:00Z' },
      ],
      totalElements: 3, totalPages: 1, number: 0, size: 5,
    });
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const pills = Array.from(el.querySelectorAll('app-status-badge')).map((b) => b.textContent?.trim());
    expect(pills).toEqual(['Needs Analysis', 'New', 'Contacted', 'Qualified']);
    const tones = Array.from(el.querySelectorAll('app-status-badge [data-tone]')).map((b) => b.getAttribute('data-tone'));
    expect(tones).toEqual(['teal', 'info', 'infoStrong', 'accent']);
    // No raw enum text and no inline-coloured legacy badge spans.
    expect(el.textContent).not.toMatch(/\b(NEEDS_ANALYSIS|NEW|CONTACTED|QUALIFIED)\b/);
    expect(el.querySelector('span.stage-badge')).toBeNull();
  });

  it('UI-CRM-SLDS §4: pipeline bars resolve colours through CRM_STATUS_TONES, matching the stage pill tone', () => {
    fixture.detectChanges();
    flushSuccess();
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const rows = Array.from(el.querySelectorAll<HTMLElement>('.pipeline-row'));
    expect(rows).toHaveLength(7);
    for (const row of rows) {
      const tone = row.getAttribute('data-tone') as CrmStatusToneName;
      const bar = row.querySelector<HTMLElement>('.bar');
      expect(bar?.style.background).toBe(CRM_STATUS_TONES[tone].ink);
      expect(bar?.style.background).toMatch(/^var\(--crm-/);
    }

    // Same tone family as the deal stage badge for every stage.
    for (const stage of Object.keys(DASHBOARD_STAGE_TONES) as DealStage[]) {
      const badge = TestBed.createComponent(StatusBadgeComponent);
      badge.componentRef.setInput('status', stage);
      badge.componentRef.setInput('type', 'deal');
      badge.detectChanges();
      expect(badge.componentInstance.statusConfig().tone).toBe(DASHBOARD_STAGE_TONES[stage]);
    }
  });

  it('UI-CRM-SLDS §5.7: KPI tiles and panels are contract cards', () => {
    fixture.detectChanges();
    flushSuccess();
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelectorAll('mat-card.crm-card.kpi-card')).toHaveLength(4);
    expect(el.querySelector('mat-card.crm-card.pipeline-card')).toBeTruthy();
    expect(el.querySelectorAll('.activity-grid > mat-card.crm-card')).toHaveLength(2);
  });

  it('shows role=alert banner with Retry when forkJoin fails', () => {
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/deals/pipeline').flush(
      { message: 'Pipeline unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    drainOutstanding();
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const banner = el.querySelector('.error-banner') as HTMLElement;
    expect(banner).toBeTruthy();
    expect(banner.getAttribute('role')).toBe('alert');
    expect(banner.textContent).toContain('Retry');
    expect(component.loadError()).toBeTruthy();
    expect(el.querySelector('.kpi-grid')).toBeNull();
  });

  it('Retry reloads dashboard data after a failure', () => {
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/deals/pipeline').flush(
      { message: 'Pipeline unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    drainOutstanding();
    fixture.detectChanges();
    expect(component.loadError()).toBeTruthy();

    const retryBtn = (fixture.nativeElement as HTMLElement).querySelector(
      '.error-banner button',
    ) as HTMLButtonElement;
    expect(retryBtn).toBeTruthy();
    retryBtn.click();
    fixture.detectChanges();

    expect(component.loading()).toBe(true);
    expect(component.loadError()).toBeNull();

    flushSuccess();
    fixture.detectChanges();

    expect(component.loading()).toBe(false);
    expect(component.loadError()).toBeNull();
    expect(component.totalLeadCount()).toBe(3);
    expect((fixture.nativeElement as HTMLElement).querySelector('.error-banner')).toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('.kpi-grid')).toBeTruthy();
  });
});
