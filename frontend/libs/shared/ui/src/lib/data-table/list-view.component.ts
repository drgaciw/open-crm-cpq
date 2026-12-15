import { Component, ChangeDetectionStrategy, computed, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';

/**
 * Object a list view shows. The four CRM objects pick their own icon tile color (SLDS
 * standard-object look); the CPQ objects have their own color or use `brand`; `tone` overrides either.
 */
export type ListViewObject =
  | 'account'
  | 'contact'
  | 'lead'
  | 'opportunity'
  | 'quote'
  | 'product'
  | 'price-book'
  | 'product-bundle'
  | 'rule-set'
  | 'pricing-customer'
  | 'contract'
  | 'asset';

/** Icon tile color override; each maps to a `--crm-color-*` token. */
export type ListViewTone = 'brand' | 'accent' | 'teal' | 'warning' | 'info' | 'neutral';

const itemCount = new Intl.NumberFormat('en-US');

/** Muted list-view meta line, e.g. "6 items • Sorted by Created Date". */
export function listViewMeta(count: number, sortedBy?: string): string {
  const safe = Number.isFinite(count) && count > 0 ? Math.floor(count) : 0;
  const items = `${itemCount.format(safe)} ${safe === 1 ? 'item' : 'items'}`;
  return sortedBy ? `${items} • Sorted by ${sortedBy}` : items;
}

/**
 * SLDS 2-style list-view card: header (object icon tile, projected title block, actions),
 * a muted meta line with the list controls (search/filters) on the right, optional scoped
 * status tabs, then the body (table / empty state) — all inside one white card.
 *
 * Slots: `[listViewHeader]` (usually `<app-page-header>`), `[listViewActions]`,
 * `[listViewControls]`, `[listViewTabs]` (a `mat-tab-group`, styled as SLDS scoped tabs), and the
 * default slot for the body. A nested `<app-data-table>` drops its own card chrome.
 *
 * @example
 * <app-list-view object="lead" icon="trending_up" [meta]="listMeta()">
 *   <app-page-header listViewHeader title="Leads">…</app-page-header>
 *   <div listViewControls><app-search-input … /></div>
 *   <mat-tab-group listViewTabs>…</mat-tab-group>
 *   <app-data-table … />
 * </app-list-view>
 */
@Component({
  selector: 'app-list-view',
  standalone: true,
  imports: [MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="list-view" [class]="'list-view list-view--' + object()" data-testid="list-view">
      <div class="list-view-header">
        <span class="list-view-icon" [class]="iconClass()" aria-hidden="true">
          <mat-icon>{{ icon() }}</mat-icon>
        </span>
        <div class="list-view-heading">
          <ng-content select="[listViewHeader]"></ng-content>
        </div>
        <div class="list-view-actions">
          <ng-content select="[listViewActions]"></ng-content>
        </div>
      </div>

      <div class="list-view-toolbar">
        <p class="list-view-meta" data-testid="list-view-meta" aria-live="polite">{{ meta() }}</p>
        <div class="list-view-controls">
          <ng-content select="[listViewControls]"></ng-content>
        </div>
      </div>

      <div class="list-view-tabs">
        <ng-content select="[listViewTabs]"></ng-content>
      </div>

      <div class="list-view-body">
        <ng-content></ng-content>
      </div>
    </section>
  `,
  styles: [`
    :host {
      display: block;
    }

    .list-view {
      background: var(--crm-color-surface);
      border: 1px solid var(--crm-color-line);
      border-radius: var(--crm-radius-lg);
      box-shadow: var(--crm-shadow-card);
      overflow: hidden;
      font-family: var(--crm-font-family);
      color: var(--crm-color-ink);
    }

    .list-view-header {
      display: flex;
      align-items: flex-start;
      gap: var(--crm-space-md);
      padding: var(--crm-space-lg) var(--crm-space-lg) 0;
    }

    .list-view-icon--contact { background: var(--crm-color-accent); }
    .list-view-icon--lead { background: var(--crm-color-teal); }
    .list-view-icon--opportunity { background: var(--crm-color-warning); }
    .list-view-icon--quote { background: var(--crm-color-info); }
    .list-view-icon--product { background: var(--crm-color-teal); }
    .list-view-icon--price-book { background: var(--crm-color-neutral); }
    .list-view-icon--product-bundle { background: var(--crm-color-accent); }

    .list-view-heading {
      flex: 1 1 auto;
      min-width: 0;
    }

    /* A projected <app-page-header> becomes the list-view title block (no band, border or padding). */
    .list-view-heading ::ng-deep .page-header {
      background: transparent;
      border: 0;
      border-radius: 0;
      box-shadow: none;
      margin: 0;
      padding: 0;
    }

    .list-view-heading ::ng-deep .page-header-top {
      padding: 0;
    }

    .list-view-heading ::ng-deep .page-header-content {
      align-items: center;
      gap: var(--crm-space-md);
      flex-wrap: wrap;
    }

    .list-view-heading ::ng-deep .page-header-title {
      margin: 0;
      font-size: var(--crm-font-size-title);
      font-weight: var(--crm-font-weight-bold);
      line-height: 1.25;
      color: var(--crm-color-ink);
    }

    .list-view-heading ::ng-deep .page-header-subtitle {
      margin: var(--crm-space-xxs) 0 0;
      font-size: var(--crm-font-size-xs);
      line-height: 1.4;
      color: var(--crm-color-muted);
    }

    .list-view-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--crm-space-sm);
    }

    .list-view-actions:empty {
      display: none;
    }

    .list-view-toolbar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: var(--crm-space-sm) var(--crm-space-lg);
      padding: var(--crm-space-sm) var(--crm-space-lg) var(--crm-space-md);
      padding-left: calc(var(--crm-space-lg) + 32px + var(--crm-space-md));
    }

    .list-view-meta {
      margin: 0;
      font-size: var(--crm-font-size-xs);
      line-height: 1.4;
      color: var(--crm-color-muted);
    }

    .list-view-controls {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: flex-end;
      gap: var(--crm-space-sm);
      flex: 1 1 320px;
    }

    .list-view-controls:empty {
      display: none;
    }

    .list-view-tabs:empty {
      display: none;
    }

    /* Status tabs as SLDS scoped tabs: grey tab bar, active tab is a white "folder" tab. */
    .list-view-tabs {
      padding: 0 var(--crm-space-lg) var(--crm-space-md);
    }

    .list-view-tabs ::ng-deep .mat-mdc-tab-group {
      --mat-tab-container-height: 32px;
      --mat-tab-label-text-size: var(--crm-font-size-sm);
      --mat-tab-label-text-weight: var(--crm-font-weight-semibold);
      --mat-tab-active-label-text-color: var(--crm-color-ink);
      --mat-tab-inactive-label-text-color: var(--crm-color-muted);
      --mat-tab-inactive-hover-label-text-color: var(--crm-color-ink);
      --mat-tab-active-indicator-height: 0;
      --mat-tab-divider-height: 0;
      margin: 0;
    }

    .list-view-tabs ::ng-deep .mat-mdc-tab-header {
      background: var(--crm-color-neutral-container);
      border: 1px solid var(--crm-color-line);
      border-radius: var(--crm-radius-md);
      overflow: hidden;
    }

    .list-view-tabs ::ng-deep .mat-mdc-tab {
      min-width: 0;
      padding: 0 var(--crm-space-lg);
      border-right: 1px solid var(--crm-color-line);
    }

    .list-view-tabs ::ng-deep .mat-mdc-tab.mdc-tab--active {
      background: var(--crm-color-surface);
      box-shadow: inset 0 -2px 0 var(--crm-color-brand);
    }

    .list-view-tabs ::ng-deep .mat-mdc-tab:focus-visible {
      outline: 3px solid var(--crm-focus-ring);
      outline-offset: -3px;
    }

    .list-view-tabs ::ng-deep .mat-mdc-tab-body-wrapper {
      display: none;
    }

    .list-view-body {
      position: relative;
    }

    @media (max-width: 768px) {
      .list-view-header {
        flex-wrap: wrap;
      }

      .list-view-toolbar {
        padding-left: var(--crm-space-lg);
      }

      .list-view-controls {
        justify-content: stretch;
        flex-basis: 100%;
      }
    }
  `],
})
export class ListViewComponent {
  /** Which object this list shows (icon tile color unless `tone` is set). */
  readonly object = input<ListViewObject>('account');
  /** Material icon ligature for the object tile (decorative). */
  readonly icon = input<string>('list');
  /** Meta line, e.g. built with `listViewMeta(count, 'Created Date')`. */
  readonly meta = input<string>('');
  /** Optional icon tile color; overrides the object's own color. */
  readonly tone = input<ListViewTone | undefined>(undefined);

  protected readonly iconClass = computed(() => {
    const tone = this.tone();
    const base = `list-view-icon list-view-icon--${this.object()}`;
    return tone ? `${base} list-view-icon--tone-${tone}` : base;
  });
}
