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

  it('renders all 5 SLDS2 lifecycle stages and shows refusal banner on empty SUSPECT context', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[data-testid="crm-wizard-stage-SUSPECT"]')?.getAttribute('aria-current')).toBe('step');
    expect(el.querySelector('[data-testid="crm-wizard-stage-PROSPECT"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="crm-wizard-stage-LEAD"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="crm-wizard-stage-QUALIFIED_CONTACT"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="crm-wizard-stage-OPPORTUNITY"]')).toBeTruthy();

    const refusal = el.querySelector('[data-testid="crm-wizard-refusal"]');
    expect(refusal).toBeTruthy();
    expect(refusal?.textContent).toContain('MISSING_ORGANIZATION');
    expect(refusal?.textContent).toContain('MISSING_CONTACT_EMAIL');

    const advanceBtn = el.querySelector<HTMLButtonElement>('[data-testid="crm-wizard-advance"]');
    expect(advanceBtn?.disabled).toBe(true);
  });

  it('updates derived stage reactively via signals and advances from PROSPECT -> LEAD -> QUALIFIED_CONTACT -> OPPORTUNITY', () => {
    const el = fixture.nativeElement as HTMLElement;
    store.patchContext({
      organizationName: 'Acme Corp',
      contactEmail: 'buyer@acme.com',
    });
    fixture.detectChanges();

    expect(store.state().stage).toBe('PROSPECT');
    expect(el.querySelector('[data-testid="crm-wizard-refusal"]')).toBeNull();

    const advanceBtn = el.querySelector<HTMLButtonElement>('[data-testid="crm-wizard-advance"]');
    expect(advanceBtn?.disabled).toBe(false);
    advanceBtn?.click();
    fixture.detectChanges();

    expect(store.state().stage).toBe('LEAD');
    expect(el.querySelector('[data-testid="crm-wizard-refusal"]')?.textContent).toContain('LEAD_NOT_QUALIFIED');

    store.patchContext({ leadStatus: 'QUALIFIED' });
    fixture.detectChanges();
    expect(store.state().stage).toBe('QUALIFIED_CONTACT');
    expect(store.state().canAdvance).toBe(true);

    el.querySelector<HTMLButtonElement>('[data-testid="crm-wizard-advance"]')?.click();
    fixture.detectChanges();
    expect(store.state().stage).toBe('OPPORTUNITY');
    expect(el.querySelector('[data-testid="crm-wizard-stage-OPPORTUNITY"]')?.getAttribute('aria-current')).toBe('step');
  });

  it('resumes wizard state from URL query parameters and surfaces IDENTITY_SUPPRESSED refusal', () => {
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
    expect(store.state().canAdvance).toBe(false);
    const refusal = el.querySelector('[data-testid="crm-wizard-refusal"]');
    expect(refusal?.textContent).toContain('IDENTITY_SUPPRESSED');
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
  });
});
