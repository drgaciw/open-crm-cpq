import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { NavTabsComponent } from './nav-tabs.component';
import { MORE_NAV_ITEMS, NAV_ITEMS, PRIMARY_NAV_ITEMS } from './nav-items';

@Component({ template: '' })
class RoutedPageComponent {}

function required<T>(value: T | null | undefined, what: string): T {
  if (value === null || value === undefined) {
    throw new Error(`Expected ${what} to be rendered`);
  }
  return value;
}

describe('NavTabsComponent', () => {
  let fixture: ComponentFixture<NavTabsComponent>;
  let root: HTMLElement;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [NavTabsComponent],
      providers: [
        provideRouter(
          NAV_ITEMS.map((item) => ({
            path: item.route.slice(1),
            component: RoutedPageComponent,
          })),
        ),
        provideNoopAnimations(),
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(NavTabsComponent);
    root = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  });

  afterEach(() => {
    TestBed.resetTestingModule();
  });

  function openMore(): HTMLElement[] {
    required(
      root.querySelector<HTMLButtonElement>(
        'button[data-testid="nav-more-trigger"]',
      ),
      'button[data-testid="nav-more-trigger"]',
    ).click();
    fixture.detectChanges();
    return Array.from(
      document.querySelectorAll<HTMLElement>(
        '.cdk-overlay-container a[mat-menu-item]',
      ),
    );
  }

  it('splits the navigation into the CRM + main CPQ tabs and a More menu', () => {
    expect(PRIMARY_NAV_ITEMS.map((item) => item.label)).toEqual([
      'Dashboard',
      'Accounts',
      'Contacts',
      'Leads',
      'Opportunities',
      'Quotes',
      'Approvals',
      'Contracts',
    ]);
    expect(MORE_NAV_ITEMS.map((item) => item.route)).toEqual([
      '/crm-wizard',
      '/cpq-wizard',
      '/catalog',
      '/assets',
      '/price-books',
      '/pricing-customers',
      '/rule-sets',
      '/product-bundles',
      '/pricing/simulator',
    ]);
  });

  it('renders a "Main navigation" landmark with the app name and one routerLink tab per primary item', () => {
    const nav = root.querySelector('nav[aria-label="Main navigation"]');
    expect(nav).toBeTruthy();
    expect(nav?.querySelector('.nav-bar__app-name')?.textContent?.trim()).toBe(
      'Open CRM CPQ',
    );

    const tabs = Array.from(
      required(nav, 'nav').querySelectorAll<HTMLAnchorElement>('a.nav-tab'),
    );
    expect(tabs.map((a) => a.getAttribute('href'))).toEqual(
      PRIMARY_NAV_ITEMS.map((item) => item.route),
    );
    expect(tabs.map((a) => a.textContent?.trim())).toEqual(
      PRIMARY_NAV_ITEMS.map((item) => item.label),
    );
  });

  it('lists every remaining destination in the More menu so all routes stay reachable', () => {
    const items = openMore();
    expect(items.map((a) => a.getAttribute('href'))).toEqual(
      MORE_NAV_ITEMS.map((item) => item.route),
    );
    expect(items.map((a) => a.textContent)).toEqual(
      MORE_NAV_ITEMS.map((item) => expect.stringContaining(item.label)),
    );

    const reachable = [
      ...Array.from(root.querySelectorAll('a.nav-tab')).map((a) =>
        a.getAttribute('href'),
      ),
      ...items.map((a) => a.getAttribute('href')),
    ];
    expect([...reachable].sort()).toEqual(
      NAV_ITEMS.map((item) => item.route).sort(),
    );
  });

  it('marks the active tab with aria-current and the active class', async () => {
    const accounts = required(
      root.querySelector<HTMLAnchorElement>('a.nav-tab[href="/organizations"]'),
      'a.nav-tab[href="/organizations"]',
    );
    const quotes = required(
      root.querySelector<HTMLAnchorElement>('a.nav-tab[href="/quotes"]'),
      'a.nav-tab[href="/quotes"]',
    );

    await TestBed.inject(Router).navigateByUrl('/organizations');
    fixture.detectChanges();
    expect(accounts.getAttribute('aria-current')).toBe('page');
    expect(accounts.classList).toContain('nav-tab--active');
    expect(quotes.hasAttribute('aria-current')).toBe(false);
    expect(quotes.classList).not.toContain('nav-tab--active');
  });

  it('highlights the More tab while a More destination is active', async () => {
    const more = required(
      root.querySelector<HTMLButtonElement>(
        'button[data-testid="nav-more-trigger"]',
      ),
      'button[data-testid="nav-more-trigger"]',
    );
    expect(more.classList).not.toContain('nav-tab--active');

    await TestBed.inject(Router).navigateByUrl('/price-books');
    fixture.detectChanges();
    expect(more.classList).toContain('nav-tab--active');

    await TestBed.inject(Router).navigateByUrl('/quotes');
    fixture.detectChanges();
    expect(more.classList).not.toContain('nav-tab--active');
  });
});
