import {
  Component,
  ChangeDetectionStrategy,
  Directive,
  TemplateRef,
  input,
  output,
  computed,
  contentChildren,
  effect,
  inject,
  signal,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { BreakpointObserver } from '@angular/cdk/layout';
import { SelectionModel } from '@angular/cdk/collections';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatTableModule } from '@angular/material/table';
import { MatSortModule, Sort } from '@angular/material/sort';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { PaginationMeta } from '@frontend/shared-models';
import { StatusBadgeComponent, StatusType } from '../status-badge/status-badge.component';

// The SLDS list-view card that hosts a data table; re-exported here so `@frontend/shared-ui` exposes it.
export * from './list-view.component';

export type TableColumnBreakpoint = 'sm' | 'md' | 'lg';

export interface TableColumn {
  key: string;
  header: string;
  type?: 'text' | 'number' | 'date' | 'currency' | 'badge';
  /** For `type: 'badge'`: render the shared status badge for this status family. Omit to keep raw text. */
  badgeType?: StatusType;
  sortable?: boolean;
  /** Hides this column when the viewport is narrower than the named breakpoint. */
  hideBelow?: TableColumnBreakpoint;
}

export interface SortChangeEvent {
  active: string;
  direction: 'asc' | 'desc' | '';
}

export interface RowActionEvent<T = unknown> {
  action: string;
  row: T;
}

/** Menu item for the optional trailing actions column (UI-CRM-SLDS Phase 2). */
export interface TableRowAction {
  action: string;
  label: string;
  icon?: string;
  /** When true, menu item uses warn styling. */
  danger?: boolean;
  /** When set, item is shown only if this returns true for the row. */
  visible?: (row: unknown) => boolean;
}

const SELECT_COLUMN_KEY = '__select';
const ACTIONS_COLUMN_KEY = '__actions';

let nextRowHintId = 0;

const BREAKPOINT_QUERIES: Record<TableColumnBreakpoint, string> = {
  sm: '(max-width: 639.98px)',
  md: '(max-width: 959.98px)',
  lg: '(max-width: 1279.98px)',
};

/**
 * Custom cell template directive for `DataTableComponent`.
 *
 * @example
 * <app-data-table [columns]="columns" [data]="rows">
 *   <ng-template appDataTableCell="status" let-row let-value="value">
 *     <app-status-badge [status]="value" />
 *   </ng-template>
 * </app-data-table>
 */
@Directive({
  selector: 'ng-template[appDataTableCell]',
  standalone: true,
})
export class DataTableCellDefDirective {
  readonly appDataTableCell = input.required<string>();
  readonly templateRef = inject<TemplateRef<unknown>>(TemplateRef);
}

/**
 * Generic reusable data table component wrapping Angular Material table.
 *
 * Optional `rowActions` appends a menu column and emits `rowAction`; optional
 * `selectable` prepends a selection checkbox column backed by CDK `SelectionModel`;
 * optional `ng-template[appDataTableCell]` overrides rendering for a column key;
 * optional `column.hideBelow` hides columns on narrower viewports — all strictly
 * additive so existing CPQ/CRM callers behave as before.
 *
 * Clickable rows are named "Open <first displayed column>" and described as openable
 * (WCAG 4.1.2); put the record's identifying text in the first column.
 */
