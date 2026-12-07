import { Component, ChangeDetectionStrategy, output } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { MatListModule } from '@angular/material/list';
import { MatIconModule } from '@angular/material/icon';
import { NAV_GROUPS, NAV_ITEMS, NavGroup, NavItem } from './nav-items';

interface NavSection {
  readonly group: NavGroup;
  readonly items: readonly NavItem[];
}

const NAV_SECTIONS: readonly NavSection[] = NAV_GROUPS.map((group) => ({
  group,
  items: NAV_ITEMS.filter((item) => item.group === group),
}));

@Component({
  selector: 'app-sidebar',
  standalone: true,
  imports: [RouterLink, RouterLinkActive, MatListModule, MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="sidebar-header">
      <h2 class="sidebar-title">Open CRM CPQ</h2>
    </div>
    <mat-nav-list>
      @for (section of sections; track section.group) {
        <h3 class="nav-group">{{ section.group }}</h3>
        @for (item of section.items; track item.route) {
          <a
            mat-list-item
            [routerLink]="item.route"
            routerLinkActive="active-link"
            ariaCurrentWhenActive="page"
            (click)="onDestinationClick($event)"
          >
            <mat-icon matListItemIcon>{{ item.icon }}</mat-icon>
            <span matListItemTitle>{{ item.label }}</span>
          </a>
        }
      }
    </mat-nav-list>
  `,
  styles: [
    `
      :host {
        display: flex;
        flex-direction: column;
        height: 100%;
      }
      .sidebar-header {
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }
      .sidebar-title {
        margin: 0;
        font-size: var(--crm-font-size-title, 1.125rem);
        font-weight: 600;
        color: var(--crm-color-ink, #181818);
      }
      .nav-group {
        margin: var(--crm-space-md, 12px) var(--crm-space-md, 12px)
          var(--crm-space-xs, 4px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: 700;
        letter-spacing: 0.08em;
        text-transform: uppercase;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .active-link {
        background-color: var(--crm-color-brand-container, #eef4ff) !important;
        color: var(--crm-color-brand-strong, #0250d9) !important;
        box-shadow: inset 3px 0 0 var(--crm-color-brand, #066afe);
      }
    `,
  ],
})
export class SidebarComponent {
  readonly sections = NAV_SECTIONS;
  readonly destinationSelected = output<void>();

  onDestinationClick(event: MouseEvent): void {
    if (
      event.button === 0 &&
      !event.altKey &&
      !event.ctrlKey &&
      !event.metaKey &&
      !event.shiftKey
    ) {
      this.destinationSelected.emit();
    }
  }
}
