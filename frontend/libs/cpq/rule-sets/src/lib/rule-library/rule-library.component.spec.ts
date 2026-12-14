import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { signal } from '@angular/core';
import { provideRouter } from '@angular/router';
import { RuleLibraryComponent } from './rule-library.component';
import { RuleInspectDialogComponent } from '../rule-inspect-dialog/rule-inspect-dialog.component';
import { RuleService } from '@frontend/cpq-pricing-data-access';
import { PaginationMeta, RuleLibraryEntryDto } from '@frontend/shared-models';

const ENTRY: RuleLibraryEntryDto = {
  id: 8,
  name: 'Named Seat Volume Discount',
  status: 'ACTIVE',
  ruleType: 'PRICING',
  ruleSetId: 4,
  ruleSetName: 'Core Pricing Rules',
  rulesInSet: 11,
  activeRulesInSet: 9,
  readyRulesInSet: 8,
  readiness: 'READY',
  readinessReason: 'Stored status is ACTIVE and the rule set is active and in effect.',
  summaryReviewed: true,
  reviewedSummary: 'Quantity tiers.',
  tierEffects: ['Quantity 1000 or more: 18% discount'],
  conditions: ['Quantity'],
};

describe('RuleLibraryComponent', () => {
  let fixture: ComponentFixture<RuleLibraryComponent>;
  let searchLibrary: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;
  const entries = signal<RuleLibraryEntryDto[]>([ENTRY]);
  const loading = signal(false);
  const error = signal<string | null>(null);
  const pagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: 11,
    totalPages: 1,
  });
  const distinct = signal(3);

  beforeEach(async () => {
    searchLibrary = vi.fn();
    dialogOpen = vi.fn();
    entries.set([ENTRY]);
    pagination.set({ page: 0, size: 20, totalElements: 11, totalPages: 1 });
    distinct.set(3);

    await TestBed.configureTestingModule({
      imports: [RuleLibraryComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: RuleService,
          useValue: {
            libraryEntries: entries,
            libraryLoading: loading,
            libraryError: error,
            libraryPagination: pagination,
            libraryDistinctRuleSets: distinct,
            searchLibrary,
          },
        },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(RuleLibraryComponent);
    fixture.detectChanges();
  });

  it('searches the library on init and shows set counts without edit actions', () => {
    expect(searchLibrary).toHaveBeenCalledWith(
      expect.objectContaining({ page: 0, size: 20, q: '', status: '', readiness: '' }),
    );
    const el = fixture.nativeElement as HTMLElement;
    const text = el.textContent ?? '';
    expect(text).toContain('All pricing rules');
    expect(text).toContain('/api/v1/rules/library');
    expect(text).toContain('11 rules across 3 rule sets');
    expect(text).toContain('11 total · 9 active · 8 ready');
    expect(text).toContain('not rules changed by the row');
    expect(text).toContain('Named Seat Volume Discount');
    expect(el.querySelector('button')?.textContent).not.toMatch(/Edit|Delete|Activate|Save/);
    const actionLabels = Array.from(el.querySelectorAll('button')).map((button) =>
      button.textContent ?? '',
    );
    expect(actionLabels.join(' ')).not.toMatch(/Edit|Delete|Activate|Save/);
  });

  it('sends search text, readiness, and rule set id to the library API', () => {
    const el = fixture.nativeElement as HTMLElement;
    const search = el.querySelector(
      'input[aria-label="Search pricing rules"]',
    ) as HTMLInputElement;
    search.value = 'seat';
    search.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    expect(searchLibrary).toHaveBeenLastCalledWith(
      expect.objectContaining({ q: 'seat', page: 0 }),
    );

    fixture.componentInstance.onReadiness('NOT_READY');
    fixture.componentInstance.onRuleSetId({
      target: { value: '4' },
    } as unknown as Event);

    expect(searchLibrary).toHaveBeenLastCalledWith(
      expect.objectContaining({
        q: 'seat',
        readiness: 'NOT_READY',
        ruleSetId: 4,
        page: 0,
      }),
    );
  });

  it('combines owner, applicability and effective date filters then clears them', () => {
    const el = fixture.nativeElement as HTMLElement;
    for (const [name, value] of [['Owner', 'Pricing'], ['Applicability', 'SEAT'], ['Effective on', '2026-06-01']]) {
      const field = el.querySelector<HTMLInputElement>('input[aria-label="' + name + '"]');
      if (!field) throw new Error('Missing filter: ' + name);
      field.value = value;
      field.dispatchEvent(new Event('input'));
    }
    expect(searchLibrary).toHaveBeenLastCalledWith(expect.objectContaining({
      owner: 'Pricing', applicability: 'SEAT', effectiveDate: '2026-06-01', page: 0,
    }));
    fixture.componentInstance.clearFilters();
    expect(fixture.componentInstance.hasActiveFilters()).toBe(false);
    expect(searchLibrary).toHaveBeenLastCalledWith(expect.objectContaining({
      owner: '', applicability: '', effectiveDate: '', page: 0,
    }));
  });

  it('opens a read-only inspect dialog for the clicked rule', () => {
    fixture.componentInstance.onRowClick(fixture.componentInstance.tableRows()[0]);
    expect(dialogOpen).toHaveBeenCalledWith(
      RuleInspectDialogComponent,
      expect.objectContaining({
        data: { entry: ENTRY },
      }),
    );
  });
});
