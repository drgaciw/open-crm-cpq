import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { signal, computed } from '@angular/core';
import { of } from 'rxjs';
import { PageEvent } from '@angular/material/paginator';
import { OrganizationListComponent } from './organization-list.component';
import { OrganizationService } from '../organization.service';
import { OrganizationDto, PaginationMeta } from '@frontend/shared-models';

describe('OrganizationListComponent SearchInput wiring', () => {
  let fixture: ComponentFixture<OrganizationListComponent>;
  let component: OrganizationListComponent;
  let listSpy: ReturnType<typeof vi.fn>;
  let searchSpy: ReturnType<typeof vi.fn>;

  const initialPagination: PaginationMeta = {
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  };
  const pagination = signal(initialPagination);
  const organizations = signal<OrganizationDto[]>([]);
  const loading = signal(false);
  const error = signal<string | null>(null);

  // Angular TestBed compile can exceed Vitest's default 10s hookTimeout under load.
  beforeEach(async () => {
    pagination.set(initialPagination);
    listSpy = vi.fn();
    searchSpy = vi.fn();
    error.set(null);

    await TestBed.configureTestingModule({
      imports: [OrganizationListComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: OrganizationService,
          useValue: {
            organizations,
            loading,
            error,
            pagination,
            isEmpty: computed(() => organizations().length === 0 && !loading()),
            list: listSpy,
            search: searchSpy,
            delete: vi.fn(() => of(void 0)),
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(OrganizationListComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }, 30000);

  afterEach(() => {
    vi.restoreAllMocks();
  });

  const metaOf = (host: HTMLElement) =>
    host.querySelector('[data-testid="list-view-meta"]')?.textContent?.trim();

  it('shows the SLDS list-view card with the account count sorted by name', () => {
    pagination.set({ page: 0, size: 20, totalElements: 3, totalPages: 1 });
    organizations.set([org({ id: 1, name: 'Acme' })]);
    fixture.detectChanges();

    const card = (fixture.nativeElement as HTMLElement).querySelector('[data-testid="list-view"]') as HTMLElement;
    expect(card.querySelector('.list-view-icon--account')).not.toBeNull();
    expect(card.querySelector('app-page-header h1')?.textContent?.trim()).toBe('Accounts');
    expect(card.querySelector('app-page-header')?.textContent).toContain('New Account');
    expect(card.querySelector('app-search-input')).not.toBeNull();
    expect(card.querySelector('[data-testid="account-industry-filter"]')).not.toBeNull();
    expect(card.querySelector('app-data-table')).not.toBeNull();
    expect(metaOf(card)).toBe('3 items • Sorted by Name');

    component.onSort({ active: 'owner', direction: 'desc' });
    fixture.detectChanges();
    expect(metaOf(card)).toBe('3 items • Sorted by Owner');
    organizations.set([]);
  });


  it('ngOnInit loads the organization list', () => {
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
  });

  it('renders shared SearchInput instead of raw input', () => {
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('app-search-input')).toBeTruthy();
    expect(el.querySelector('input[aria-label="Search organizations"]')).toBeNull();
  });

  it('renders app-page-header and app-empty-state with Create Organization CTA', () => {
    organizations.set([]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('app-page-header')).toBeTruthy();
    expect(el.querySelector('app-empty-state')).toBeTruthy();
    expect(el.querySelector('.empty-state-title')?.textContent).toContain('No accounts yet');
    expect(el.querySelector('.empty-state-action')?.textContent).toContain('Create Account');
  });

  it('shows error banner and hides empty-state on failed load', () => {
    organizations.set([]);
    loading.set(false);
    error.set('Failed to load organizations [ORGS_UNAVAILABLE]');
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const banner = el.querySelector('.error-banner') as HTMLElement;
    expect(banner).toBeTruthy();
    expect(banner.getAttribute('role')).toBe('alert');
    expect(banner.textContent).toContain('Failed to load organizations [ORGS_UNAVAILABLE]');
    expect(el.querySelector('app-empty-state')).toBeNull();
  });

  it('clearError dismisses the banner', () => {
    error.set('Failed to load organizations [ORGS_UNAVAILABLE]');
    fixture.detectChanges();
    component.clearError();
    fixture.detectChanges();
    expect(error()).toBeNull();
    expect((fixture.nativeElement as HTMLElement).querySelector('.error-banner')).toBeNull();
  });

  it('keeps an unresolved first page out of the empty state after Dismiss until a successful retry', () => {
    const el = fixture.nativeElement as HTMLElement;
    organizations.set([]);
    loading.set(false);
    error.set('Failed to load organizations [ORGS_UNAVAILABLE]');
    fixture.detectChanges();
    listSpy.mockClear();

    const dismiss = [...el.querySelectorAll<HTMLButtonElement>('[role="alert"] button')]
      .find((button) => button.textContent?.trim() === 'Dismiss');
    assert.exists(dismiss);
    dismiss.click();
    fixture.detectChanges();

    expect(el.querySelector('[role="alert"]')).toBeNull();
    expect(el.querySelector('app-empty-state')).toBeNull();
    expect(el.querySelector('h1')?.textContent).toContain('Accounts');
    expect(listSpy).not.toHaveBeenCalled();

    listSpy.mockImplementationOnce(() => loading.set(true));
    component.onRetry();
    fixture.detectChanges();
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
    expect(el.querySelector('app-empty-state')).toBeNull();

    organizations.set([]);
    loading.set(false);
    fixture.detectChanges();
    expect(el.querySelector('.empty-state-title')?.textContent).toContain('No accounts yet');
    expect(el.querySelector('.empty-state-action')?.textContent).toContain('Create Account');
  });

  it('keeps the loaded account visible when dismissing a later list error', () => {
    const el = fixture.nativeElement as HTMLElement;
    organizations.set([org({ id: 12, name: 'Persisted account' })]);
    loading.set(false);
    error.set('Failed to refresh organizations [ORGS_UNAVAILABLE]');
    fixture.detectChanges();

    component.clearError();
    fixture.detectChanges();

    expect(el.querySelector('[role="alert"]')).toBeNull();
    expect(el.querySelector('app-data-table')?.textContent).toContain('Persisted account');
    expect(el.querySelector('app-empty-state')).toBeNull();
  });

  it('onRetry reloads list when not searching', () => {
    listSpy.mockClear();
    error.set('Failed to load organizations [ORGS_UNAVAILABLE]');
    component.onRetry();
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
  });

  it('retries the first page requested by the filtered search after a later page was displayed', () => {
    pagination.set({ page: 1, size: 10, totalElements: 11, totalPages: 2 });
    loading.set(false);
    component.onSearch('  enterprise  ');
    component.onIndustryFilter('Technology');
    component.onTerritoryFilter('  West  ');
    component.onSort({ active: 'owner', direction: 'desc' });
    component.onOwnerFilter('  ada  ');

    const filters = { industry: 'Technology', territory: 'West', ownerId: 'ada' };
    expect(searchSpy).toHaveBeenLastCalledWith('enterprise', 0, 10, 'ownerId,desc', filters);

    error.set('Search unavailable [ORGS_UNAVAILABLE]');
    fixture.detectChanges();
    searchSpy.mockClear();
    const host = fixture.nativeElement as HTMLElement;
    const retry = [...host.querySelectorAll<HTMLButtonElement>('[role="alert"] button')]
      .find(button => button.textContent?.trim() === 'Retry');
    expect(retry).toBeDefined();
    retry?.click();
    expect(searchSpy).toHaveBeenCalledWith('enterprise', 0, 10, 'ownerId,desc', filters);
  });

  it('retries the requested page size when changing page size failed', () => {
    pagination.set({ page: 0, size: 20, totalElements: 21, totalPages: 2 });
    component.onPageChange({ pageIndex: 0, pageSize: 50, length: 21 });
    expect(listSpy).toHaveBeenLastCalledWith(0, 50, 'name,asc');

    listSpy.mockClear();
    error.set('List unavailable [ORGS_UNAVAILABLE]');
    component.onRetry();

    expect(listSpy).toHaveBeenCalledWith(0, 50, 'name,asc');
  });

  it('loading spinner wrapper exposes role=status and aria-live=polite', () => {
    loading.set(true);
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    const loadingEl = el.querySelector('.loading-overlay') as HTMLElement;
    expect(loadingEl).toBeTruthy();
    expect(loadingEl.getAttribute('role')).toBe('status');
    expect(loadingEl.getAttribute('aria-live')).toBe('polite');
  });

  it('onSearch with term calls OrganizationService.search', () => {
    component.onSearch('  acme  ');
    expect(searchSpy).toHaveBeenCalledWith('acme', 0, 20, 'name,asc');
  });

  it('onSearch with blank term reloads list', () => {
    listSpy.mockClear();
    component.onSearch('   ');
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
    expect(searchSpy).not.toHaveBeenCalled();
  });

  it('uses Account product copy on the list', () => {
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('h1')?.textContent).toContain('Accounts');
    expect(el.textContent).toContain('New Account');
    expect(el.querySelector('app-search-input input')?.getAttribute('placeholder')).toBe(
      'Search accounts...',
    );
  });

  it('empty state invites the seller to create an account', () => {
    organizations.set([]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('.empty-state-title')?.textContent).toContain('No accounts yet');
    expect(el.querySelector('.empty-state-action')?.textContent).toContain('Create Account');
  });

  it('explains an empty filtered result without claiming there are no accounts', () => {
    organizations.set([]);
    loading.set(false);
    error.set(null);
    component.onTerritoryFilter('West');
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('.empty-state-title')?.textContent).toContain('No matching accounts');
    expect(el.querySelector('.empty-state-message')?.textContent).toContain('filters');
    expect(el.querySelector('.empty-state-action')).toBeNull();
  });

  it('offers industry, territory, and owner filters', () => {
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('[data-testid="account-industry-filter"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="account-territory-filter"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="account-owner-filter"]')).toBeTruthy();
  });

  it('requests filters from the server rather than narrowing a loaded page', () => {
    organizations.set([
      org({ id: 1, name: 'Acme', industry: 'Technology', territory: 'West', ownerId: 'ada' }),
      org({ id: 2, name: 'Globex', industry: 'Finance', territory: 'East', ownerId: 'grace' }),
    ]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();
    listSpy.mockClear();

    component.onIndustryFilter('Technology');
    fixture.detectChanges();

    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Acme');
    expect(text).toContain('Globex');
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc', {
      industry: 'Technology',
      territory: '',
      ownerId: '',
    });
  });

  it('renders shared DataTable when accounts are loaded', () => {
    organizations.set([org({ id: 1, name: 'Acme' })]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();

    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('app-data-table')).toBeTruthy();
    expect(el.querySelector('table[mat-table], table.mat-mdc-table')).toBeTruthy();
  });

  it('keeps the search query when the seller changes page', () => {
    component.onSearch('acme');
    searchSpy.mockClear();
    listSpy.mockClear();
    const event: PageEvent = { pageIndex: 2, pageSize: 10, length: 40, previousPageIndex: 0 };
    component.onPageChange(event);
    expect(searchSpy).toHaveBeenCalledWith('acme', 2, 10, 'name,asc');
    expect(listSpy).not.toHaveBeenCalled();
  });

  it('labels archive as a soft hide and still calls delete', () => {
    const row = org({ id: 4, name: 'To Hide' });
    organizations.set([row]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();

    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true);
    component.onDelete(row);
    expect(confirmSpy).toHaveBeenCalledWith(
      'Archive "To Hide"? The account will be hidden from lists.',
    );
  });

  // Found by the Jev + Playwright MCP UAT (2026-11-15): every row menu was named "Account actions",
  // so a screen reader could not tell rows apart (as H-A11Y-003 for opportunities).
  it('names each row actions button after its account', () => {
    organizations.set([org({ id: 8, name: 'Named' }), org({ id: 9, name: 'Other' })]);
    loading.set(false);
    error.set(null);
    fixture.detectChanges();
    const labels = Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll('button[aria-label^="Actions for"]'),
    ).map((b) => b.getAttribute('aria-label'));
    expect(labels).toEqual(['Actions for Named', 'Actions for Other']);
  });
});

function org(
  partial: Partial<OrganizationDto> & Pick<OrganizationDto, 'id' | 'name'>,
): OrganizationDto {
  return {
    uuid: `u-${partial.id}`,
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}
