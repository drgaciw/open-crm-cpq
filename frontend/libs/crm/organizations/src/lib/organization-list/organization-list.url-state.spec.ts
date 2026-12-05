import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, ParamMap, Params, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { signal, computed } from '@angular/core';
import { BehaviorSubject, of } from 'rxjs';
import { OrganizationListComponent } from './organization-list.component';
import { OrganizationService } from '../organization.service';
import { OrganizationDto, PaginationMeta } from '@frontend/shared-models';
import { SearchInputComponent } from '@frontend/shared-ui';
import { By } from '@angular/platform-browser';

/**
 * DRG-515 AC3: the account list state (search, filters, sort, page) lives in the URL,
 * so refresh, back and a shared link reopen the same list.
 */
describe('OrganizationListComponent URL list state (DRG-515)', () => {
  let fixture: ComponentFixture<OrganizationListComponent>;
  let component: OrganizationListComponent;
  let listSpy: ReturnType<typeof vi.fn>;
  let searchSpy: ReturnType<typeof vi.fn>;
  let navigateSpy: ReturnType<typeof vi.fn>;
  let queryParamMap: BehaviorSubject<ParamMap>;
  let route: Partial<ActivatedRoute>;

  const pagination = signal<PaginationMeta>({ page: 0, size: 20, totalElements: 0, totalPages: 0 });
  const organizations = signal<OrganizationDto[]>([]);
  const loading = signal(false);
  const error = signal<string | null>(null);

  async function create(params: Params): Promise<void> {
    pagination.set({ page: 0, size: 20, totalElements: 0, totalPages: 0 });
    organizations.set([]);
    loading.set(false);
    error.set(null);
    listSpy = vi.fn();
    searchSpy = vi.fn();
    navigateSpy = vi.fn(() => Promise.resolve(true));
    queryParamMap = new BehaviorSubject(convertToParamMap(params));
    route = { queryParamMap: queryParamMap.asObservable() };

    await TestBed.configureTestingModule({
      imports: [OrganizationListComponent],
      providers: [
        provideNoopAnimations(),
        { provide: ActivatedRoute, useValue: route },
        { provide: Router, useValue: { navigate: navigateSpy } },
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
  }

  afterEach(() => {
    vi.restoreAllMocks();
    TestBed.resetTestingModule();
  });

  const host = () => fixture.nativeElement as HTMLElement;
  const metaOf = () => host().querySelector('[data-testid="list-view-meta"]')?.textContent?.trim();

  it('restores search, filters, sort and page from a shared link on first load', async () => {
    await create({
      q: 'acme',
      industry: 'Technology',
      territory: 'West',
      owner: 'ada',
      sort: 'owner,desc',
      page: '2',
      size: '50',
    });

    expect(searchSpy).toHaveBeenCalledTimes(1);
    expect(searchSpy).toHaveBeenCalledWith('acme', 2, 50, 'ownerId,desc', {
      industry: 'Technology',
      territory: 'West',
      ownerId: 'ada',
    });
    expect(listSpy).not.toHaveBeenCalled();
    expect(component.industryFilter()).toBe('Technology');
    expect(component.territoryFilter()).toBe('West');
    expect(component.ownerFilter()).toBe('ada');
    expect(component.searchQuery()).toBe('acme');
    expect(metaOf()).toContain('Sorted by Owner');
    const searchInput = fixture.debugElement.query(By.directive(SearchInputComponent))
      .componentInstance as SearchInputComponent;
    expect(searchInput.searchValue()).toBe('acme');
  });

  it('loads the default list when the URL carries no list state', async () => {
    await create({});
    expect(listSpy).toHaveBeenCalledTimes(1);
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
    expect(navigateSpy).not.toHaveBeenCalled();
  });

  it('drops unknown or malformed list params instead of sending them to the server', async () => {
    await create({
      sort: 'password,sideways',
      page: '-3',
      size: '999',
      industry: 'Not an industry',
      territory: 'West',
    });
    expect(listSpy).toHaveBeenCalledTimes(1);
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc', {
      industry: '',
      territory: 'West',
      ownerId: '',
    });
    expect(component.industryFilter()).toBe('');
    expect(component.territoryFilter()).toBe('West');
    expect(metaOf()).toContain('Sorted by Name');
  });

  it('writes a filter change to the URL as a new history entry', async () => {
    await create({});
    component.onIndustryFilter('Finance');

    expect(navigateSpy).toHaveBeenLastCalledWith([], {
      relativeTo: route,
      queryParams: {
        q: null,
        industry: 'Finance',
        territory: null,
        owner: null,
        sort: null,
        page: null,
        size: null,
      },
      queryParamsHandling: 'merge',
      replaceUrl: false,
    });
  });

  it('replaces the URL while the seller types a text filter, so back is not flooded', async () => {
    await create({});
    component.onTerritoryFilter('We');
    expect(navigateSpy).toHaveBeenLastCalledWith(
      [],
      expect.objectContaining({
        queryParams: expect.objectContaining({ territory: 'We' }),
        replaceUrl: true,
      }),
    );
  });

  it('writes sort (as the column key) and page to the URL', async () => {
    await create({});
    component.onSort({ active: 'owner', direction: 'desc' });
    component.onPageChange({ pageIndex: 3, pageSize: 50, length: 500 });
    expect(navigateSpy).toHaveBeenLastCalledWith(
      [],
      expect.objectContaining({
        queryParams: expect.objectContaining({ sort: 'owner,desc', page: 3, size: 50 }),
      }),
    );
  });

  it('reloads from the URL when back or forward changes the query params', async () => {
    await create({ industry: 'Finance' });
    listSpy.mockClear();

    queryParamMap.next(convertToParamMap({ territory: 'East', sort: 'city,asc' }));

    expect(listSpy).toHaveBeenCalledTimes(1);
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'city,asc', {
      industry: '',
      territory: 'East',
      ownerId: '',
    });
    expect(component.industryFilter()).toBe('');
    expect(component.territoryFilter()).toBe('East');
  });

  it('does not reload twice when the URL echoes a change the list already made', async () => {
    await create({});
    listSpy.mockClear();

    component.onIndustryFilter('Finance');
    expect(listSpy).toHaveBeenCalledTimes(1);
    expect(navigateSpy).toHaveBeenCalledTimes(1);

    queryParamMap.next(convertToParamMap({ industry: 'Finance' }));
    expect(listSpy).toHaveBeenCalledTimes(1);
  });

  it('searches again for the same term after back cleared the restored search', async () => {
    vi.useFakeTimers();
    try {
      await create({});
      const searchInput = fixture.debugElement.query(By.directive(SearchInputComponent))
        .componentInstance as SearchInputComponent;

      // Type "acme" through the search box, as the template does.
      searchInput.onSearchChange('acme');
      vi.advanceTimersByTime(300);
      expect(searchSpy).toHaveBeenLastCalledWith('acme', 0, 20, 'name,asc');

      // Back: the URL no longer carries q, so the list and the box are cleared.
      listSpy.mockClear();
      searchSpy.mockClear();
      queryParamMap.next(convertToParamMap({}));
      expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
      expect(searchInput.searchValue()).toBe('');

      // Typing the same term again must search again.
      searchInput.onSearchChange('acme');
      vi.advanceTimersByTime(300);
      expect(searchSpy).toHaveBeenCalledWith('acme', 0, 20, 'name,asc');
    } finally {
      vi.useRealTimers();
    }
  });

  it('does not let a search still in its debounce overwrite a back navigation', async () => {
    vi.useFakeTimers();
    try {
      await create({ industry: 'Finance' });
      const searchInput = fixture.debugElement.query(By.directive(SearchInputComponent))
        .componentInstance as SearchInputComponent;

      searchInput.onSearchChange('acm');
      vi.advanceTimersByTime(100);

      // Back within the debounce window restores the previous entry.
      queryParamMap.next(convertToParamMap({ industry: 'Technology' }));
      navigateSpy.mockClear();
      searchSpy.mockClear();
      vi.advanceTimersByTime(500);

      expect(navigateSpy).not.toHaveBeenCalled();
      expect(searchSpy).not.toHaveBeenCalled();
      expect(component.searchQuery()).toBe('');
      expect(component.industryFilter()).toBe('Technology');
    } finally {
      vi.useRealTimers();
    }
  });

  it('replaces the URL for search and owner typing too', async () => {
    await create({});
    component.onSearch('acme');
    expect(navigateSpy).toHaveBeenLastCalledWith(
      [],
      expect.objectContaining({ queryParams: expect.objectContaining({ q: 'acme' }), replaceUrl: true }),
    );
    component.onOwnerFilter('ada');
    expect(navigateSpy).toHaveBeenLastCalledWith(
      [],
      expect.objectContaining({ queryParams: expect.objectContaining({ owner: 'ada' }), replaceUrl: true }),
    );
  });
});
