import {
  Component,
  ChangeDetectionStrategy,
  input,
  viewChild,
  ElementRef,
  afterNextRender,
  signal,
  Injector,
  inject,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { CdkObserveContent } from '@angular/cdk/observers';
import { MatIconModule } from '@angular/material/icon';

/** Visual layout of the header: `page` for list/workspace pages, `record` for the SLDS highlights panel. */
export type PageHeaderVariant = 'page' | 'record';

/** Background colour family of the entity icon tile (maps to `--crm-color-*` tokens). */
export type PageHeaderIconTone =
  | 'brand'
  | 'success'
  | 'warning'
  | 'danger'
  | 'info'
  | 'accent'
  | 'teal'
  | 'neutral';

/**
 * Page header (SLDS 2 / Cosmos-style) with title, subtitle, and projection slots for breadcrumb,
 * status, actions, highlights (record key fields), and search.
 *
 * - `variant="page"` (default): chrome-less header (no card, so it can sit inside a list-view card):
 *   object icon tile (when `icon` is set) + title + muted subtitle.
 * - `variant="record"`: the "highlights panel" card: icon tile, small `objectLabel` above a large
 *   record name, a `[status]` slot next to the name, actions on the right, and a `[highlights]`
 *   row of key fields. Use `.highlight` / `.highlight-label` / `.highlight-value` inside the slot.
 *
 * All inputs other than `title` are optional and additive; existing callers keep working.
 *
 * @example
 * <app-page-header variant="record" objectLabel="Account" icon="business" iconTone="info" [title]="'Acme'">
 *   <nav breadcrumb aria-label="Breadcrumb">...</nav>
 *   <app-status-badge status ... />
 *   <div actions>...</div>
 *   <div highlights>
 *     <div class="highlight"><span class="highlight-label">Phone</span><span class="highlight-value">…</span></div>
 *   </div>
 * </app-page-header>
 */
@Component({
  selector: 'app-page-header',
  standalone: true,
  imports: [CommonModule, CdkObserveContent, MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="page-header"
      [class.page-header--page]="!isRecord()"
      [class.page-header--record]="isRecord()"
    >
      <div class="page-header-top">
        <div
          class="page-header-breadcrumb"
          #breadcrumbContainer
          [hidden]="!hasBreadcrumbSlot()"
          (cdkObserveContent)="checkProjectedSlots()"
        >
          <ng-content select="[breadcrumb]"></ng-content>
        </div>

        <div class="page-header-content">
          <div class="page-header-identity">
            @if (icon()) {
              <span
                class="page-header-icon"
                [ngClass]="'page-header-icon--' + iconTone()"
                aria-hidden="true"
              >
                <mat-icon>{{ icon() }}</mat-icon>
              </span>
            }
            <div class="page-header-text">
              @if (objectLabel()) {
                <p class="page-header-object-label">{{ objectLabel() }}</p>
              }
              <div class="page-header-title-row">
                <h1 class="page-header-title">{{ title() }}</h1>
                <div
                  class="page-header-status"
                  #statusContainer
                  [hidden]="!hasStatusSlot()"
                  (cdkObserveContent)="checkProjectedSlots()"
                >
                  <ng-content select="[status]"></ng-content>
                </div>
              </div>
              @if (subtitle()) {
                <p class="page-header-subtitle">{{ subtitle() }}</p>
              }
            </div>
          </div>

          <div class="page-header-actions">
            <ng-content select="[actions]"></ng-content>
          </div>
        </div>

        <div
          class="page-header-highlights"
          #highlightsContainer
          [hidden]="!hasHighlightsSlot()"
          (cdkObserveContent)="checkProjectedSlots()"
        >
          <ng-content select="[highlights]"></ng-content>
        </div>
      </div>

      <!-- ng-content must stay mounted so projection can be detected; hide when unused -->
      <div
        class="page-header-search"
        #searchContainer
        [hidden]="!hasSearchSlot()"
        (cdkObserveContent)="checkProjectedSlots()"
      >
        <ng-content select="[search]"></ng-content>
      </div>
    </div>
  `,
  styles: [`
    :host {
      display: block;
    }

    /* Page variant: chrome-less (sits on the canvas or inside a list-view card). */
    .page-header {
      margin-bottom: var(--crm-space-lg);
      font-family: var(--crm-font-family);
      color: var(--crm-color-ink);
      overflow-wrap: anywhere;
    }

    .page-header-top {
      padding: var(--crm-space-xs) 0;
    }

    /* Record variant: the white "highlights panel" card. */
    .page-header--record {
      background: var(--crm-color-surface);
      border: 1px solid var(--crm-color-line);
      border-radius: var(--crm-radius-lg);
      box-shadow: var(--crm-shadow-card);
    }

    .page-header--record .page-header-top {
      padding: var(--crm-space-lg) var(--crm-space-xl);
    }

    .page-header-breadcrumb {
      margin-bottom: var(--crm-space-sm);
      font-size: 0.75rem;
      color: var(--crm-color-muted);
    }

    .page-header [hidden] {
      display: none;
      padding: 0;
      margin: 0;
    }

    .page-header-breadcrumb ::ng-deep a {
      color: var(--crm-color-brand);
      text-decoration: none;
      font-weight: 400;
    }

    .page-header-breadcrumb ::ng-deep a:hover {
      text-decoration: underline;
    }

    .page-header-content {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--crm-space-lg);
      flex-wrap: wrap;
    }

    .page-header-identity {
      display: flex;
      align-items: center;
      gap: var(--crm-space-md);
      flex: 1 1 280px;
      min-width: 0;
    }

    .page-header-text {
      flex: 1;
      min-width: 0;
    }

    .page-header-object-label {
      margin: 0 0 var(--crm-space-xxs);
      font-size: 0.8125rem;
      line-height: 1.25;
      color: var(--crm-color-muted);
    }

    .page-header-title-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--crm-space-sm);
      min-width: 0;
    }

    .page-header-title {
      margin: 0;
      font-size: var(--crm-font-size-title);
      font-weight: 700;
      color: var(--crm-color-ink);
      line-height: 1.25;
    }

    .page-header-status {
      display: inline-flex;
      align-items: center;
      gap: var(--crm-space-xs);
    }

    .page-header-subtitle {
      margin: var(--crm-space-xxs) 0 0;
      font-size: 0.8125rem;
      color: var(--crm-color-muted);
      line-height: 1.4;
    }

    .page-header-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--crm-space-sm);
      flex-shrink: 0;
    }

    /* Projected action wrappers (e.g. <div actions>) keep the same spacing. */
    .page-header-actions ::ng-deep > [actions] {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--crm-space-sm);
    }

    .page-header-actions:empty {
      display: none;
    }

    /* Pill buttons (SLDS 2): the actions read as one grouped toolbar. */
    .page-header-actions ::ng-deep .mat-mdc-button-base:not(.mat-mdc-icon-button) {
      border-radius: var(--crm-radius-pill);
    }

    /* Record variant: the "highlights panel". */
    .page-header--record .page-header-icon {
      width: 48px;
      height: 48px;
      border-radius: var(--crm-radius-md);
    }

    .page-header--record .page-header-icon mat-icon {
      width: 28px;
      height: 28px;
      font-size: 28px;
      line-height: 28px;
    }

    .page-header--record .page-header-title {
      font-size: 1.375rem;
      font-weight: 600;
    }

    .page-header-highlights {
      display: flex;
      flex-wrap: wrap;
      gap: var(--crm-space-md) var(--crm-space-xxl);
      margin-top: var(--crm-space-lg);
      padding-top: var(--crm-space-md);
      border-top: 1px solid var(--crm-color-line);
    }

    /* Shared key-field markup for the highlights slot: small muted label above the value. */
    .page-header-highlights ::ng-deep .highlight {
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-xxs);
      min-width: 112px;
      max-width: 240px;
    }

    .page-header-highlights ::ng-deep .highlight-label {
      font-size: 0.75rem;
      font-weight: 400;
      line-height: 1.25;
      letter-spacing: normal;
      text-transform: none;
      color: var(--crm-color-muted);
    }

    .page-header-highlights ::ng-deep .highlight-value {
      font-size: 0.875rem;
      line-height: 1.4;
      color: var(--crm-color-ink);
    }

    .page-header-highlights ::ng-deep .highlight-value a {
      color: var(--crm-color-brand);
      text-decoration: none;
    }

    .page-header-highlights ::ng-deep .highlight-value a:hover {
      text-decoration: underline;
    }

    .page-header-search {
      padding: var(--crm-space-sm) 0 0;
    }

    .page-header--record .page-header-search {
      padding: 0 var(--crm-space-xl) var(--crm-space-lg);
    }

    @media (max-width: 768px) {
      .page-header--record .page-header-top {
        padding: var(--crm-space-md) var(--crm-space-lg);
      }

      .page-header-content {
        flex-direction: column;
        align-items: stretch;
      }

      .page-header-identity {
        flex-basis: auto;
      }

      .page-header--record .page-header-title {
        font-size: 1.25rem;
      }

      .page-header-actions {
        width: 100%;
        justify-content: flex-start;
      }

      .page-header--record .page-header-search {
        padding: 0 var(--crm-space-lg) var(--crm-space-md);
      }
    }

    @media (max-width: 480px) {
      .page-header-title,
      .page-header--record .page-header-title {
        font-size: var(--crm-font-size-title);
      }

      .page-header-actions ::ng-deep button {
        flex: 1 1 auto;
      }
    }
  `],
})
export class PageHeaderComponent {
  private readonly injector = inject(Injector);

  title = input.required<string>();
  subtitle = input<string>('');
  /** `page` (default) or `record` (highlights panel). Projecting [breadcrumb]/[highlights] also selects the record layout. */
  /** Explicit variant wins; when unset, a projected breadcrumb or highlights slot implies `record`. */
  variant = input<PageHeaderVariant | undefined>(undefined);
  /** Small muted object name shown above the title, e.g. "Opportunity". */
  objectLabel = input<string>('');
  /** Material icon ligature for the entity icon tile; the tile is omitted when empty. */
  icon = input<string>('');
  /** Colour family of the icon tile. */
  iconTone = input<PageHeaderIconTone>('brand');

  private readonly searchContainer = viewChild<ElementRef<HTMLElement>>('searchContainer');
  private readonly breadcrumbContainer = viewChild<ElementRef<HTMLElement>>('breadcrumbContainer');
  private readonly highlightsContainer = viewChild<ElementRef<HTMLElement>>('highlightsContainer');
  private readonly statusContainer = viewChild<ElementRef<HTMLElement>>('statusContainer');
  private readonly searchSlotPresent = signal(false);
  private readonly breadcrumbSlotPresent = signal(false);
  private readonly highlightsSlotPresent = signal(false);
  private readonly statusSlotPresent = signal(false);

  constructor() {
    afterNextRender(
      () => {
        this.checkProjectedSlots();
      },
      { injector: this.injector },
    );
  }

  protected checkProjectedSlots(): void {
    this.searchSlotPresent.set(this.hasProjectedElements(this.searchContainer()));
    this.breadcrumbSlotPresent.set(this.hasProjectedElements(this.breadcrumbContainer()));
    this.highlightsSlotPresent.set(this.hasProjectedElements(this.highlightsContainer()));
    this.statusSlotPresent.set(this.hasProjectedElements(this.statusContainer()));
  }

  private hasProjectedElements(ref: ElementRef<HTMLElement> | undefined): boolean {
    const el = ref?.nativeElement;
    return !!el && el.childElementCount > 0;
  }

  protected isRecord(): boolean {
    const v = this.variant();
    if (v) return v === 'record';
    return this.breadcrumbSlotPresent() || this.highlightsSlotPresent();
  }

  protected hasSearchSlot(): boolean {
    return this.searchSlotPresent();
  }

  protected hasBreadcrumbSlot(): boolean {
    return this.breadcrumbSlotPresent();
  }

  protected hasHighlightsSlot(): boolean {
    return this.highlightsSlotPresent();
  }

  protected hasStatusSlot(): boolean {
    return this.statusSlotPresent();
  }
}
