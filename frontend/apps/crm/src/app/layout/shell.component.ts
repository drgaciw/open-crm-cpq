import {
  Component,
  ViewChild,
  ChangeDetectionStrategy,
  DestroyRef,
  OnInit,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterOutlet } from '@angular/router';
import { BreakpointObserver } from '@angular/cdk/layout';
import { MatSidenavModule, MatSidenav } from '@angular/material/sidenav';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { LoadingService } from '@frontend/shared-data-access';
import { CommandPaletteItem, CommandPaletteService } from '@frontend/shared-ui';
import { ToolbarComponent } from './toolbar.component';
import { SidebarComponent } from './sidebar.component';
import { NavTabsComponent } from './nav-tabs.component';
import { buildNavPaletteCommands } from './nav-items';

/** Matches plan: mobile chrome below 768px. */
const MOBILE_QUERY = '(max-width: 767.98px)';

const WORKSPACE_COMMANDS: CommandPaletteItem[] = [
  ...buildNavPaletteCommands(),
  {
    id: 'nav-opportunity-kanban',
    label: 'Opportunity Pipeline Kanban',
    category: 'CRM',
    icon: 'view_kanban',
    keywords: ['deals', 'board', 'stages', 'pipeline', 'kanban'],
    route: ['/deals', 'kanban'],
  },
  {
    id: 'action-new-lead',
    label: 'New Lead',
    category: 'Quick Create',
    icon: 'person_add',
    keywords: ['create lead', 'add lead'],
    route: ['/leads', 'new'],
  },
  {
    id: 'action-new-opportunity',
    label: 'New Opportunity',
    category: 'Quick Create',
    icon: 'add_business',
    keywords: ['create opportunity', 'new deal', 'create deal'],
    route: ['/deals', 'new'],
  },
  {
    id: 'action-new-quote',
    label: 'New Quote',
    category: 'Quick Create',
    icon: 'post_add',
    keywords: ['create quote', 'new proposal'],
    route: ['/quotes', 'new'],
  },
];

@Component({
  selector: 'app-shell',
  standalone: true,
  imports: [
    RouterOutlet,
    MatSidenavModule,
    MatProgressBarModule,
    ToolbarComponent,
    SidebarComponent,
    NavTabsComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(window:keydown)': 'onWindowKeydown($event)',
  },
  template: `
    <div class="shell-container">
      <a
        class="skip-link"
        href="#main-content"
        (click)="skipToMain($event, mainContent)"
        >Skip to main content</a
      >
      <app-toolbar
        [sidenavId]="sidenavId"
        [sidenavOpened]="sidenavOpened()"
        (toggleSidenav)="onToggleSidenav()"
        (openCommandPalette)="openCommandPalette()"
      />
      @if (!isMobile()) {
        <app-nav-tabs />
      }
      @if (loadingService.loading()) {
        <mat-progress-bar
          class="global-loading"
          mode="indeterminate"
          aria-label="Loading"
          role="progressbar"
        />
      }
      <mat-sidenav-container class="sidenav-container">
        <mat-sidenav
          #sidenavRef
          [id]="sidenavId"
          class="sidenav"
          role="navigation"
          [attr.aria-label]="isMobile() ? 'Main navigation' : 'App launcher'"
          [mode]="sidenavMode()"
          [opened]="sidenavOpened()"
          (openedChange)="onOpenedChange($event)"
        >
          @defer (on immediate) {
            <app-sidebar (destinationSelected)="onSidebarDestinationSelected()" />
          }
        </mat-sidenav>
        <mat-sidenav-content class="content">
          <main
            #mainContent
            id="main-content"
            class="page-container"
            tabindex="-1"
          >
            <router-outlet />
          </main>
        </mat-sidenav-content>
      </mat-sidenav-container>
    </div>
  `,
  styles: [
    `
      .shell-container {
        display: flex;
        flex-direction: column;
        height: 100vh;
        font-family: var(--crm-font-family, inherit);
      }
      .skip-link {
        position: absolute;
        left: -9999px;
        top: 0;
        z-index: 1000;
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        background: var(--crm-color-brand, #066afe);
        color: var(--crm-color-on-brand, #fff);
        text-decoration: none;
        border-radius: 0 0 var(--crm-radius-sm, 4px) 0;
      }
      .skip-link:focus {
        left: 0;
        outline: 3px solid
          color-mix(in srgb, var(--crm-color-brand, #066afe) 40%, transparent);
        outline-offset: 2px;
      }
      .global-loading {
        position: relative;
        z-index: 2;
        height: 3px;
        margin-bottom: -3px;
      }
      .sidenav-container {
        flex: 1;
      }
      .sidenav {
        width: 280px;
        background: var(--crm-color-surface, #fff);
        border-right: 1px solid var(--crm-color-line, #e5e5e5);
      }
      .content {
        background-color: var(--crm-color-canvas, #f3f3f3);
        background-image: var(
          --crm-canvas-band,
          linear-gradient(#cfe9fe 0, #f3f3f3 240px)
        );
        background-repeat: no-repeat;
        background-size: 100% 240px;
      }
      .page-container {
        padding: var(--crm-space-lg, 16px);
        max-width: var(--crm-page-max, 1400px);
        margin: 0 auto;
      }
      .page-container:focus {
        outline: none;
      }
      @media (max-width: 767.98px) {
        .page-container {
          padding: var(--crm-space-md, 12px);
        }
      }
    `,
  ],
})
export class ShellComponent implements OnInit {
  @ViewChild('sidenavRef') sidenav!: MatSidenav;

  private readonly breakpointObserver = inject(BreakpointObserver);
  private readonly destroyRef = inject(DestroyRef);
  private readonly commandPalette = inject(CommandPaletteService);
  readonly loadingService = inject(LoadingService);
  readonly commandItems: CommandPaletteItem[] = WORKSPACE_COMMANDS;

  readonly sidenavId = 'main-navigation';

  /**
   * The drawer is a temporary `over` drawer at every width: on desktop the navigation bar holds the
   * tabs and the drawer is the app launcher (waffle); below 768px it is the only navigation.
   */
  readonly sidenavMode = signal<'side' | 'over'>('over');
  /** The drawer starts closed; the waffle button toggles it. */
  readonly sidenavOpened = signal(false);
  /** True below 768px: the tab bar is hidden and the drawer becomes the main navigation. */
  readonly isMobile = signal(false);

  ngOnInit(): void {
    this.breakpointObserver
      .observe(MOBILE_QUERY)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((state) => {
        this.isMobile.set(state.matches);
        this.sidenavOpened.set(false);
      });
  }

  onToggleSidenav(): void {
    this.sidenavOpened.update((opened) => !opened);
  }

  onSidebarDestinationSelected(): void {
    if (this.sidenavMode() === 'over') {
      this.sidenavOpened.set(false);
    }
  }

  skipToMain(event: MouseEvent, mainContent: HTMLElement): void {
    event.preventDefault();
    mainContent.focus();
  }

  onOpenedChange(opened: boolean): void {
    this.sidenavOpened.set(opened);
  }

  openCommandPalette(): void {
    this.commandPalette.open(this.commandItems);
  }

  onWindowKeydown(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      if (this.commandPalette.isOpen()) {
        this.commandPalette.close();
      } else {
        this.openCommandPalette();
      }
    }
  }
}
