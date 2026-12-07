import {
  Component,
  input,
  output,
  ChangeDetectionStrategy,
  inject,
} from '@angular/core';
import { MatToolbarModule } from '@angular/material/toolbar';
import { MatIconModule } from '@angular/material/icon';
import { MatButtonModule } from '@angular/material/button';
import { MatTooltipModule } from '@angular/material/tooltip';
import { SessionService } from '@frontend/shared-data-access';
import { CommandPaletteService } from '@frontend/shared-ui';

@Component({
  selector: 'app-toolbar',
  standalone: true,
  imports: [MatToolbarModule, MatIconModule, MatButtonModule, MatTooltipModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <header class="global-header">
      <mat-toolbar class="global-header__bar">
        <div class="global-header__start">
          <button
            mat-icon-button
            type="button"
            class="app-launcher"
            (click)="toggleSidenav.emit()"
            aria-label="Toggle menu"
            matTooltip="App launcher"
            [attr.aria-controls]="sidenavId()"
            [attr.aria-expanded]="sidenavOpened()"
          >
            <mat-icon>apps</mat-icon>
          </button>
          <span class="toolbar-title">Open CRM CPQ</span>
        </div>
        <div class="global-header__search">
          <button
            type="button"
            class="command-palette-trigger global-search"
            data-testid="command-palette-trigger"
            (click)="openCommandPalette.emit()"
            aria-label="Open command palette"
            [matTooltip]="'Command palette (' + shortcutLabel + ')'"
          >
            <mat-icon class="command-palette-trigger__icon" aria-hidden="true"
              >search</mat-icon
            >
            <span class="command-palette-trigger__label">Search…</span>
            <kbd class="command-palette-trigger__shortcut">{{
              shortcutLabel
            }}</kbd>
          </button>
        </div>
        <div class="global-header__utilities">
          <button
            mat-icon-button
            type="button"
            class="utility-button"
            (click)="signOut()"
            aria-label="Sign out"
            matTooltip="Sign out"
          >
            <mat-icon>logout</mat-icon>
          </button>
        </div>
      </mat-toolbar>
    </header>
  `,
  styles: [
    `
      :host {
        display: block;
        position: relative;
        z-index: 3;
      }
      .global-header__bar {
        --mat-toolbar-container-background-color: var(
          --crm-color-surface,
          #fff
        );
        --mat-toolbar-container-text-color: var(--crm-color-ink, #181818);
        --mat-toolbar-standard-height: 52px;
        --mat-toolbar-mobile-height: 52px;
        display: grid;
        grid-template-columns: minmax(0, 1fr) minmax(0, 36rem) minmax(0, 1fr);
        align-items: center;
        gap: var(--crm-space-md, 12px);
        height: 52px;
        min-height: 52px;
        padding: 0 var(--crm-space-md, 12px);
        background: var(--crm-color-surface, #fff);
        color: var(--crm-color-ink, #181818);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
        font-family: var(--crm-font-family, inherit);
      }
      .global-header__start,
      .global-header__utilities {
        display: flex;
        align-items: center;
        gap: var(--crm-space-xs, 4px);
        min-width: 0;
      }
      .global-header__utilities {
        justify-content: flex-end;
      }
      .app-launcher,
      .utility-button {
        color: var(--crm-color-muted, #5c5c5c);
      }
      .app-launcher:hover,
      .utility-button:hover {
        color: var(--crm-color-brand, #066afe);
      }
      .app-launcher:focus-visible,
      .utility-button:focus-visible {
        outline: 1px solid var(--crm-focus-ring, #066afe);
        outline-offset: 1px;
        box-shadow: var(--crm-focus-ring-shadow, 0 0 0 3px rgba(6, 106, 254, 0.4));
      }
      .toolbar-title {
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
        font-size: var(--crm-font-size-xl, 1rem);
        font-weight: 600;
        color: var(--crm-color-ink, #181818);
      }
      .global-header__search {
        display: flex;
        justify-content: center;
        min-width: 0;
      }
      .command-palette-trigger {
        display: inline-flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        width: 100%;
        height: 32px;
        padding: 0 var(--crm-space-md, 12px);
        border: 1px solid transparent;
        border-radius: var(--crm-radius-pill, 9999px);
        background: var(--crm-color-canvas, #f3f3f3);
        color: var(--crm-color-muted, #5c5c5c);
        font: inherit;
        font-size: 0.8125rem;
        text-align: left;
        cursor: text;
      }
      .command-palette-trigger:hover {
        border-color: var(--crm-color-line-strong, #c9c9c9);
      }
      .command-palette-trigger:focus-visible {
        outline: none;
        border-color: var(--crm-color-brand, #066afe);
        background: var(--crm-color-surface, #fff);
        box-shadow: var(--crm-focus-ring-shadow, 0 0 0 3px rgba(6, 106, 254, 0.4));
      }
      .command-palette-trigger__icon {
        flex: none;
        font-size: 18px;
        width: 18px;
        height: 18px;
      }
      .command-palette-trigger__label {
        flex: 1 1 auto;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .command-palette-trigger__shortcut {
        flex: none;
        padding: 1px 6px;
        border-radius: var(--crm-radius-sm, 4px);
        border: 1px solid var(--crm-color-line-strong, #c9c9c9);
        background: var(--crm-color-surface, #fff);
        color: var(--crm-color-muted, #5c5c5c);
        font-family: inherit;
        font-size: 0.75rem;
        line-height: 1.4;
      }
      /* Desktop: the navigation bar below carries the app name. */
      @media (min-width: 768px) {
        .toolbar-title {
          position: absolute;
          width: 1px;
          height: 1px;
          overflow: hidden;
          clip: rect(0 0 0 0);
          white-space: nowrap;
        }
      }
      @media (max-width: 767.98px) {
        .global-header__bar {
          grid-template-columns: auto minmax(0, 1fr) auto;
          gap: var(--crm-space-sm, 8px);
          padding: 0 var(--crm-space-sm, 8px);
        }
        .command-palette-trigger__label,
        .command-palette-trigger__shortcut {
          display: none;
        }
        .command-palette-trigger {
          width: 32px;
          padding: 0;
          justify-content: center;
          margin-left: auto;
          cursor: pointer;
        }
        .global-header__search {
          justify-content: flex-end;
        }
      }
      @media (max-width: 359.98px) {
        .toolbar-title {
          font-size: 0.875rem;
        }
      }
    `,
  ],
})
/**
 * SLDS 2 style global header: app launcher (opens the navigation drawer), app name, global search
 * (command palette trigger) and utility actions.
 * App toolbar. Sign-out ends the gateway session and the Entra session (ADR-016); in local `dev` mode there is no
 * session, and the gateway simply returns to the app.
 */
export class ToolbarComponent {
  private readonly session = inject(SessionService);
  private readonly commandPalette = inject(CommandPaletteService);

  readonly shortcutLabel = this.commandPalette.shortcutLabel();

  readonly sidenavId = input<string>();
  readonly sidenavOpened = input<boolean>();
  toggleSidenav = output<void>();
  openCommandPalette = output<void>();

  signOut(): void {
    this.session.signOut();
  }
}
