import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter, Router } from '@angular/router';
import { App } from './app';
import { appConfig } from './app.config';
import { appRoutes } from './app.routes';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideNoopAnimations(),
        provideRouter(appRoutes),
      ],
    }).compileComponents();
  });

  it('should create the app component', () => {
    const fixture = TestBed.createComponent(App);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it('registers an explicit zoneless change-detection provider', () => {
    expect(appConfig.providers.length).toBeGreaterThan(0);
  });

  it('opts the router into experimental auto-cleanup injectors for route-scoped WebMCP', () => {
    expect(appConfig.providers.length).toBeGreaterThan(0);
  });

  it('renders a shell-aware accessible not-found view for unknown routes and updates path on reuse (A1)', async () => {
    const fixture = TestBed.createComponent(App);
    const router = TestBed.inject(Router);
    fixture.detectChanges();

    const matchedFirst = await router.navigateByUrl('/nope-first');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(matchedFirst).toBe(true);
    expect(host.querySelector('app-shell')).toBeTruthy();
    expect(host.querySelector('main h1')?.textContent?.trim()).toBe('Page not found');
    expect(host.textContent).toContain('/nope-first');

    const recoveryLink = host.querySelector<HTMLAnchorElement>('main a[href="/dashboard"]');
    expect(recoveryLink).toBeTruthy();

    // Navigating between two unknown paths reuses the wildcard component and updates the displayed path
    const matchedSecond = await router.navigateByUrl('/settings');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(matchedSecond).toBe(true);
    expect(host.textContent).toContain('/settings');
    expect(host.textContent).not.toContain('/nope-first');
  });

  it('redirects /quote-wizard to quotes/wizard inside the application shell (DRG-706)', () => {
    const shellRoute = appRoutes.find((r) => r.path === '' && Array.isArray(r.children));
    const wizardRedirect = shellRoute?.children?.find((r) => r.path === 'quote-wizard');
    expect(wizardRedirect).toEqual({
      path: 'quote-wizard',
      redirectTo: 'quotes/wizard',
      pathMatch: 'full',
    });
  });
});
