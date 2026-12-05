import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
} from '@angular/core';
import {
  Router,
  RouterLink,
  RouterLinkActive,
  isActive,
} from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MORE_NAV_ITEMS, PRIMARY_NAV_ITEMS } from './nav-items';

/**
 * SLDS 2 style navigation bar (desktop): app name followed by horizontal tabs for the primary
 * destinations and a "More" menu tab for the remaining ones. Rendered by the shell above 767.98px.
 */
@Component({
  selector: 'app-nav-tabs',
  standalone: true,
  imports: [RouterLink, RouterLinkActive, MatIconModule, MatMenuModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nav class="nav-bar" aria-label="Main navigation">
      <span class="nav-bar__app-name">Open CRM CPQ</span>
      <ul class="nav-tabs" role="list">
        @for (item of primaryItems; track item.route) {
          <li class="nav-tabs__item">
            <a
              class="nav-tab"
              [routerLink]="item.route"
              routerLinkActive="nav-tab--active"
              ariaCurrentWhenActive="page"
              [attr.data-testid]="item.id"
              >{{ item.label }}</a
            >
          </li>
        }
        <li class="nav-tabs__item">
          <button
            type="button"
            class="nav-tab nav-tab--more"
            data-testid="nav-more-trigger"
            [class.nav-tab--active]="moreActive()"
            [matMenuTriggerFor]="moreMenu"
          >
            More
            <mat-icon class="nav-tab__chevron" aria-hidden="true"
              >expand_more</mat-icon
            >
          </button>
        </li>
      </ul>
      <mat-menu #moreMenu="matMenu" class="nav-more-menu" xPosition="before">
        @for (item of moreItems; track item.route) {
          <a
            mat-menu-item
            [routerLink]="item.route"
            routerLinkActive="nav-more-item--active"
            ariaCurrentWhenActive="page"
            [attr.data-testid]="item.id"
          >
            <mat-icon aria-hidden="true">{{ item.icon }}</mat-icon>
            <span>{{ item.label }}</span>
          </a>
        }
      </mat-menu>
    </nav>
  `,
  styles: [
    `
      :host {
        display: block;
      }
      .nav-bar {
        display: flex;
        align-items: stretch;
        gap: var(--crm-space-lg, 16px);
        height: 44px;
        padding: 0 var(--crm-space-lg, 16px);
        background: var(--crm-color-surface, #fff);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
        box-shadow: var(--crm-shadow-card, none);
      }
      .nav-bar__app-name {
        display: inline-flex;
        align-items: center;
        flex: none;
        padding-right: var(--crm-space-md, 12px);
        font-size: var(--crm-font-size-title, 1.125rem);
        font-weight: 600;
        color: var(--crm-color-ink, #181818);
        white-space: nowrap;
      }
      .nav-tabs {
        display: flex;
        align-items: stretch;
        gap: var(--crm-space-xxs, 2px);
        margin: 0;
        padding: 0;
        list-style: none;
        min-width: 0;
        overflow-x: auto;
        scrollbar-width: thin;
      }
      .nav-tabs__item {
        display: flex;
      }
      .nav-tab {
        display: inline-flex;
        align-items: center;
        gap: var(--crm-space-xxs, 2px);
        padding: 0 var(--crm-space-md, 12px);
        border: 0;
        border-bottom: 3px solid transparent;
        border-top: 3px solid transparent;
        background: transparent;
        color: var(--crm-color-muted, #5c5c5c);
        font: inherit;
        font-size: 0.8125rem;
        font-weight: 400;
        text-decoration: none;
        white-space: nowrap;
        cursor: pointer;
      }
      .nav-tab:hover {
        color: var(--crm-color-ink, #181818);
        background: var(--crm-color-canvas, #f3f3f3);
        border-bottom-color: var(--crm-color-line-strong, #c9c9c9);
      }
      .nav-tab:focus-visible {
        outline: 1px solid var(--crm-focus-ring, #066afe);
        outline-offset: -3px;
        box-shadow: var(--crm-focus-ring-shadow, 0 0 0 3px rgba(6, 106, 254, 0.4));
      }
      .nav-tab--active,
      .nav-tab--active:hover {
        color: var(--crm-color-ink, #181818);
        font-weight: 600;
        border-bottom-color: var(--crm-color-brand, #066afe);
        background: transparent;
      }
      .nav-tab__chevron {
        width: 18px;
        height: 18px;
        font-size: 18px;
      }
      .nav-more-item--active {
        color: var(--crm-color-brand, #066afe);
        font-weight: 600;
      }
      @media (max-width: 767.98px) {
        :host {
          display: none;
        }
      }
    `,
  ],
})
export class NavTabsComponent {
  private readonly router = inject(Router);

  readonly primaryItems = PRIMARY_NAV_ITEMS;
  readonly moreItems = MORE_NAV_ITEMS;

  private readonly moreItemActive = this.moreItems.map((item) =>
    isActive(item.route, this.router, {
      paths: 'subset',
      queryParams: 'ignored',
      matrixParams: 'ignored',
      fragment: 'ignored',
    }),
  );

  /** The More tab shows the active indicator while one of its destinations is the current page. */
  readonly moreActive = computed(() =>
    this.moreItemActive.some((active) => active()),
  );
}
