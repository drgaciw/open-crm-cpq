import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { computed, signal } from '@angular/core';
import { of } from 'rxjs';
import { RuleSetListComponent } from './rule-set-list.component';
import { RuleSetCreateDialogComponent } from '../rule-set-create-dialog/rule-set-create-dialog.component';
import { MOCK_RULE_SETS } from '../rule-sets.mock';
import { RuleSetService } from '@frontend/cpq-pricing-data-access';
import { PaginationMeta, RuleSetDto } from '@frontend/shared-models';

describe('RuleSetListComponent', () => {
  let fixture: ComponentFixture<RuleSetListComponent>;
  let component: RuleSetListComponent;
  let router: Router;
  let listSpy: ReturnType<typeof vi.fn>;
  let listByStatusSpy: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;

  const ruleSets = signal<RuleSetDto[]>([...MOCK_RULE_SETS]);
  const loading = signal(false);
  const error = signal<string | null>(null);
  const pagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: MOCK_RULE_SETS.length,
    totalPages: 1,
  });

  beforeEach(async () => {
    listSpy = vi.fn(() => {
      ruleSets.set([...MOCK_RULE_SETS]);
      pagination.set({
        page: 0,
        size: 20,
        totalElements: MOCK_RULE_SETS.length,
        totalPages: 1,
      });
    });
    listByStatusSpy = vi.fn((status: string) => {
      const next = MOCK_RULE_SETS.filter((r) => r.status === status);
      ruleSets.set(next);
      pagination.set({
        page: 0,
        size: 20,
        totalElements: next.length,
        totalPages: Math.max(1, Math.ceil(next.length / 20) || 1),
      });
    });

    const serviceMock = {
      ruleSets,
      loading,
      error,
      pagination,
      isEmpty: computed(() => ruleSets().length === 0 && !loading()),
      list: listSpy,
      listByStatus: listByStatusSpy,
      selectedRuleSet: signal<RuleSetDto | null>(null),
    };

    dialogOpen = vi.fn().mockReturnValue({
      afterClosed: () => of(undefined),
    });

    await TestBed.configureTestingModule({
      imports: [RuleSetListComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: RuleSetService, useValue: serviceMock },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(RuleSetListComponent);
    component = fixture.componentInstance;
    router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    ruleSets.set([...MOCK_RULE_SETS]);
    loading.set(false);
    error.set(null);
  });

  it('loads rule sets via RuleSetService.list on init', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
    expect(compiled.textContent).toContain('Rule sets');
    expect(compiled.textContent).toContain('/api/v1/rule-sets');
    expect(component.tableRows().length).toBe(MOCK_RULE_SETS.length);
    expect(compiled.textContent).toContain('Standard Pricing');
  });

  it('filters by status via RuleSetService.listByStatus', () => {
    component.onStatusChange('ACTIVE');
    fixture.detectChanges();

    expect(listByStatusSpy).toHaveBeenCalledWith('ACTIVE', 0, 20);
    expect(component.tableRows().length).toBe(1);
    expect(component.tableRows()[0].name).toBe('Enterprise Discount');
  });

  it('shows empty state when filters match nothing', () => {
    listByStatusSpy.mockImplementation(() => {
      ruleSets.set([]);
      pagination.set({
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
      });
    });
    component.onStatusChange('ARCHIVED');
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(component.isEmpty()).toBe(true);
    expect(compiled.textContent).toContain('No matching rule sets');
  });

  it('shows empty state when there are no rule sets', () => {
    ruleSets.set([]);
    pagination.set({
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
    });
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('No rule sets yet');
  });

  it('keeps a failed first read out of the empty state until a new read succeeds', () => {
    ruleSets.set([]);
    loading.set(false);
    error.set('Scoped list unavailable');
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    const alert = el.querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('Scoped list unavailable');
    expect(el.querySelector('app-empty-state')).toBeNull();
    listSpy.mockClear();
    const retry = alert?.querySelector<HTMLButtonElement>('button');
    assert.exists(retry);
    retry.click();
    fixture.detectChanges();

    expect(el.querySelector('[role="alert"]')).toBeNull();
    expect(el.querySelector('app-empty-state')).toBeNull();
    expect(el.querySelector('app-data-table')).toBeNull();
    expect(el.querySelector('h1')).toBeTruthy();
    expect(listSpy).not.toHaveBeenCalled();

    listByStatusSpy.mockImplementationOnce(() => loading.set(true));
    component.onStatusChange('ACTIVE');
    fixture.detectChanges();
    expect(el.querySelector('app-empty-state')).toBeNull();

    ruleSets.set([]);
    loading.set(false);
    fixture.detectChanges();
    expect(el.querySelector('app-empty-state')?.textContent).toContain('No matching rule sets');
    expect(el.querySelector('app-empty-state button')).toBeNull();
  });

  it('shows error banner when RuleSetService.error is set', () => {
    error.set('Failed to load rule sets');
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Failed to load rule sets');
  });

  it('navigates to detail on row click', () => {
    component.onRowClick(component.tableRows()[0]);
    expect(router.navigate).toHaveBeenCalledWith(['/rule-sets', 1]);
  });

  it('opens create dialog and navigates on success', () => {
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(MOCK_RULE_SETS[0]),
    });
    component.openCreateDialog();
    expect(dialogOpen).toHaveBeenCalledWith(
      RuleSetCreateDialogComponent,
      expect.objectContaining({ width: '560px', disableClose: true }),
    );
    expect(router.navigate).toHaveBeenCalledWith(['/rule-sets', 1]);
  });

  it('clears status filter and reloads all', () => {
    component.onStatusChange('DRAFT');
    listSpy.mockClear();
    component.clearStatusFilter();
    expect(component.statusFilter()).toBe('');
    expect(listSpy).toHaveBeenCalledWith(0, 20, 'name,asc');
  });

  it('renders inside the SLDS list view with an info icon tile, meta line and status filter in the toolbar', () => {
    const el = fixture.nativeElement as HTMLElement;
    const card = el.querySelector('[data-testid="list-view"]') as HTMLElement;
    expect(card).toBeTruthy();
    expect(card.querySelector('.list-view-icon')?.classList).toContain('list-view-icon--tone-info');
    expect(card.querySelector('.list-view-heading h1')?.textContent).toContain('Rule sets');
    expect(card.querySelector('[data-testid="list-view-meta"]')?.textContent?.trim()).toBe(
      `${MOCK_RULE_SETS.length} items • Sorted by Name`,
    );
    expect(card.querySelector('.list-view-controls [aria-label="Filter by status"]')).toBeTruthy();
    expect(card.querySelector('.list-view-body app-data-table')).toBeTruthy();
    const create = Array.from(card.querySelectorAll('.list-view-heading button')).find((b) =>
      b.textContent?.includes('New rule set'),
    );
    expect(create).toBeTruthy();
  });

  it('counts the filtered result in the meta line', () => {
    component.onStatusChange('ACTIVE');
    fixture.detectChanges();
    const meta = (fixture.nativeElement as HTMLElement).querySelector('[data-testid="list-view-meta"]');
    expect(meta?.textContent?.trim()).toBe('1 item • Sorted by Name');
  });
});
