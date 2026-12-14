import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { signal } from '@angular/core';
import { of, throwError } from 'rxjs';
import { ConfirmDialogComponent } from '@frontend/shared-ui';
import { RuleSetDetailComponent } from './rule-set-detail.component';
import {
  RuleService,
  RuleSetService,
} from '@frontend/cpq-pricing-data-access';
import { PaginationMeta, RuleDto, RuleSetDto } from '@frontend/shared-models';
import {
  MOCK_RULE_SETS,
  MOCK_RULES,
  findMockRuleSet,
  findMockRulesForSet,
} from '../rule-sets.mock';
import { RuleDialogComponent } from '../rule-dialog/rule-dialog.component';
import { RuleImpactDialogComponent } from '../rule-impact-dialog/rule-impact-dialog.component';

describe('RuleSetDetailComponent', () => {
  let fixture: ComponentFixture<RuleSetDetailComponent>;
  let component: RuleSetDetailComponent;
  let router: Router;
  let getByIdSpy: ReturnType<typeof vi.fn>;
  let listByRuleSetSpy: ReturnType<typeof vi.fn>;
  let activateSpy: ReturnType<typeof vi.fn>;
  let deprecateSpy: ReturnType<typeof vi.fn>;
  let deleteRuleSpy: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;
  let navigateSpy: ReturnType<typeof vi.fn>;

  const selectedRuleSet = signal<RuleSetDto | null>(MOCK_RULE_SETS[0]);
  const ruleSetLoading = signal(false);
  const ruleSetError = signal<string | null>(null);
  const detailReadUnavailableId = signal<number | null>(null);

  const rules = signal<RuleDto[]>(findMockRulesForSet(1));
  const confirmedRuleSetId = signal<number | null>(1);
  const rulesLoading = signal(false);
  const rulesError = signal<string | null>(null);
  const rulesPagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: findMockRulesForSet(1).length,
    totalPages: 1,
  });

  // Angular TestBed compile can exceed Vitest's default 10s hookTimeout under load.
  beforeEach(async () => {
    detailReadUnavailableId.set(null);
    getByIdSpy = vi.fn((id: number) => {
      selectedRuleSet.set(findMockRuleSet(id) ?? null);
      ruleSetLoading.set(false);
    });
    listByRuleSetSpy = vi.fn((ruleSetId: number) => {
      const next = findMockRulesForSet(ruleSetId);
      rules.set(next);
      confirmedRuleSetId.set(ruleSetId);
      rulesPagination.set({
        page: 0,
        size: 20,
        totalElements: next.length,
        totalPages: 1,
      });
      rulesLoading.set(false);
    });
    activateSpy = vi.fn().mockReturnValue(
      of({ ...MOCK_RULE_SETS[0], status: 'ACTIVE' as const }),
    );
    deprecateSpy = vi.fn().mockReturnValue(
      of({ ...MOCK_RULE_SETS[1], status: 'DEPRECATED' as const }),
    );
    deleteRuleSpy = vi.fn().mockReturnValue(of(void 0));

    dialogOpen = vi.fn().mockReturnValue({
      afterClosed: () => of(true),
    });

    const ruleSetServiceMock = {
      selectedRuleSet,
      detailLoading: ruleSetLoading,
      detailError: ruleSetError,
      detailReadUnavailableId,
      getById: getByIdSpy,
      activate: activateSpy,
      deprecate: deprecateSpy,
    };

    const ruleServiceMock = {
      rules,
      confirmedRuleSetId,
      loading: rulesLoading,
      error: rulesError,
      pagination: rulesPagination,
      listByRuleSet: listByRuleSetSpy,
      delete: deleteRuleSpy,
    };

    await TestBed.configureTestingModule({
      imports: [RuleSetDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: RuleSetService, useValue: ruleSetServiceMock },
        { provide: RuleService, useValue: ruleServiceMock },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(RuleSetDetailComponent);
    fixture.componentRef.setInput('id', '1');
    component = fixture.componentInstance;
    router = TestBed.inject(Router);
    navigateSpy = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture.detectChanges();
  }, 30000);

  afterEach(() => {
    vi.restoreAllMocks();
    selectedRuleSet.set(MOCK_RULE_SETS[0]);
    rules.set(findMockRulesForSet(1));
    confirmedRuleSetId.set(1);
    ruleSetLoading.set(false);
    rulesLoading.set(false);
    ruleSetError.set(null);
    rulesError.set(null);
  });

  it('loads rule set and nested rules via listByRuleSet on init', () => {
    expect(getByIdSpy).toHaveBeenCalledWith(1);
    expect(listByRuleSetSpy).toHaveBeenCalledWith(1);
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Standard Pricing');
    expect(compiled.textContent).toContain('List price floor');
    expect(compiled.textContent).toContain('Activate');
  });

  it('activates DRAFT rule set via ConfirmDialog + RuleSetService.activate', () => {
    component.confirmActivate();
    expect(dialogOpen).toHaveBeenCalledWith(
      ConfirmDialogComponent,
      expect.objectContaining({
        data: expect.objectContaining({
          confirmText: 'Activate',
          message: expect.stringContaining('does not bulk-activate'),
        }),
      }),
    );
    expect(
      (fixture.nativeElement as HTMLElement).querySelector(
        '[data-testid="activate-scope-note"]',
      )?.textContent,
    ).toContain('does not change managed policies');
    expect(activateSpy).toHaveBeenCalledWith(1);
    expect(selectedRuleSet()?.status).toBe('ACTIVE');
  });

  it('shows Deprecate for ACTIVE rule sets and calls deprecate', () => {
    // Keep route id in sync with selectedRuleSet.id (computed ruleSet() gates on match).
    const activeOnRoute: RuleSetDto = {
      ...MOCK_RULE_SETS[1],
      id: 1,
    };
    selectedRuleSet.set(activeOnRoute);
    fixture.detectChanges();
    expect(component.canDeprecate()).toBe(true);
    expect(component.canActivate()).toBe(false);

    component.confirmDeprecate();
    expect(dialogOpen).toHaveBeenCalledWith(
      ConfirmDialogComponent,
      expect.objectContaining({
        data: expect.objectContaining({ confirmText: 'Deprecate' }),
      }),
    );
    expect(deprecateSpy).toHaveBeenCalledWith(1);
  });

  it('surfaces activate failure in banner', () => {
    activateSpy.mockReturnValueOnce(
      throwError(() => ({
        error: {
          message: 'Only DRAFT can activate',
          errorCode: 'RULE_SET_INVALID_STATUS',
        },
      })),
    );
    component.confirmActivate();
    fixture.detectChanges();
    expect(component.actionError()).toBe(
      'Only DRAFT can activate [RULE_SET_INVALID_STATUS]',
    );
  });

  it('opens create rule dialog and reloads listByRuleSet', () => {
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(MOCK_RULES[0]),
    });
    listByRuleSetSpy.mockClear();
    getByIdSpy.mockClear();
    component.openCreateRule();
    expect(getByIdSpy).toHaveBeenCalledWith(1);
    expect(dialogOpen).toHaveBeenCalledWith(
      RuleDialogComponent,
      expect.objectContaining({
        data: { ruleSetId: 1 },
        disableClose: true,
      }),
    );
    expect(listByRuleSetSpy).toHaveBeenCalledWith(1);
  });

  it('opens rule impact dialog for a nested rule row', () => {
    dialogOpen.mockClear();
    const row = component.ruleRows()[0];
    component.openRuleImpact(row);
    expect(dialogOpen).toHaveBeenCalledWith(
      RuleImpactDialogComponent,
      expect.objectContaining({
        width: '560px',
        data: { ruleId: row.id, ruleName: row.name },
      }),
    );
  });

  it('deletes a rule via ConfirmDialog + RuleService.delete', () => {
    listByRuleSetSpy.mockClear();
    getByIdSpy.mockClear();
    component.confirmDeleteRule(component.ruleRows()[0]);
    expect(dialogOpen).toHaveBeenCalledWith(
      ConfirmDialogComponent,
      expect.objectContaining({
        data: expect.objectContaining({ confirmText: 'Delete' }),
      }),
    );
    expect(deleteRuleSpy).toHaveBeenCalledWith(10);
    expect(getByIdSpy).toHaveBeenCalledWith(1);
    expect(listByRuleSetSpy).toHaveBeenCalled();
  });

  it('shows the server counts and a link to the filtered rule library', () => {
    selectedRuleSet.set({ ...MOCK_RULE_SETS[0], rulesInSet: 11, activeRulesInSet: 10, readyRulesInSet: 7 });
    fixture.detectChanges();
    const link = (fixture.nativeElement as HTMLElement).querySelector('a[href="/rule-sets?ruleSetId=1"]');
    expect(link?.textContent).toContain('11 total · 10 active · 7 ready');
  });

  it('returns to the Rule sets tab from the detail page', () => {
    component.goBack();
    expect(navigateSpy).toHaveBeenCalledWith(['/rule-sets'], { queryParams: { tab: 'sets' } });
  });

  it('shows not-found empty state for missing rule set', () => {
    selectedRuleSet.set(null);
    fixture.detectChanges();
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Rule set not found');
  });

  it('shows an unavailable state when the rule-set detail read fails temporarily', () => {
    selectedRuleSet.set(null);
    detailReadUnavailableId.set(Number(component.id()));
    ruleSetError.set('Rule set temporarily unavailable');
    fixture.detectChanges();
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Could not load rule set');
    expect(compiled.textContent).toContain('Rule set temporarily unavailable');
    expect(compiled.textContent).toContain('Back to rule sets');
    expect(compiled.textContent).not.toContain('Rule set not found');
  });

  it('loads set metadata and rules when Angular reuses the detail component for another ID', () => {
    fixture.componentRef.setInput('id', '2');
    fixture.detectChanges();
    expect(getByIdSpy).toHaveBeenLastCalledWith(2);
    expect(listByRuleSetSpy).toHaveBeenLastCalledWith(2);
  });

  it('hides a previous set row and refuses its actions while the current set rules are pending', () => {
    const previous = component.ruleRows()[0];
    const foreignRules = findMockRulesForSet(1);
    fixture.componentRef.setInput('id', '2');
    fixture.detectChanges();
    selectedRuleSet.set({ ...MOCK_RULE_SETS[1], status: 'DRAFT' });
    rules.set(foreignRules);
    rulesLoading.set(true);
    fixture.detectChanges();

    const view = fixture.nativeElement as HTMLElement;
    expect(view.querySelector('.rules-loading mat-spinner')).not.toBeNull();
    expect(view.querySelector('.rules-table tbody')).not.toBeNull();
    expect(view.textContent).not.toContain(previous.name);
    dialogOpen.mockClear();
    component.openEditRule(previous);
    component.openRuleImpact(previous);
    component.confirmDeleteRule(previous);
    expect(dialogOpen).not.toHaveBeenCalled();
  });

});
