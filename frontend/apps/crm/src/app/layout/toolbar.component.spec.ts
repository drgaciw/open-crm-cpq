import { ComponentFixture, TestBed } from '@angular/core/testing';
import { SessionService } from '@frontend/shared-data-access';
import { CommandPaletteService } from '@frontend/shared-ui';
import { ToolbarComponent } from './toolbar.component';

function required<T>(value: T | null | undefined, what: string): T {
  if (value === null || value === undefined) {
    throw new Error(`Expected ${what} to be rendered`);
  }
  return value;
}

describe('ToolbarComponent', () => {
  let fixture: ComponentFixture<ToolbarComponent>;
  const session = { signOut: vi.fn() };
  const commandPalette = {
    shortcutLabel: vi.fn(() => 'Ctrl+K'),
  };

  beforeEach(async () => {
    session.signOut.mockReset();
    commandPalette.shortcutLabel.mockReset();
    commandPalette.shortcutLabel.mockReturnValue('Ctrl+K');

    await TestBed.configureTestingModule({
      imports: [ToolbarComponent],
      providers: [
        { provide: SessionService, useValue: session },
        { provide: CommandPaletteService, useValue: commandPalette },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(ToolbarComponent);
    fixture.detectChanges();
  });

  it('exposes menu toggle and does not render inert Notifications/Account', () => {
    const el = fixture.nativeElement as HTMLElement;
    const toggle = el.querySelector(
      'button[aria-label="Toggle menu"]',
    ) as HTMLButtonElement | null;
    expect(toggle).toBeTruthy();
    expect(el.querySelector('button[aria-label="Notifications"]')).toBeNull();
    expect(el.querySelector('button[aria-label="Account"]')).toBeNull();
  });

  it('renders an SLDS-style global header: banner landmark, app launcher waffle and app name', () => {
    const el = fixture.nativeElement as HTMLElement;
    const header = el.querySelector('header.global-header');
    expect(header).toBeTruthy();
    const launcher = required(
      header,
      'header',
    ).querySelector<HTMLButtonElement>('button[aria-label="Toggle menu"]');
    expect(launcher?.querySelector('mat-icon')?.textContent?.trim()).toBe(
      'apps',
    );
    expect(
      required(header, 'header')
        .querySelector('.toolbar-title')
        ?.textContent?.trim(),
    ).toBe('Open CRM CPQ');
  });

  it('presents the command palette trigger as the centered global search box', () => {
    const el = fixture.nativeElement as HTMLElement;
    const search = el.querySelector('.global-header__search');
    const trigger = search?.querySelector(
      'button[data-testid="command-palette-trigger"]',
    );
    expect(trigger).toBeTruthy();
    expect(trigger?.classList).toContain('global-search');
    expect(trigger?.textContent).toContain('Search');
  });

  it('keeps utility actions (Sign out) in the right-hand utility area', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(
      el.querySelector(
        '.global-header__utilities button[aria-label="Sign out"]',
      ),
    ).toBeTruthy();
  });

  it('renders command palette trigger with platform shortcut label and emits openCommandPalette on click', () => {
    const el = fixture.nativeElement as HTMLElement;
    const trigger = el.querySelector(
      'button[data-testid="command-palette-trigger"]',
    ) as HTMLButtonElement | null;
    expect(trigger).toBeTruthy();
    expect(trigger?.getAttribute('aria-label')).toBe('Open command palette');
    expect(trigger?.textContent).toContain('Ctrl+K');

    let emitCount = 0;
    fixture.componentInstance.openCommandPalette.subscribe(() => {
      emitCount += 1;
    });

    trigger?.click();
    expect(emitCount).toBe(1);
  });

  it('displays Apple shortcut label when CommandPaletteService returns ⌘K', async () => {
    TestBed.resetTestingModule();
    commandPalette.shortcutLabel.mockReturnValue('⌘K');

    await TestBed.configureTestingModule({
      imports: [ToolbarComponent],
      providers: [
        { provide: SessionService, useValue: session },
        { provide: CommandPaletteService, useValue: commandPalette },
      ],
    }).compileComponents();

    const macFixture = TestBed.createComponent(ToolbarComponent);
    macFixture.detectChanges();

    const trigger = (macFixture.nativeElement as HTMLElement).querySelector(
      'button[data-testid="command-palette-trigger"]',
    ) as HTMLButtonElement | null;
    expect(trigger?.textContent).toContain('⌘K');
  });

  it('signs out through the gateway session (ADR-016)', () => {
    const el = fixture.nativeElement as HTMLElement;
    const signOut = el.querySelector(
      'button[aria-label="Sign out"]',
    ) as HTMLButtonElement | null;
    expect(signOut).toBeTruthy();

    signOut?.click();

    expect(session.signOut).toHaveBeenCalledTimes(1);
  });
});
