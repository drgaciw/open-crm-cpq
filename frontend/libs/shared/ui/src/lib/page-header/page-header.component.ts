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
      margin-bottom: var(--crm-space-lg, 16px);
      font-family: var(--crm-font-family, inherit);
      color: var(--crm-color-ink, #181818);
      overflow-wrap: anywhere;
    }

    .page-header-top {
      padding: var(--crm-space-xs, 4px) 0;
    }

    /* Record variant: the white "highlights panel" card. */
    .page-header--record {
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
    }

    .page-header--record .page-header-top {
      padding: var(--crm-space-lg, 16px) var(--crm-space-xl, 24px);
    }

    .page-header-breadcrumb {
      margin-bottom: var(--crm-space-sm, 8px);
      font-size: 0.75rem;
      color: var(--crm-color-muted, #5c5c5c);
    }

    .page-header-breadcrumb[hidden],
    .page-header-status[hidden],
    .page-header-highlights[hidden],
    .page-header-search[hidden] {
      display: none;
      padding: 0;
      margin: 0;
    }

    .page-header-breadcrumb ::ng-deep a {
      color: var(--crm-color-brand, #066afe);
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
      gap: var(--crm-space-lg, 16px);
      flex-wrap: wrap;
    }

    .page-header-identity {
      display: flex;
      align-items: center;
      gap: var(--crm-space-md, 12px);
      flex: 1 1 280px;
      min-width: 0;
    }

    .page-header-icon {
      flex-shrink: 0;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 32px;
      height: 32px;
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-brand, #066afe);
      color: var(--crm-color-on-brand, #fff);
    }

    .page-header-icon mat-icon {
      width: 20px;
      height: 20px;
      font-size: 20px;
      line-height: 20px;
      color: inherit;
    }

    .page-header-icon--brand { background: var(--crm-color-brand, #066afe); }
    .page-header-icon--success { background: var(--crm-color-success, #2e844a); }
    .page-header-icon--warning { background: var(--crm-color-warning, #dd7a01); }
    .page-header-icon--danger { background: var(--crm-color-danger, #ba0517); }
    .page-header-icon--info { background: var(--crm-color-info, #0b5cab); }
    .page-header-icon--accent { background: var(--crm-color-accent, #7526e3); }
    .page-header-icon--teal { background: var(--crm-color-teal, #0b827c); }
    .page-header-icon--neutral { background: var(--crm-color-neutral, #5c5c5c); }

    .page-header-text {
      flex: 1;
      min-width: 0;
    }

    .page-header-object-label {
      margin: 0 0 var(--crm-space-xxs, 2px);
      font-size: 0.8125rem;
      line-height: 1.25;
      color: var(--crm-color-muted, #5c5c5c);
    }

    .page-header-title-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--crm-space-sm, 8px);
      min-width: 0;
    }

    .page-header-title {
      margin: 0;
      font-size: var(--crm-font-size-title, 1.125rem);
      font-weight: 700;
      color: var(--crm-color-ink, #181818);
      line-height: 1.25;
    }

    .page-header-status {
      display: inline-flex;
      align-items: center;
      gap: var(--crm-space-xs, 4px);
    }

    .page-header-subtitle {
      margin: var(--crm-space-xxs, 2px) 0 0;
      font-size: 0.8125rem;
      color: var(--crm-color-muted, #5c5c5c);
      line-height: 1.4;
    }

    .page-header-actions {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--crm-space-sm, 8px);
      flex-shrink: 0;
    }

    /* Projected action wrappers (e.g. <div actions>) keep the same spacing. */
    .page-header-actions ::ng-deep > [actions] {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--crm-space-sm, 8px);
    }

    .page-header-actions:empty {
      display: none;
    }

    /* Pill buttons (SLDS 2): the actions read as one grouped toolbar. */
    .page-header-actions ::ng-deep .mat-mdc-button-base:not(.mat-mdc-icon-button) {
      border-radius: var(--crm-radius-pill, 9999px);
    }

    /* Record variant: the "highlights panel". */
    .page-header--record .page-header-icon {
      width: 48px;
      height: 48px;
      border-radius: var(--crm-radius-md, 8px);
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
      gap: var(--crm-space-md, 12px) var(--crm-space-xxl, 32px);
      margin-top: var(--crm-space-lg, 16px);
      padding-top: var(--crm-space-md, 12px);
      border-top: 1px solid var(--crm-color-line, #e5e5e5);
    }

    /* Shared key-field markup for the highlights slot: small muted label above the value. */
    .page-header-highlights ::ng-deep .highlight {
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-xxs, 2px);
      min-width: 112px;
      max-width: 240px;
    }

    .page-header-highlights ::ng-deep .highlight-label {
      font-size: 0.75rem;
      font-weight: 400;
      line-height: 1.25;
      letter-spacing: normal;
      text-transform: none;
      color: var(--crm-color-muted, #5c5c5c);
    }

    .page-header-highlights ::ng-deep .highlight-value {
      font-size: 0.875rem;
      line-height: 1.4;
      color: var(--crm-color-ink, #181818);
    }

    .page-header-highlights ::ng-deep .highlight-value a {
      color: var(--crm-color-brand, #066afe);
      text-decoration: none;
    }

    .page-header-highlights ::ng-deep .highlight-value a:hover {
      text-decoration: underline;
    }

    .page-header-search {
      padding: var(--crm-space-sm, 8px) 0 0;
    }

    .page-header--record .page-header-search {
      padding: 0 var(--crm-space-xl, 24px) var(--crm-space-lg, 16px);
    }

    @media (max-width: 768px) {
      .page-header--record .page-header-top {
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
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
        padding: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
      }
    }

    @media (max-width: 480px) {
      .page-header-title,
      .page-header--record .page-header-title {
        font-size: var(--crm-font-size-title, 1.125rem);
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
