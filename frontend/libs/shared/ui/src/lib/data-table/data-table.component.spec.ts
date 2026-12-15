import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { BreakpointObserver, BreakpointState } from '@angular/cdk/layout';
import { By } from '@angular/platform-browser';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { BehaviorSubject } from 'rxjs';
import {
  DataTableCellDefDirective,
  DataTableComponent,
  TableColumn,
  TableRowAction,
  RowActionEvent,
} from './data-table.component';
import { PaginationMeta } from '@frontend/shared-models';

@Component({
  standalone: true,
  imports: [DataTableComponent, DataTableCellDefDirective],
  template: `
    <app-data-table [columns]="columns" [data]="rows">
      <ng-template appDataTableCell="name" let-row let-value="value">
        <span class="custom-name-cell" [attr.data-id]="row.id">Custom: {{ value }}</span>
      </ng-template>
    </app-data-table>
  `,
})
class CustomCellHostComponent {
  columns: TableColumn[] = [
    { key: 'id', header: 'ID', type: 'number' },
    { key: 'name', header: 'Name', type: 'text' },
  ];
  rows = [
    { id: 1, name: 'Alpha' },
    { id: 2, name: 'Beta' },
  ];
}

describe('DataTableComponent', () => {
  let component: ComponentFixture<DataTableComponent>;

  const mockColumns: TableColumn[] = [
    { key: 'id', header: 'ID', type: 'number' },
    { key: 'name', header: 'Name', type: 'text' },
    { key: 'amount', header: 'Amount', type: 'currency' },
    { key: 'date', header: 'Date', type: 'date' },
  ];

  const mockData = [
    { id: 1, name: 'Item 1', amount: 100, date: new Date('2024-01-01') },
    { id: 2, name: 'Item 2', amount: 200, date: new Date('2024-01-02') },
  ];

  const mockPagination: PaginationMeta = {
    page: 0,
    size: 10,
    totalElements: 2,
    totalPages: 1,
  };

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DataTableComponent, NoopAnimationsModule],
    }).compileComponents();

    component = TestBed.createComponent(DataTableComponent);
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  // UI-CRM-SLDS Phase 2: CRM list pages (contacts/accounts/leads/deals) assert this testid via
  // Playwright to confirm they render the shared table rather than a raw mat-table.
  it('renders a humanised status badge for badge columns with a badgeType (leads regression after UI-CRM-SLDS)', () => {
    component.componentRef.setInput('columns', [
      { key: 'title', header: 'Title' },
      { key: 'status', header: 'Status', type: 'badge', badgeType: 'lead' },
    ]);
    component.componentRef.setInput('data', [{ id: 1, title: 'Warm lead', status: 'NEW' }]);
    component.detectChanges();

    const cell: HTMLElement = component.nativeElement.querySelectorAll('td.mat-mdc-cell')[1];
    expect(cell.querySelector('app-status-badge')).not.toBeNull();
    expect(cell.textContent?.trim()).toBe('New');
  });

  it('names each row-actions trigger from the row when given a label function (lead list a11y regression)', () => {
    component.componentRef.setInput('columns', [{ key: 'title', header: 'Title' }]);
    component.componentRef.setInput('data', [{ id: 1, title: 'Alpha' }, { id: 2, title: 'Beta' }]);
    component.componentRef.setInput('rowActions', [{ action: 'edit', label: 'Edit' }]);
    component.componentRef.setInput('rowActionsAriaLabel', (row: unknown) => `Actions for ${(row as { title: string }).title}`);
    component.detectChanges();

    const labels = Array.from(component.nativeElement.querySelectorAll('td.actions-cell button'))
      .map((b) => (b as HTMLElement).getAttribute('aria-label'));
    expect(labels).toEqual(['Actions for Alpha', 'Actions for Beta']);
  });

  it('keeps raw text for badge columns without a badgeType', () => {
    component.componentRef.setInput('columns', [{ key: 'status', header: 'Status', type: 'badge' }]);
    component.componentRef.setInput('data', [{ id: 1, status: 'DRAFT' }]);
    component.detectChanges();

    const cell: HTMLElement = component.nativeElement.querySelector('td.mat-mdc-cell');
    expect(cell.querySelector('app-status-badge')).toBeNull();
    expect(cell.textContent?.trim()).toBe('DRAFT');
  });

  it('exposes a stable data-testid for browser UAT', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    expect(component.nativeElement.querySelector('[data-testid="data-table"]')).toBeTruthy();
  });

  it('should display table with correct columns', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    const headers = component.nativeElement.querySelectorAll('th');
    expect(headers.length).toBe(mockColumns.length);
    expect(headers[0].textContent?.trim()).toContain('ID');
    expect(headers[1].textContent?.trim()).toContain('Name');
  });

  it('should display loading spinner when loading is true', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', []);
    component.componentRef.setInput('loading', true);
    component.detectChanges();

    const spinner = component.nativeElement.querySelector('mat-spinner');
    expect(spinner).toBeTruthy();
  });

  it('should announce loading overlay as a polite live region', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', []);
    component.componentRef.setInput('loading', true);
    component.detectChanges();

    const overlay = component.nativeElement.querySelector('.loading-overlay') as HTMLElement;
    expect(overlay.getAttribute('role')).toBe('status');
    expect(overlay.getAttribute('aria-live')).toBe('polite');
  });

  it('should display empty state when data is empty and not loading', async () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', []);
    component.componentRef.setInput('loading', false);
    component.detectChanges();
    await component.whenStable();

    const emptyState = component.nativeElement.querySelector('.empty-state');
    expect(emptyState).toBeTruthy();
    expect(emptyState.textContent).toContain('No data available');
  });

  it('should emit pageChange event when page is changed', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('pagination', mockPagination);
    component.detectChanges();

    const pageEvent = vi.fn();
    component.componentInstance.pageChange.subscribe(pageEvent);

    const nextPage = { pageIndex: 1, pageSize: 10, length: 25 };
    const paginator = component.debugElement.query(By.css('mat-paginator'));
    paginator.triggerEventHandler('page', nextPage);
    expect(pageEvent).toHaveBeenCalledWith(nextPage);
  });

  it('should emit sortChange event when column is sorted', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    const sortEvent = vi.fn();
    component.componentInstance.sortChange.subscribe(sortEvent);

    component.componentInstance.onSortChange({ active: 'name', direction: 'asc' });
    expect(sortEvent).toHaveBeenCalledWith({ active: 'name', direction: 'asc' });
  });

  it('should emit rowClick event when row is clicked', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    const clickedRow = vi.fn();
    component.componentInstance.rowClick.subscribe(clickedRow);

    component.componentInstance.onRowClick(mockData[0]);
    expect(clickedRow).toHaveBeenCalledWith(mockData[0]);
  });

  it('should set tabindex="0" on clickable rows', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('clickable', true);
    component.detectChanges();

    const rows = component.nativeElement.querySelectorAll('tr.table-row');
    expect(rows.length).toBeGreaterThan(0);
    rows.forEach((row: HTMLElement) => {
      expect(row.getAttribute('tabindex')).toBe('0');
    });
  });

  it('should emit rowClick on Enter and Space keydown', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    const clicks: unknown[] = [];
    component.componentInstance.rowClick.subscribe((row) => clicks.push(row));

    component.componentInstance.onRowKeydown(
      new KeyboardEvent('keydown', { key: 'Enter' }),
      mockData[0],
    );
    component.componentInstance.onRowKeydown(
      new KeyboardEvent('keydown', { key: ' ' }),
      mockData[1],
    );

    expect(clicks).toEqual([mockData[0], mockData[1]]);
  });

  it('should not emit rowClick on other keys', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    let clicked = false;
    component.componentInstance.rowClick.subscribe(() => {
      clicked = true;
    });

    component.componentInstance.onRowKeydown(
      new KeyboardEvent('keydown', { key: 'Tab' }),
      mockData[0],
    );
    expect(clicked).toBe(false);
  });

  it('should display paginator when pagination data is provided', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('pagination', mockPagination);
    component.detectChanges();

    const paginator = component.nativeElement.querySelector('mat-paginator');
    expect(paginator).toBeTruthy();
  });

  it('should not display paginator when pagination data is null', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('pagination', null);
    component.detectChanges();

    const paginator = component.nativeElement.querySelector('mat-paginator');
    expect(paginator).toBeFalsy();
  });

  it('leaves the table and its scroll area unnamed by default', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.detectChanges();

    const wrapper = component.nativeElement.querySelector('.table-wrapper') as HTMLElement;
    expect(component.nativeElement.querySelector('table').hasAttribute('aria-label')).toBe(false);
    expect(wrapper.hasAttribute('role')).toBe(false);
    expect(wrapper.hasAttribute('tabindex')).toBe(false);
  });

  it('names the table and makes its scroll area a focusable region when asked', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('tableLabel', 'Assets');
    component.componentRef.setInput('scrollRegionLabel', 'Asset columns');
    component.detectChanges();

    const table = component.nativeElement.querySelector('table[aria-label="Assets"]') as HTMLElement;
    expect(table).toBeTruthy();
    expect(table.closest('[role="region"][aria-label="Asset columns"][tabindex="0"]')).toBeTruthy();
  });

  it('should omit actions column when rowActions is empty', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('rowActions', []);
    component.detectChanges();

    expect(component.componentInstance.displayedColumns()).toEqual(
      mockColumns.map((c) => c.key),
    );
    expect(component.nativeElement.querySelector('[aria-label="Row actions"]')).toBeNull();
  });

  it('should append actions column and use custom aria-label', () => {
    const actions: TableRowAction[] = [
      { action: 'edit', label: 'Edit', icon: 'edit' },
      { action: 'delete', label: 'Delete', icon: 'delete', danger: true },
    ];
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('rowActions', actions);
    component.componentRef.setInput('rowActionsAriaLabel', 'Account actions');
    component.detectChanges();

    expect(component.componentInstance.displayedColumns()).toEqual([
      ...mockColumns.map((c) => c.key),
      '__actions',
    ]);
    const triggers = component.nativeElement.querySelectorAll(
      'button[aria-label="Account actions"]',
    );
    expect(triggers.length).toBe(mockData.length);
  });

  it('should emit rowAction when emitRowAction is called', () => {
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('rowActions', [
      { action: 'edit', label: 'Edit' },
    ] satisfies TableRowAction[]);
    component.detectChanges();

    const events: RowActionEvent[] = [];
    component.componentInstance.rowAction.subscribe((e) => events.push(e));

    component.componentInstance.emitRowAction('edit', mockData[0]);
    expect(events).toEqual([{ action: 'edit', row: mockData[0] }]);
  });

  it('should filter row actions via visible predicates', () => {
    const actions: TableRowAction[] = [
      { action: 'edit', label: 'Edit' },
      {
        action: 'delete',
        label: 'Delete',
        visible: (row) => (row as (typeof mockData)[0]).id === 1,
      },
    ];
    component.componentRef.setInput('columns', mockColumns);
    component.componentRef.setInput('data', mockData);
    component.componentRef.setInput('rowActions', actions);
    component.detectChanges();

    expect(component.componentInstance.visibleRowActions(mockData[0]).map((a) => a.action)).toEqual([
      'edit',
      'delete',
    ]);
    expect(component.componentInstance.visibleRowActions(mockData[1]).map((a) => a.action)).toEqual([
      'edit',
    ]);
  });

  describe('clickable row accessible name and description (DRG-759, WCAG 4.1.2)', () => {
    const columns: TableColumn[] = [
      { key: 'name', header: 'Account Name' },
      { key: 'industry', header: 'Industry' },
    ];
    const rows = [
      { id: 1, name: 'Acme', industry: 'Retail' },
      { id: 2, name: 'Globex', industry: 'Energy' },
    ];

    function render(inputs: Record<string, unknown> = {}, fixture = component): HTMLElement {
      for (const [name, value] of Object.entries({ columns, data: rows, ...inputs })) {
        fixture.componentRef.setInput(name, value);
      }
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    }

    const dataRows = (host: HTMLElement) => Array.from(host.querySelectorAll<HTMLElement>('tr.table-row'));
    const rowNames = (host: HTMLElement) => dataRows(host).map((row) => row.getAttribute('aria-label'));

    it('names each clickable row after its first column and says it can be opened', () => {
      const host = render();

      expect(rowNames(host)).toEqual(['Open Acme', 'Open Globex']);
      for (const row of dataRows(host)) {
        const hint = host.querySelector(`[id="${row.getAttribute('aria-describedby')}"]`);
        expect(hint?.textContent?.trim()).toBe('Press Enter to open the record');
        // Referenced text still describes the row; `hidden` keeps it out of the visible table text.
        expect(hint?.hasAttribute('hidden')).toBe(true);
        // Table semantics are kept: the row is not turned into a button or link.
        expect(row.getAttribute('role')).toBe('row');
      }
    });

    it('does not announce a non-clickable table as actionable', () => {
      const host = render({ clickable: false });

      expect(dataRows(host).length).toBe(rows.length);
      for (const row of dataRows(host)) {
        expect(row.hasAttribute('aria-label')).toBe(false);
        expect(row.hasAttribute('aria-describedby')).toBe(false);
        expect(row.hasAttribute('tabindex')).toBe(false);
      }
      expect(host.textContent).not.toContain('open the record');
    });

    it('drops the name and description when clickable is switched off', () => {
      const host = render();
      render({ clickable: false });

      expect(rowNames(host)).toEqual([null, null]);
      expect(host.querySelector('tr[aria-describedby]')).toBeNull();
    });

    it('leaves the header row, empty-state row and in-cell controls with their own names', () => {
      const host = render({
        selectable: true,
        rowActions: [{ action: 'edit', label: 'Edit' }],
        rowActionsAriaLabel: 'Account actions',
      });

      expect(rowNames(host)).toEqual(['Open Acme', 'Open Globex']);
      const header = host.querySelector('tr.mat-mdc-header-row') as HTMLElement;
      expect(header.hasAttribute('aria-label')).toBe(false);
      expect(header.hasAttribute('aria-describedby')).toBe(false);
      expect(host.querySelector('th.select-cell input')?.getAttribute('aria-label')).toBe('Select all rows');
      expect(host.querySelector('td.actions-cell button')?.getAttribute('aria-label')).toBe('Account actions');

      render({ data: [] });
      expect(host.querySelector('.empty-state')).not.toBeNull();
      expect(host.querySelector('tbody [aria-label], tbody [aria-describedby]')).toBeNull();
    });

    it.each([null, undefined, '', '   ', '—', { nested: true }])(
      'falls back to a generic name when the first column holds %j',
      (value) => {
        const host = render({ data: [{ id: 1, name: value, industry: 'Retail' }] });

        expect(rowNames(host)).toEqual(['Open record']);
      },
    );

    it('uses a numeric first column, including zero', () => {
      const host = render({ columns: [{ key: 'id', header: 'ID', type: 'number' }], data: [{ id: 0 }] });

      expect(rowNames(host)).toEqual(['Open 0']);
    });

    it.each(['date', 'currency', 'badge'] as const)(
      'does not name a row from the raw value of a formatted %s column',
      (type) => {
        const host = render({ columns: [{ key: 'name', header: 'Name', type }], data: [{ id: 1, name: 1 }] });

        expect(rowNames(host)).toEqual(['Open record']);
      },
    );

    it('does not name a row from a value a custom cell template replaces', async () => {
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [CustomCellHostComponent, NoopAnimationsModule],
      }).compileComponents();

      const host = TestBed.createComponent(CustomCellHostComponent);
      host.componentInstance.columns = [{ key: 'name', header: 'Name' }];
      host.detectChanges();

      expect(rowNames(host.nativeElement)).toEqual(['Open record', 'Open record']);
    });

    it('names the row from the first column still displayed on a narrow viewport', async () => {
      const narrow: BreakpointState = { matches: true, breakpoints: { '(max-width: 639.98px)': true } };
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [DataTableComponent, NoopAnimationsModule],
        providers: [
          { provide: BreakpointObserver, useValue: { observe: () => new BehaviorSubject(narrow) } },
        ],
      }).compileComponents();

      const host = render(
        { columns: [{ key: 'name', header: 'Name', hideBelow: 'sm' }, columns[1]] },
        TestBed.createComponent(DataTableComponent),
      );

      expect(rowNames(host)).toEqual(['Open Retail', 'Open Energy']);
    });

    it('gives each table its own description id', () => {
      const first = render();
      const second = render({}, TestBed.createComponent(DataTableComponent));

      const idOf = (host: HTMLElement) => dataRows(host)[0].getAttribute('aria-describedby');
      expect(idOf(first)).not.toBeNull();
      expect(idOf(second)).not.toBe(idOf(first));
    });

    it('opens the record once on click and Enter from the named row', () => {
      const host = render();
      const opened: unknown[] = [];
      component.componentInstance.rowClick.subscribe((row) => opened.push(row));

      dataRows(host)[0].click();
      dataRows(host)[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));

      expect(opened).toEqual([rows[0], rows[1]]);
    });
  });

  describe('SLDS 2 list-view look', () => {
    const columns: TableColumn[] = [
      { key: 'name', header: 'Account Name' },
      { key: 'industry', header: 'Industry' },
    ];
    const rows = [
      { id: 1, name: 'Acme', industry: 'Retail' },
      { id: 2, name: 'Globex', industry: 'Energy' },
    ];

    function render(inputs: Record<string, unknown> = {}): HTMLElement {
      for (const [name, value] of Object.entries({ columns, data: rows, ...inputs })) {
        component.componentRef.setInput(name, value);
      }
      component.detectChanges();
      return component.nativeElement as HTMLElement;
    }

    const primaryCells = (host: HTMLElement) =>
      Array.from(host.querySelectorAll<HTMLElement>('td.data-table-cell--primary')).map((td) => td.textContent?.trim());

    it('marks the first data column of clickable rows as the record link column', () => {
      expect(primaryCells(render())).toEqual(['Acme', 'Globex']);
    });

    it('skips the selection column when picking the link column', () => {
      expect(primaryCells(render({ selectable: true }))).toEqual(['Acme', 'Globex']);
    });

    it('does not style cells as links when rows are not clickable', () => {
      expect(primaryCells(render({ clickable: false }))).toEqual([]);
    });

    it('renders the compact paginator inside the same card as the table', () => {
      const host = render({ pagination: { page: 0, size: 10, totalElements: 2, totalPages: 1 } });

      const card = host.querySelector('[data-testid="data-table"]') as HTMLElement;
      expect(card.classList).toContain('data-table-card');
      expect(card.querySelector('mat-paginator.data-table-paginator')).not.toBeNull();
    });
  });

  describe('CDK enhancements (additive)', () => {
    it('renders custom cell templates registered via [appDataTableCell]', async () => {
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [CustomCellHostComponent, NoopAnimationsModule],
      }).compileComponents();

      const hostFixture = TestBed.createComponent(CustomCellHostComponent);
      hostFixture.detectChanges();

      const customCells = Array.from(
        hostFixture.nativeElement.querySelectorAll('.custom-name-cell'),
      ) as HTMLElement[];
      expect(customCells.map((el) => el.textContent?.trim())).toEqual([
        'Custom: Alpha',
        'Custom: Beta',
      ]);
      expect(customCells[0].getAttribute('data-id')).toBe('1');
    });

    it('supports opt-in row selection with master toggle, indeterminate state, and reset on data change', () => {
      component.componentRef.setInput('columns', mockColumns);
      component.componentRef.setInput('data', mockData);
      component.componentRef.setInput('selectable', true);
      component.detectChanges();

      expect(component.componentInstance.displayedColumns()[0]).toBe('__select');

      const emitted: unknown[][] = [];
      component.componentInstance.selectionChange.subscribe((rows) => emitted.push(rows));

      // Select single row -> indeterminate master checkbox
      component.componentInstance.toggleRow(mockData[0]);
      component.detectChanges();
      expect(component.componentInstance.isRowSelected(mockData[0])).toBe(true);
      expect(component.componentInstance.isSomeSelected()).toBe(true);
      expect(component.componentInstance.isAllSelected()).toBe(false);
      expect(emitted[emitted.length - 1]).toEqual([mockData[0]]);

      // Toggle master -> selects all rows
      component.componentInstance.toggleAllRows();
      component.detectChanges();
      expect(component.componentInstance.isAllSelected()).toBe(true);
      expect(component.componentInstance.isSomeSelected()).toBe(false);
      expect(emitted[emitted.length - 1]).toEqual(mockData);

      // Toggle master again -> clears selection
      component.componentInstance.toggleAllRows();
      component.detectChanges();
      expect(component.componentInstance.isAllSelected()).toBe(false);
      expect(emitted[emitted.length - 1]).toEqual([]);

      // Select one, then replace data -> clears selection and emits []
      component.componentInstance.toggleRow(mockData[1]);
      component.detectChanges();
      expect(component.componentInstance.selection.selected).toEqual([mockData[1]]);

      component.componentRef.setInput('data', [
        { id: 3, name: 'Item 3', amount: 300, date: new Date('2024-01-03') },
      ]);
      component.detectChanges();
      expect(component.componentInstance.selection.isEmpty()).toBe(true);
      expect(emitted[emitted.length - 1]).toEqual([]);
    });

    it('uses selectionKey when matching rows for selection', () => {
      const keyedRows = [
        { code: 'A1', name: 'First' },
        { code: 'B2', name: 'Second' },
      ];
      component.componentRef.setInput('columns', [
        { key: 'code', header: 'Code' },
        { key: 'name', header: 'Name' },
      ]);
      component.componentRef.setInput('data', keyedRows);
      component.componentRef.setInput('selectable', true);
      component.componentRef.setInput('selectionKey', 'code');
      component.detectChanges();

      component.componentInstance.toggleRow(keyedRows[0]);
      expect(component.componentInstance.isRowSelected({ code: 'A1', name: 'First' })).toBe(true);
      expect(component.componentInstance.isRowSelected({ code: 'B2', name: 'Second' })).toBe(false);
    });

    it('hides columns with hideBelow when BreakpointObserver reports a narrow viewport', async () => {
      const breakpointSubject = new BehaviorSubject<BreakpointState>({
        matches: false,
        breakpoints: {
          '(max-width: 639.98px)': false,
          '(max-width: 959.98px)': false,
          '(max-width: 1279.98px)': false,
        },
      });

      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [DataTableComponent, NoopAnimationsModule],
        providers: [
          {
            provide: BreakpointObserver,
            useValue: {
              observe: vi.fn().mockReturnValue(breakpointSubject.asObservable()),
            },
          },
        ],
      }).compileComponents();

      const responsiveFixture = TestBed.createComponent(DataTableComponent);
      const responsiveColumns: TableColumn[] = [
        { key: 'name', header: 'Name' },
        { key: 'amount', header: 'Amount', hideBelow: 'sm' },
        { key: 'date', header: 'Date', hideBelow: 'md' },
        { key: 'owner', header: 'Owner', hideBelow: 'lg' },
      ];
      responsiveFixture.componentRef.setInput('columns', responsiveColumns);
      responsiveFixture.componentRef.setInput('data', [
        { id: 1, name: 'Acme', amount: 100, date: '2026-01-01', owner: 'Alice' },
      ]);
      responsiveFixture.detectChanges();

      expect(responsiveFixture.componentInstance.displayedColumns()).toEqual([
        'name',
        'amount',
        'date',
        'owner',
      ]);

      // Medium tablet viewport (< 960px, also < 1280px)
      breakpointSubject.next({
        matches: true,
        breakpoints: {
          '(max-width: 639.98px)': false,
          '(max-width: 959.98px)': true,
          '(max-width: 1279.98px)': true,
        },
      });
      responsiveFixture.detectChanges();

      expect(responsiveFixture.componentInstance.displayedColumns()).toEqual(['name', 'amount']);

      // Mobile viewport (< 640px)
      breakpointSubject.next({
        matches: true,
        breakpoints: {
          '(max-width: 639.98px)': true,
          '(max-width: 959.98px)': true,
          '(max-width: 1279.98px)': true,
        },
      });
      responsiveFixture.detectChanges();

      expect(responsiveFixture.componentInstance.displayedColumns()).toEqual(['name']);
    });
  });
});
