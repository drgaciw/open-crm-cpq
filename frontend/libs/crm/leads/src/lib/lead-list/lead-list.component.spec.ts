import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { MatSelect } from '@angular/material/select';
import { By } from '@angular/platform-browser';
import { signal, computed } from '@angular/core';
import { of, throwError } from 'rxjs';
import { LeadListComponent } from './lead-list.component';
import { LeadService } from '../lead.service';
import { LeadDto, PaginationMeta } from '@frontend/shared-models';

function lead(partial: Partial<LeadDto> & Pick<LeadDto, 'id' | 'title' | 'status'>): LeadDto {
  return {
    uuid: `u-${partial.id}`,
    priority: 'MEDIUM',
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

/** [submitted value, rendered label] for every option of the select that offers `code`. */
function optionsOfSelectOffering(fixture: ComponentFixture<unknown>, code: string) {
  const select = fixture.debugElement
    .queryAll(By.directive(MatSelect))
    .map((el) => el.componentInstance as MatSelect)
    .find((s) => s.options.some((o) => o.value === code));
  if (!select) throw new Error(`no select offers ${code}`);
  return select.options.map((o) => [o.value, o.viewValue]);
}

describe('LeadListComponent action wiring', () => {
  let fixture: ComponentFixture<LeadListComponent>;
  let component: LeadListComponent;
  let router: Router;
  let listSpy: ReturnType<typeof vi.fn>;
  let qualifySpy: ReturnType<typeof vi.fn>;
  let convertSpy: ReturnType<typeof vi.fn>;
  let markContactedSpy: ReturnType<typeof vi.fn>;
  let markLostSpy: ReturnType<typeof vi.fn>;
  let dialogOpenSpy: ReturnType<typeof vi.fn>;

  const pagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: 1,
    totalPages: 1,
  });
  const leads = signal<LeadDto[]>([]);
  const loading = signal(false);
  const error = signal<string | null>(null);

  // Angular TestBed compile can exceed Vitest's default 10s hookTimeout under load.
  beforeEach(async () => {
    listSpy = vi.fn();
    qualifySpy = vi.fn(() => of(lead({ id: 2, title: 'Q', status: 'QUALIFIED' })));
    convertSpy = vi.fn(() =>
      of(lead({ id: 3, title: 'C', status: 'CONVERTED', convertedDealId: 77 })),
    );
    markContactedSpy = vi.fn(() => of(lead({ id: 1, title: 'N', status: 'CONTACTED' })));
    markLostSpy = vi.fn(() => of(lead({ id: 1, title: 'L', status: 'LOST' })));
    dialogOpenSpy = vi.fn(() => ({ afterClosed: () => of(undefined) }));
    error.set(null);
    leads.set([]);
    loading.set(false);

    const serviceMock = {
      leads,
      loading,
      error,
      pagination,
      isEmpty: computed(() => leads().length === 0 && !loading()),
      list: listSpy,
      delete: vi.fn(() => of(void 0)),
      markContacted: markContactedSpy,
      qualify: qualifySpy,
      convertToDeal: convertSpy,
      markLost: markLostSpy,
    };

    await TestBed.configureTestingModule({
      imports: [LeadListComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: LeadService, useValue: serviceMock },
        {
          provide: MatDialog,
          useValue: {
            open: dialogOpenSpy,
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(LeadListComponent);
    component = fixture.componentInstance;
    router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture.detectChanges();
  }, 30000);

  afterEach(() => {
    vi.restoreAllMocks();
  });

  const metaOf = (host: HTMLElement) =>
    host.querySelector('[data-testid="list-view-meta"]')?.textContent?.trim();

  it('shows the SLDS list-view card: icon tile, Leads heading, New Lead, search, tabs and table', () => {
    pagination.set({ page: 0, size: 20, totalElements: 6, totalPages: 1 });
    leads.set([lead({ id: 1, title: 'Acme renewal', status: 'NEW' })]);
    fixture.detectChanges();

    const card = (fixture.nativeElement as HTMLElement).querySelector('[data-testid="list-view"]') as HTMLElement;
    expect(card.querySelector('.list-view-icon--lead')).not.toBeNull();
    expect(card.querySelector('app-page-header h1')?.textContent?.trim()).toBe('Leads');
    expect(card.querySelector('app-page-header')?.textContent).toContain('New Lead');
    expect(card.querySelector('app-search-input')).not.toBeNull();
    expect(card.querySelector('.list-view-tabs mat-tab-group')).not.toBeNull();
    expect(card.querySelector('app-data-table')).not.toBeNull();
    expect(metaOf(card)).toBe('6 items • Sorted by Created Date');
    pagination.set({ page: 0, size: 20, totalElements: 1, totalPages: 1 });
  });

  it('names the sorted column in the meta line and falls back to Created Date', () => {
    const host = fixture.nativeElement as HTMLElement;
    component.onSort({ active: 'estimatedValue', direction: 'desc' });
    fixture.detectChanges();
    expect(metaOf(host)).toBe('1 item • Sorted by Estimated Value');

    component.onSort({ active: 'estimatedValue', direction: '' });
    fixture.detectChanges();
    expect(metaOf(host)).toBe('1 item • Sorted by Created Date');
  });


  it('shows the humanised status label in the Status column, not the enum (H-CRM-020 list badge)', () => {
    leads.set([lead({ id: 11, title: 'Fresh lead', status: 'NEW' })]);
    fixture.detectChanges();

    const row: HTMLElement = fixture.nativeElement.querySelector('tr.mat-mdc-row');
    expect(row.querySelector('app-status-badge')?.textContent?.trim()).toBe('New');
    expect(row.textContent).not.toContain('NEW');
  });

  it('shows the priority in words in the Priority column (DRG-760)', () => {
    leads.set([lead({ id: 11, title: 'Fresh lead', status: 'NEW', priority: 'HIGH' })]);
    fixture.detectChanges();

    const row: HTMLElement = fixture.nativeElement.querySelector('tr.mat-mdc-row');
    expect(row.querySelectorAll('td')[2]?.textContent?.trim()).toBe('High');
  });

  it('shows a dash when a lead has no priority', () => {
    leads.set([lead({ id: 12, title: 'Unset', status: 'NEW', priority: undefined })]);

    expect(component.tableRows()[0].priority).toBe('—');
  });

  it('labels the priority filter options but filters by the enum (DRG-760)', () => {
    expect(optionsOfSelectOffering(fixture, 'HIGH')).toEqual([
      ['', 'All priorities'],
      ['LOW', 'Low'],
      ['MEDIUM', 'Medium'],
      ['HIGH', 'High'],
      ['URGENT', 'Urgent'],
    ]);
  });

  it('gives each row menu trigger an accessible name with the lead title', () => {
    leads.set([lead({ id: 11, title: 'Fresh lead', status: 'NEW' })]);
    fixture.detectChanges();

    const trigger: HTMLElement = fixture.nativeElement.querySelector('td.actions-cell button');
    expect(trigger.getAttribute('aria-label')).toBe('Actions for Fresh lead');
  });

  it('ngOnInit loads the lead list', () => {
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'createdAt,desc', undefined, undefined, '');
  });

  it('onQualify calls LeadService.qualify and refreshes the list', () => {
    listSpy.mockClear();
    const contacted = lead({ id: 5, title: 'Warm lead', status: 'CONTACTED' });

    component.onQualify(contacted);

    expect(qualifySpy).toHaveBeenCalledWith(5);
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'createdAt,desc', undefined, undefined, '');
    expect(component.actionLoading()).toBe(false);
  });

  it('onConvert calls convertToDeal and navigates via convertedDealId', () => {
    listSpy.mockClear();
    dialogOpenSpy.mockReturnValueOnce({ afterClosed: () => of(true) });
    const qualified = lead({ id: 9, title: 'Ready', status: 'QUALIFIED' });

    component.onConvert(qualified);

    expect(dialogOpenSpy).toHaveBeenCalled();
    expect(convertSpy).toHaveBeenCalledWith(9);
    expect(router.navigate).toHaveBeenCalledWith(['/deals', 77]);
    expect(component.actionLoading()).toBe(false);
  });

  it('onConvert does nothing when confirm is cancelled', () => {
    dialogOpenSpy.mockReturnValueOnce({ afterClosed: () => of(false) });
    component.onConvert(lead({ id: 9, title: 'Ready', status: 'QUALIFIED' }));

    expect(convertSpy).not.toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('onConvert refreshes list when convertedDealId is missing', () => {
    convertSpy.mockReturnValueOnce(
      of(lead({ id: 9, title: 'Ready', status: 'CONVERTED', convertedDealId: undefined })),
    );
    dialogOpenSpy.mockReturnValueOnce({ afterClosed: () => of(true) });
    listSpy.mockClear();

    component.onConvert(lead({ id: 9, title: 'Ready', status: 'QUALIFIED' }));

    expect(router.navigate).not.toHaveBeenCalledWith(['/deals', expect.anything()]);
    expect(listSpy).toHaveBeenCalled();
  });

  it('onDelete uses ConfirmDialog then deletes', () => {
    const deleteSpy = vi.mocked(TestBed.inject(LeadService).delete);
    dialogOpenSpy.mockReturnValueOnce({ afterClosed: () => of(true) });
    listSpy.mockClear();

    component.onDelete(lead({ id: 4, title: 'Remove me', status: 'NEW' }));

    expect(dialogOpenSpy).toHaveBeenCalled();
    expect(deleteSpy).toHaveBeenCalledWith(4);
    expect(listSpy).toHaveBeenCalled();
  });

  it('onMarkContacted wires LeadService.markContacted', () => {
    listSpy.mockClear();
    component.onMarkContacted(lead({ id: 1, title: 'New', status: 'NEW' }));

    expect(markContactedSpy).toHaveBeenCalledWith(1);
    expect(listSpy).toHaveBeenCalled();
  });

  it('status-gates lost/edit helpers for lifecycle menu', () => {
    expect(component.canMarkLost('NEW')).toBe(true);
    expect(component.canMarkLost('CONTACTED')).toBe(true);
    expect(component.canMarkLost('QUALIFIED')).toBe(true);
    expect(component.canMarkLost('UNQUALIFIED')).toBe(false);
    expect(component.canMarkLost('CONVERTED')).toBe(false);
    expect(component.canEdit('CONVERTED')).toBe(false);
    expect(component.canDelete('CONVERTED')).toBe(false);
  });

  it('Unqualified tab passes UNQUALIFIED status to list', () => {
    listSpy.mockClear();
    // Tab order: All, New, Contacted, Qualified, Unqualified(4), Converted, Lost
    component.onTabChange(4);

    expect(listSpy).toHaveBeenCalledWith(0, 20, 'createdAt,desc', 'UNQUALIFIED', undefined, '');
  });

  it('priority filter forwards priority query to list', () => {
    listSpy.mockClear();
    component.onPriorityChange('HIGH');

    expect(listSpy).toHaveBeenCalledWith(0, 20, 'createdAt,desc', undefined, 'HIGH', '');
  });

  it('retains the title, priority, and status when changing filters or pages', () => {
    component.onPriorityChange('HIGH');
    component.onTabChange(1);
    component.onSearch('  Enterprise  ');
    expect(listSpy).toHaveBeenLastCalledWith(0, 20, 'createdAt,desc', 'NEW', 'HIGH', 'Enterprise');

    component.onPriorityChange('LOW');
    expect(listSpy).toHaveBeenLastCalledWith(0, 20, 'createdAt,desc', 'NEW', 'LOW', 'Enterprise');

    component.onPageChange({ pageIndex: 1, pageSize: 10, length: 11 });
    expect(listSpy).toHaveBeenLastCalledWith(1, 10, 'createdAt,desc', 'NEW', 'LOW', 'Enterprise');
  });

  it('clears actionLoading when qualify fails', () => {
    qualifySpy.mockReturnValueOnce(throwError(() => new Error('fail')));
    component.onQualify(lead({ id: 5, title: 'Warm', status: 'CONTACTED' }));
    expect(component.actionLoading()).toBe(false);
  });

  it('shows error banner and hides empty-state when load fails', () => {
    error.set('List failed [LEAD_LIST_DENIED]');
    fixture.detectChanges();

    const banner = fixture.nativeElement.querySelector('.error-banner[role="alert"]');
    expect(banner?.textContent).toContain('List failed [LEAD_LIST_DENIED]');
    expect(fixture.nativeElement.querySelector('app-empty-state')).toBeNull();
  });

  it('shows a no-match state when a search returns no leads', () => {
    const host = fixture.nativeElement as HTMLElement;
    leads.set([lead({ id: 1, title: 'Existing lead', status: 'NEW' })]);
    fixture.detectChanges();

    component.onSearch('  no matches  ');
    leads.set([]);
    fixture.detectChanges();

    const card = host.querySelector('app-empty-state');
    expect(card?.textContent).toContain('No matching leads');
    expect(card?.querySelector('button')).toBeNull();
    expect(host.querySelector('app-page-header')?.textContent).toContain('New Lead');
    expect(listSpy).toHaveBeenLastCalledWith(0, 20, 'createdAt,desc', undefined, undefined, 'no matches');
  });

  it('restores the first-lead action when search is cleared and the unfiltered list is empty', () => {
    const host = fixture.nativeElement as HTMLElement;
    component.onSearch('no matches');
    component.onSearch('  ');
    fixture.detectChanges();

    const card = host.querySelector('app-empty-state');
    expect(card?.textContent).toContain('No leads yet');
    const create = card?.querySelector('button');
    expect(create?.textContent).toContain('Create Lead');
    create?.click();
    expect(router.navigate).toHaveBeenCalledWith(['/leads', 'new']);
    expect(listSpy).toHaveBeenLastCalledWith(0, 20, 'createdAt,desc', undefined, undefined, '');
  });

  it('clearError dismisses the banner', () => {
    error.set('List failed [LEAD_LIST_DENIED]');
    fixture.detectChanges();

    component.clearError();
    fixture.detectChanges();

    expect(error()).toBeNull();
    expect(fixture.nativeElement.querySelector('.error-banner')).toBeNull();
  });

  it('does not show a first-lead empty state when the first read fails and Dismiss is clicked', () => {
    leads.set([]);
    loading.set(false);
    error.set('List failed [LEAD_LIST_DENIED]');
    fixture.detectChanges();
    listSpy.mockClear();

    const host = fixture.nativeElement as HTMLElement;
    const dismiss = [...host.querySelectorAll<HTMLButtonElement>('[role="alert"] button')]
      .find(button => button.textContent?.trim() === 'Dismiss');
    expect(dismiss).toBeDefined();
    dismiss?.click();
    fixture.detectChanges();

    expect(host.querySelector('[role="alert"]')).toBeNull();
    expect(host.querySelector('app-empty-state')).toBeNull();
    expect(listSpy).not.toHaveBeenCalled();

    listSpy.mockImplementationOnce(() => loading.set(true));
    component.retry();
    fixture.detectChanges();
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'createdAt,desc', undefined, undefined, '');
    expect(host.querySelector('app-empty-state')).toBeNull();

    loading.set(false);
    fixture.detectChanges();
    expect(host.querySelector('app-empty-state')?.textContent).toContain('No leads yet');
    expect(host.querySelector('app-empty-state button')?.textContent).toContain('Create Lead');
  });

  it('keeps loaded lead rows visible when dismissing a later list error', () => {
    leads.set([lead({ id: 1, title: 'Persisted Lead', status: 'NEW' })]);
    loading.set(false);
    error.set('List refresh failed');
    fixture.detectChanges();

    component.clearError();
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelector('[role="alert"]')).toBeNull();
    expect(host.querySelector('app-data-table')?.textContent).toContain('Persisted Lead');
    expect(host.querySelector('app-empty-state')).toBeNull();
  });

  it('retry reloads the list', () => {
    listSpy.mockClear();
    error.set('List failed [LEAD_LIST_DENIED]');
    component.retry();
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'createdAt,desc', undefined, undefined, '');
  });

  it('retries the requested lead page after a filter change fails', () => {
    const original = pagination();
    try {
      component.onTabChange(1);
      component.onPriorityChange('HIGH');
      component.onPageChange({ pageIndex: 1, pageSize: 10, length: 12 });
      pagination.set({ page: 1, size: 10, totalElements: 12, totalPages: 2 });

      component.onSearch('Enterprise');
      expect(listSpy).toHaveBeenLastCalledWith(0, 20, 'createdAt,desc', 'NEW', 'HIGH', 'Enterprise');
      error.set('List failed');
      component.retry();

      expect(listSpy).toHaveBeenLastCalledWith(0, 20, 'createdAt,desc', 'NEW', 'HIGH', 'Enterprise');
    } finally {
      pagination.set(original);
    }
  });

  it('renders shared DataTable when leads are loaded', () => {
    leads.set([lead({ id: 1, title: 'Warm', status: 'NEW' })]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelector('app-data-table')).toBeTruthy();
  });
});