@Component({
  selector: 'app-data-table',
  standalone: true,
  imports: [
    CommonModule,
    StatusBadgeComponent,
    MatTableModule,
    MatSortModule,
    MatPaginatorModule,
    MatProgressSpinnerModule,
    MatButtonModule,
    MatIconModule,
    MatMenuModule,
    MatCheckboxModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="data-table-container data-table-card" data-testid="data-table">
      @if (loading()) {
        <div class="loading-overlay" role="status" aria-live="polite" aria-label="Loading">
          <mat-spinner diameter="50"></mat-spinner>
        </div>
      }

      <div
        class="table-wrapper"
        [attr.role]="scrollRegionLabel() ? 'region' : null"
        [attr.aria-label]="scrollRegionLabel() || null"
        [attr.tabindex]="scrollRegionLabel() ? 0 : null"
      >
        <table
          mat-table
          [dataSource]="data()"
          [trackBy]="trackById"
          [attr.aria-label]="tableLabel() || null"
          matSort
          (matSortChange)="onSortChange($event)"
        >
          @if (selectable()) {
            <ng-container [matColumnDef]="selectColumnKey">
              <th mat-header-cell *matHeaderCellDef class="select-cell">
                <mat-checkbox
                  [checked]="isAllSelected()"
                  [indeterminate]="isSomeSelected()"
                  [disabled]="data().length === 0"
                  aria-label="Select all rows"
                  (change)="toggleAllRows()"
                />
              </th>
              <td
                mat-cell
                *matCellDef="let row; let i = index"
                class="select-cell"
                (click)="$event.stopPropagation()"
                (keydown)="$event.stopPropagation()"
              >
                <mat-checkbox
                  [checked]="isRowSelected(row)"
                  [attr.aria-label]="'Select row ' + (i + 1)"
                  (change)="toggleRow(row)"
                />
              </td>
            </ng-container>
          }

          @for (column of columns(); track column.key) {
            <ng-container [matColumnDef]="column.key">
              <th
                mat-header-cell
                *matHeaderCellDef
                [mat-sort-header]="column.sortable !== false ? column.key : ''"
                [disabled]="column.sortable === false"
              >
                {{ column.header }}
              </th>
              <td
                mat-cell
                *matCellDef="let row"
                [class.data-table-cell--primary]="clickable() && column.key === primaryColumnKey()"
              >
                @if (cellTemplateMap().get(column.key); as customTemplate) {
                  <ng-container
                    *ngTemplateOutlet="
                      customTemplate;
                      context: { $implicit: row, row: row, value: row[column.key], column: column }
                    "
                  />
                } @else {
                  @switch (column.type) {
                    @case ('number') {
                      {{ row[column.key] | number }}
                    }
                    @case ('date') {
                      {{ row[column.key] | date: 'short' }}
                    }
                    @case ('currency') {
                      {{ row[column.key] | currency }}
                    }
                    @case ('badge') {
                      @if (column.badgeType && row[column.key] !== null && row[column.key] !== undefined) {
                        <app-status-badge [status]="row[column.key]" [type]="column.badgeType" />
                      } @else {
                        {{ row[column.key] }}
                      }
                    }
                    @default {
                      {{ row[column.key] }}
                    }
                  }
                }
              </td>
            </ng-container>
          }

          @if (hasRowActions()) {
            <ng-container [matColumnDef]="actionsColumnKey">
              <th mat-header-cell *matHeaderCellDef></th>
              <td mat-cell *matCellDef="let row" class="actions-cell" (click)="$event.stopPropagation()" (keydown)="$event.stopPropagation()">
                @if (visibleRowActions(row); as actions) {
                  @if (actions.length > 0) {
                    <button
                      mat-icon-button
                      type="button"
                      [matMenuTriggerFor]="rowMenu"
                      [disabled]="rowActionsDisabled()"
                      [attr.aria-label]="rowActionsLabel(row)"
                    >
                      <mat-icon>more_vert</mat-icon>
                    </button>
                    <mat-menu #rowMenu="matMenu">
                      @for (action of actions; track action.action) {
                        <button
                          mat-menu-item
                          type="button"
                          [class.danger-action]="action.danger"
                          [disabled]="rowActionsDisabled()"
                          (click)="emitRowAction(action.action, row)"
                        >
                          @if (action.icon) {
                            <mat-icon>{{ action.icon }}</mat-icon>
                          }
                          <span>{{ action.label }}</span>
                        </button>
                      }
                    </mat-menu>
                  }
                }
              </td>
            </ng-container>
          }

          <tr mat-header-row *matHeaderRowDef="displayedColumns()"></tr>
          <tr
            mat-row
            *matRowDef="let row; columns: displayedColumns();"
            class="table-row"
            [class.clickable]="clickable()"
            [attr.tabindex]="clickable() ? 0 : null"
            [attr.aria-label]="clickable() ? rowName(row) : null"
            [attr.aria-describedby]="clickable() ? rowHintId : null"
            (click)="onRowClick(row)"
            (keydown)="onRowKeydown($event, row)"
          ></tr>

          <tr *matNoDataRow class="mat-row">
            <td [attr.colspan]="displayedColumns().length" class="empty-state-cell">
              @if (!loading()) {
                <div class="empty-state">
                  <p class="empty-state-text">No data available</p>
                </div>
              }
            </td>
          </tr>
        </table>
      </div>

      @if (clickable()) {
        <span [id]="rowHintId" hidden>Press Enter to open the record</span>
      }

      @if (pagination() && data().length > 0) {
        <mat-paginator
          class="data-table-paginator"
          [length]="pagination()!.totalElements"
          [pageSize]="pagination()!.size"
          [pageIndex]="pagination()!.page"
          [pageSizeOptions]="pageSizeOptions()"
          (page)="onPageChange($event)"
          showFirstLastButtons
        >
        </mat-paginator>
      }
    </div>
  `,
  styles: [`
    /*
     * SLDS 2 list-view table: a white card (radius lg, card shadow, 1px line border) holding a
     * compact table (32px header on the neutral container fill, ~36px rows, 1px row lines),
     * the record-link column in brand color, and a compact right-aligned paginator.
     * Inside an <app-list-view> card the table drops its own card chrome (see :host-context).
     */
    :host {
      display: block;
    }

    .data-table-container {
      position: relative;
      width: 100%;
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      overflow: hidden;
      font-family: var(--crm-font-family, inherit);
    }

    :host-context(.list-view) .data-table-container {
      border: 0;
      border-top: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: 0;
      box-shadow: none;
    }

    .loading-overlay {
      position: absolute;
      inset: 0;
      background: color-mix(in srgb, var(--crm-color-surface, #fff) 80%, transparent);
      display: flex;
      align-items: center;
      justify-content: center;
      z-index: 10;
    }

    .table-wrapper {
      overflow-x: auto;
      max-width: 100%;
    }

    .table-wrapper[role='region']:focus-visible {
      outline: 1px solid var(--crm-focus-ring, #066afe);
      outline-offset: -3px;
      box-shadow: inset var(--crm-focus-ring-shadow, 0 0 0 3px rgba(6, 106, 254, 0.4));
    }

    table {
      width: 100%;
      --mat-table-background-color: var(--crm-color-surface, #fff);
      --mat-table-header-container-height: 32px;
      --mat-table-header-headline-color: var(--crm-color-muted, #5c5c5c);
      --mat-table-header-headline-size: var(--crm-font-size-xs, 12px);
      --mat-table-header-headline-weight: var(--crm-font-weight-semibold, 600);
      --mat-table-header-headline-tracking: 0;
      --mat-table-row-item-container-height: 36px;
      --mat-table-row-item-label-text-color: var(--crm-color-ink, #181818);
      --mat-table-row-item-label-text-size: var(--crm-font-size-sm, 13px);
      --mat-table-row-item-label-text-tracking: 0;
      --mat-table-row-item-outline-color: var(--crm-color-line, #e5e5e5);
      --mat-table-row-item-outline-width: 1px;
    }

    th.mat-mdc-header-cell {
      background: var(--crm-color-neutral-container, #f3f3f3);
      white-space: nowrap;
    }

    th.mat-mdc-header-cell + th.mat-mdc-header-cell {
      box-shadow: inset 1px 0 0 var(--crm-color-line, #e5e5e5);
    }

    th.mat-mdc-header-cell,
    td.mat-mdc-cell {
      padding-left: var(--crm-space-sm, 8px);
      padding-right: var(--crm-space-sm, 8px);
    }

    th.mat-mdc-header-cell:first-of-type,
    td.mat-mdc-cell:first-of-type {
      padding-left: var(--crm-space-lg, 16px);
    }

    th.mat-mdc-header-cell:last-of-type,
    td.mat-mdc-cell:last-of-type {
      padding-right: var(--crm-space-lg, 16px);
    }

    .table-row {
      transition: background-color 0.15s ease;
    }

    .table-row:hover {
      background-color: var(--crm-color-neutral-container, #f3f3f3);
    }

    .table-row.clickable {
      cursor: pointer;
    }

    td.data-table-cell--primary {
      color: var(--crm-color-brand, #066afe);
    }

    .table-row.clickable:hover td.data-table-cell--primary {
      color: var(--crm-color-brand-strong, #0250d9);
      text-decoration: underline;
    }

    .table-row.clickable:focus-visible {
      outline: 1px solid var(--crm-focus-ring, #066afe);
      outline-offset: -3px;
      box-shadow: inset var(--crm-focus-ring-shadow, 0 0 0 3px rgba(6, 106, 254, 0.4));
    }

    .select-cell {
      width: 48px;
      padding-right: 0;
    }

    .actions-cell {
      width: 48px;
      text-align: right;
    }

    .actions-cell .mat-mdc-icon-button {
      --mat-icon-button-state-layer-size: 32px;
      width: 32px;
      height: 32px;
      padding: 4px;
      color: var(--crm-color-muted, #5c5c5c);
    }

    .danger-action {
      color: var(--crm-color-danger, #ba0517);
    }

    .empty-state-cell {
      text-align: center;
      padding: var(--crm-space-xl, 24px) var(--crm-space-lg, 16px);
    }

    .empty-state {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
    }

    .empty-state-text {
      color: var(--crm-color-muted, #5c5c5c);
      font-size: var(--crm-font-size-sm, 13px);
      margin: 0;
    }

    .data-table-paginator {
      --mat-paginator-container-size: 40px;
      --mat-paginator-container-background-color: var(--crm-color-surface, #fff);
      --mat-paginator-container-text-color: var(--crm-color-muted, #5c5c5c);
      --mat-paginator-container-text-size: var(--crm-font-size-xs, 12px);
      --mat-paginator-select-trigger-text-size: var(--crm-font-size-xs, 12px);
      --mat-paginator-form-field-container-height: 32px;
      --mat-paginator-form-field-container-vertical-padding: 4px;
      --mat-paginator-touch-target-display: none;
      --mat-paginator-enabled-icon-color: var(--crm-color-muted, #5c5c5c);
      --mat-paginator-disabled-icon-color: var(--crm-color-line-strong, #c9c9c9);
      display: block;
      border-top: 1px solid var(--crm-color-line, #e5e5e5);
    }

    .data-table-paginator ::ng-deep .mat-mdc-paginator-container {
      justify-content: flex-end;
      padding: 0 var(--crm-space-sm, 8px);
      min-height: 40px;
    }

    .data-table-paginator ::ng-deep .mat-mdc-icon-button {
      --mat-icon-button-state-layer-size: 32px;
      width: 32px;
      height: 32px;
      padding: 4px;
    }
  `],
})
export class DataTableComponent<T = unknown> {
  private readonly breakpointObserver = inject(BreakpointObserver);

  readonly selectColumnKey = SELECT_COLUMN_KEY;
  readonly actionsColumnKey = ACTIONS_COLUMN_KEY;
  /** Id of the hidden text that describes this table's clickable rows. */
  readonly rowHintId = `app-data-table-row-hint-${nextRowHintId++}`;

  columns = input.required<TableColumn[]>();
  data = input.required<T[]>();
  loading = input<boolean>(false);
  pagination = input<PaginationMeta | null>(null);
  /** When true, rows show pointer cursor (OutputEmitterRef has no EventEmitter.observed). */
  clickable = input<boolean>(true);
  /** Opt-in row selection powered by CDK SelectionModel. */
  selectable = input<boolean>(false);
  /** Property name used to compare rows in the selection model. */
  selectionKey = input<string>('id');
  /** Optional trailing menu actions; empty/omitted keeps CPQ lists unchanged. */
  rowActions = input<TableRowAction[]>([]);
  /** Accessible name for the row actions trigger (CRM lists customize per entity). */
  /** Accessible name of each row's actions trigger: a fixed string, or built from the row. */
  rowActionsAriaLabel = input<string | ((row: unknown) => string)>('Row actions');

  rowActionsLabel(row: unknown): string {
    const label = this.rowActionsAriaLabel();
    return typeof label === 'function' ? label(row) : label;
  }
  /** Disables the actions trigger (e.g. while a lifecycle mutation is in flight). */
  rowActionsDisabled = input<boolean>(false);
  pageSizeOptions = input<number[]>([10, 25, 50, 100]);
  /** Optional accessible name of the `<table>` (e.g. "Assets"); omitted, the table has none. */
  tableLabel = input<string>('');
  /**
   * Optional name for the horizontal scroll area: when set, the wrapper becomes a named,
   * keyboard-focusable region so keyboard users can scroll wide tables (WCAG 2.1.1).
   */
  scrollRegionLabel = input<string>('');

  pageChange = output<PageEvent>();
  sortChange = output<SortChangeEvent>();
  rowClick = output<T>();
  rowAction = output<RowActionEvent<T>>();
  selectionChange = output<T[]>();

  private readonly cellTemplates = contentChildren(DataTableCellDefDirective);
  private readonly hiddenBreakpoints = signal<Record<TableColumnBreakpoint, boolean>>({
    sm: false,
    md: false,
    lg: false,
  });
  private readonly selectionVersion = signal(0);

  readonly selection = new SelectionModel<T>(true, [], true, (a, b) => this.compareRows(a, b));

  protected readonly cellTemplateMap = computed(() => {
    const map = new Map<string, TemplateRef<unknown>>();
    for (const def of this.cellTemplates()) {
      map.set(def.appDataTableCell(), def.templateRef);
    }
    return map;
  });

  hasRowActions = computed(() => this.rowActions().length > 0);

  /** First displayed data column: rendered as the record link (brand color) on clickable rows. */
  readonly primaryColumnKey = computed(
    () => this.displayedColumns().find((key) => key !== SELECT_COLUMN_KEY && key !== ACTIONS_COLUMN_KEY) ?? null,
  );

  displayedColumns = computed(() => {
    const hidden = this.hiddenBreakpoints();
    const keys = this.columns()
      .filter((col) => !col.hideBelow || !hidden[col.hideBelow])
      .map((col) => col.key);

    if (this.selectable()) {
      keys.unshift(SELECT_COLUMN_KEY);
    }
    if (this.hasRowActions()) {
      keys.push(ACTIONS_COLUMN_KEY);
    }
    return keys;
  });

  readonly isAllSelected = computed(() => {
    this.selectionVersion();
    const rows = this.data();
    return rows.length > 0 && rows.every((row) => this.selection.isSelected(row));
  });

  readonly isSomeSelected = computed(() => {
    this.selectionVersion();
    const rows = this.data();
    if (rows.length === 0) {
      return false;
    }
    const selectedCount = rows.filter((row) => this.selection.isSelected(row)).length;
    return selectedCount > 0 && selectedCount < rows.length;
  });

  constructor() {
    this.breakpointObserver
      .observe([BREAKPOINT_QUERIES.sm, BREAKPOINT_QUERIES.md, BREAKPOINT_QUERIES.lg])
      .pipe(takeUntilDestroyed())
      .subscribe((state) => {
        this.hiddenBreakpoints.set({
          sm: Boolean(state.breakpoints[BREAKPOINT_QUERIES.sm]),
          md: Boolean(state.breakpoints[BREAKPOINT_QUERIES.md]),
          lg: Boolean(state.breakpoints[BREAKPOINT_QUERIES.lg]),
        });
      });

    effect(() => {
      // Reset selection whenever the backing data array changes.
      this.data();
      if (this.selection.hasValue()) {
        this.selection.clear();
        this.selectionVersion.update((v) => v + 1);
        this.selectionChange.emit([]);
      }
    });
  }

  trackById = (index: number, item: T): string | number => {
    const key = this.selectionKey();
    if (item && typeof item === 'object' && key in (item as Record<string, unknown>)) {
      const value = (item as Record<string, unknown>)[key];
      if (typeof value === 'string' || typeof value === 'number') {
        return value;
      }
    }
    return index;
  };

  isRowSelected(row: T): boolean {
    this.selectionVersion();
    return this.selection.isSelected(row);
  }

  toggleRow(row: T): void {
    this.selection.toggle(row);
    this.selectionVersion.update((v) => v + 1);
    this.selectionChange.emit([...this.selection.selected]);
  }

  toggleAllRows(): void {
    if (this.isAllSelected()) {
      this.selection.clear();
    } else {
      this.selection.setSelection(...this.data());
    }
    this.selectionVersion.update((v) => v + 1);
    this.selectionChange.emit([...this.selection.selected]);
  }

  private compareRows(a: T, b: T): boolean {
    if (a === b) {
      return true;
    }
    const key = this.selectionKey();
    if (
      a &&
      b &&
      typeof a === 'object' &&
      typeof b === 'object' &&
      key in (a as Record<string, unknown>) &&
      key in (b as Record<string, unknown>)
    ) {
      return (a as Record<string, unknown>)[key] === (b as Record<string, unknown>)[key];
    }
    return false;
  }

  onSortChange(sort: Sort): void {
    this.sortChange.emit({
      active: sort.active,
      direction: sort.direction as 'asc' | 'desc' | '',
    });
  }

  onPageChange(event: PageEvent): void {
    this.pageChange.emit(event);
  }

  /**
   * Accessible name of a clickable row, taken from its first displayed data column. Columns whose
   * cell differs from the raw value (formatted types, custom templates) get a generic name.
   */
  rowName(row: T): string {
    const dataKeys = this.displayedColumns();
    const column = this.columns().find((col) => dataKeys.includes(col.key));
    const showsRawValue =
      column &&
      (!column.type || column.type === 'text' || column.type === 'number') &&
      !this.cellTemplateMap().has(column.key);
    const value = showsRawValue ? (row as Record<string, unknown>)[column.key] : undefined;
    const text = typeof value === 'string' || typeof value === 'number' ? String(value).trim() : '';
    // "—" is the placeholder list pages show for an empty value.
    return `Open ${text && text !== '—' ? text : 'record'}`;
  }

  onRowClick(row: T): void {
    if (!this.clickable()) {
      return;
    }
    this.rowClick.emit(row);
  }

  onRowKeydown(event: KeyboardEvent, row: T): void {
    if (!this.clickable()) {
      return;
    }
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      this.onRowClick(row);
    }
  }

  visibleRowActions(row: T): TableRowAction[] {
    return this.rowActions().filter((action) => !action.visible || action.visible(row));
  }

  emitRowAction(action: string, row: T): void {
    this.rowAction.emit({ action, row });
  }
}
