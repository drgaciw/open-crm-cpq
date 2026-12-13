import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { BehaviorSubject } from 'rxjs';
import { CrmLifecycleWizardComponent } from './crm-lifecycle-wizard.component';
import { CrmLifecycleWizardStore } from './crm-lifecycle-wizard.store';

describe('CrmLifecycleWizardComponent (DRG-684)', () => {
  let fixture: ComponentFixture<CrmLifecycleWizardComponent>;
  let store: CrmLifecycleWizardStore;
  let queryParams$: BehaviorSubject<ReturnType<typeof convertToParamMap>>;

  beforeEach(async () => {
    queryParams$ = new BehaviorSubject(convertToParamMap({}));

    await TestBed.configureTestingModule({
      imports: [CrmLifecycleWizardComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: ActivatedRoute,
          useValue: { queryParamMap: queryParams$.asObservable() },
        },
      ],
    }).compileComponents();

    store = TestBed.inject(CrmLifecycleWizardStore);
    store.reset();
    fixture = TestBed.createComponent(CrmLifecycleWizardComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    TestBed.resetTestingModule();
  });

  function progress() {
    return (fixture.nativeElement as HTMLElement).querySelector('app-wizard-progress [role="progressbar"]');
  }

  it('renders all 5 SLDS2 lifecycle stages without a premature refusal banner on empty SUSPECT context', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[data-testid="crm-wizard-stage-SUSPECT"]')?.getAttribute('aria-current')).toBe('step');
    expect(el.querySelector('[data-testid="crm-wizard-stage-PROSPECT"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="crm-wizard-stage-LEAD"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="crm-wizard-stage-QUALIFIED_CONTACT"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="crm-wizard-stage-OPPORTUNITY"]')).toBeTruthy();

    expect(el.querySelector('[data-testid="crm-wizard-refusal"]')).toBeNull();
    expect(progress()?.getAttribute('aria-valuenow')).toBe('0');
    expect(progress()?.getAttribute('aria-valuetext')).toContain('Step 1 of 5 — Suspect');
    expect(el.querySelector('[data-testid="crm-wizard-start-hint"]')?.textContent).toContain(
      'Enter an organization name',
    );

    const advanceBtn = el.querySelector<HTMLButtonElement>('[data-testid="crm-wizard-advance"]');
    expect(advanceBtn?.disabled).toBe(true);
  });

  it('shows human-readable guidance banner once partial context is entered without leaking raw refusal codes', () => {
    const el = fixture.nativeElement as HTMLElement;
    store.patchContext({ organizationName: 'Acme Corp' });
    fixture.detectChanges();

    const banner = el.querySelector('[data-testid="crm-wizard-refusal"]');
    expect(banner).toBeTruthy();
    expect(banner?.getAttribute('role')).toBe('status');
    expect(banner?.querySelector('[data-refusal-code="MISSING_CONTACT_EMAIL"]')).toBeTruthy();
    expect(banner?.textContent).toContain('Add a valid contact email');
    expect(banner?.textContent).not.toContain('MISSING_CONTACT_EMAIL');
  });

  it('updates derived stage reactively via signals and advances from PROSPECT -> LEAD -> QUALIFIED_CONTACT -> OPPORTUNITY', () => {
    const el = fixture.nativeElement as HTMLElement;
    store.patchContext({
      organizationName: 'Acme Corp',
      contactEmail: 'buyer@acme.com',
    });
    fixture.detectChanges();

    expect(store.state().stage).toBe('PROSPECT');
    expect(progress()?.getAttribute('aria-valuenow')).toBe('25');
    expect(el.querySelector('[data-testid="crm-wizard-refusal"]')).toBeNull();

    const advanceBtn = el.querySelector<HTMLButtonElement>('[data-testid="crm-wizard-advance"]');
    expect(advanceBtn?.disabled).toBe(false);
    advanceBtn?.click();
    fixture.detectChanges();

    expect(store.state().stage).toBe('LEAD');
    expect(progress()?.getAttribute('aria-valuenow')).toBe('50');
    const leadGuidance = el.querySelector('[data-testid="crm-wizard-refusal"]');
    expect(leadGuidance?.querySelector('[data-refusal-code="LEAD_NOT_QUALIFIED"]')).toBeTruthy();
    expect(leadGuidance?.textContent).toContain('Qualify the lead');

    store.patchContext({ leadStatus: 'QUALIFIED' });
    fixture.detectChanges();
    expect(store.state().stage).toBe('QUALIFIED_CONTACT');
    expect(progress()?.getAttribute('aria-valuenow')).toBe('75');
    expect(store.state().canAdvance).toBe(true);

    el.querySelector<HTMLButtonElement>('[data-testid="crm-wizard-advance"]')?.click();
    fixture.detectChanges();
    expect(store.state().stage).toBe('OPPORTUNITY');
    expect(progress()?.getAttribute('aria-valuenow')).toBe('100');
    expect(el.querySelector('[data-testid="crm-wizard-stage-OPPORTUNITY"]')?.getAttribute('aria-current')).toBe('step');
  });

  it('resumes wizard state from URL query parameters and surfaces IDENTITY_SUPPRESSED refusal as an alert', () => {
    const el = fixture.nativeElement as HTMLElement;
    queryParams$.next(
      convertToParamMap({
        organizationId: 'org-55',
        contactId: 'cnt-77',
        suppressed: 'true',
      }),
    );
    fixture.detectChanges();

    expect(store.state().stage).toBe('QUALIFIED_CONTACT');
    expect(progress()?.getAttribute('aria-valuenow')).toBe('75');
    expect(store.state().canAdvance).toBe(false);
    expect(progress()?.getAttribute('aria-valuetext')).toContain('Blocked');
    const refusal = el.querySelector('[data-testid="crm-wizard-refusal"]');
    expect(refusal?.getAttribute('role')).toBe('alert');
    expect(refusal?.querySelector('[data-refusal-code="IDENTITY_SUPPRESSED"]')).toBeTruthy();
    expect(refusal?.textContent).toContain('Identity is suppressed');
    expect(refusal?.textContent).not.toContain('IDENTITY_SUPPRESSED');
  });

  it('renders Opportunities copy and canonical links including /deals and /quotes/wizard', () => {
    const el = fixture.nativeElement as HTMLElement;
    const links = Array.from(
      el.querySelectorAll<HTMLAnchorElement>('[data-testid="crm-wizard-deep-links"] a'),
    );
    const labels = links.map((a) => a.textContent ?? '');
    const hrefs = links.map((a) => a.getAttribute('href'));

    expect(labels.some((t) => t.includes('Open Opportunities'))).toBe(true);
    expect(labels.some((t) => t.includes('Launch Quote Wizard'))).toBe(true);
    expect(hrefs).toEqual([
      '/organizations',
      '/contacts',
      '/leads',
      '/deals',
      '/quotes/wizard',
    ]);
  });

  it('resets wizard state when Reset is clicked', () => {
    const resetSpy = vi.spyOn(store, 'reset');
    store.patchContext({
      organizationName: 'Acme Corp',
      contactEmail: 'buyer@acme.com',
    });
    fixture.detectChanges();

    const resetBtn = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(
      '[data-testid="crm-wizard-reset"]',
    );
    resetBtn?.click();
    fixture.detectChanges();

    expect(resetSpy).toHaveBeenCalledTimes(1);
    expect(store.state().stage).toBe('SUSPECT');
    expect(progress()?.getAttribute('aria-valuenow')).toBe('0');
  });
});
