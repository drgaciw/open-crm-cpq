import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of, Subject, throwError } from 'rxjs';
import { QuotesCreateComponent } from './quotes-create.component';
import { QuoteService } from '../quote.service';
import { QuoteDto } from '@frontend/shared-models';

describe('QuotesCreateComponent', () => {
  let fixture: ComponentFixture<QuotesCreateComponent>;
  let component: QuotesCreateComponent;
  let router: Router;
  let createSpy: ReturnType<typeof vi.fn>;

  const createdQuote: QuoteDto = {
    id: 99,
    uuid: 'quote-uuid-99',
    quoteNumber: 'Q-2026-0099',
    name: 'New Acme Quote',
    customerExternalId: 'cust-acme',
    status: 'DRAFT',
    durationInMonths: 12,
    createdAt: '2026-08-30T12:00:00Z',
    updatedAt: '2026-08-30T12:00:00Z',
  };

  beforeEach(async () => {
    createSpy = vi.fn(() => of(createdQuote));

    await TestBed.configureTestingModule({
      imports: [QuotesCreateComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: QuoteService, useValue: { create: createSpy } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(QuotesCreateComponent);
    component = fixture.componentInstance;
    router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('requires name and customerExternalId', () => {
    expect(component.form.invalid).toBe(true);
    component.form.patchValue({ name: 'Acme', customerExternalId: '' });
    expect(component.form.invalid).toBe(true);
    component.form.patchValue({ customerExternalId: 'cust-acme' });
    expect(component.form.valid).toBe(true);
  });

  it.each([
    ['name', 'Name is required'],
    ['customerExternalId', 'Customer external ID is required'],
  ] as const)('blocks whitespace-only %s before sending a create request', (field, message) => {
    component.form.patchValue({ name: 'Owned draft', customerExternalId: 'cust-acme', [field]: '   ' });
    component.onSubmit();
    fixture.detectChanges();

    expect(component.form.invalid).toBe(true);
    expect(createSpy).not.toHaveBeenCalled();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(message);
  });

  it('shows New as the read-only commercial type on the standard create form', () => {
    const host = fixture.nativeElement as HTMLElement;
    const field = Array.from(host.querySelectorAll('mat-form-field'))
      .find(el => el.querySelector('mat-label')?.textContent === 'Deal type');
    const type = field?.querySelector('input');
    expect(type?.value).toBe('New');
    expect(type?.readOnly).toBe(true);
  });

  it('creates via QuoteService and navigates to detail on success', () => {
    component.form.setValue({
      name: 'New Acme Quote',
      customerExternalId: 'cust-acme',
      currency: 'USD',
      durationInMonths: 12,
      dealExternalId: 'deal-1',
      region: 'NA',
    });
    component.onSubmit();

    expect(createSpy).toHaveBeenCalledWith({
      name: 'New Acme Quote',
      customerExternalId: 'cust-acme',
      currency: 'USD',
      durationInMonths: 12,
      dealExternalId: 'deal-1',
      region: 'NA',
    });
    expect(router.navigate).toHaveBeenCalledWith(['/quotes', 99]);
  });

  it('omits blank optional fields from create request', () => {
    component.form.setValue({
      name: 'Bare Quote',
      customerExternalId: 'cust-x',
      currency: '  ',
      durationInMonths: null,
      dealExternalId: '',
      region: '',
    });
    component.onSubmit();

    expect(createSpy).toHaveBeenCalledWith({
      name: 'Bare Quote',
      customerExternalId: 'cust-x',
    });
  });

  it('does not navigate for a successful response after leaving the create form', () => {
    const response = new Subject<QuoteDto>();
    createSpy.mockReturnValue(response);
    component.form.patchValue({ name: 'Pending quote', customerExternalId: 'cust-acme' });
    component.onSubmit();
    expect(component.saving()).toBe(true);

    fixture.destroy();
    response.next(createdQuote);
    response.complete();

    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('shows inline error banner on HTTP failure', () => {
    createSpy.mockReturnValue(
      throwError(() => ({ error: { message: 'Customer not found' } })),
    );
    component.form.patchValue({
      name: 'Fail Quote',
      customerExternalId: 'cust-missing',
    });
    component.onSubmit();
    fixture.detectChanges();

    expect(component.error()).toBe('Customer not found');
    expect(component.saving()).toBe(false);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Customer not found',
    );
  });

  it('appends errorCode to banner as message [CODE]', () => {
    createSpy.mockReturnValue(
      throwError(() => ({
        error: {
          message: 'Customer not found',
          errorCode: 'CUSTOMER_NOT_FOUND',
        },
      })),
    );
    component.form.patchValue({
      name: 'Fail Quote',
      customerExternalId: 'cust-missing',
    });
    component.onSubmit();
    fixture.detectChanges();

    expect(component.error()).toBe('Customer not found [CUSTOMER_NOT_FOUND]');
    expect(component.saving()).toBe(false);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Customer not found [CUSTOMER_NOT_FOUND]',
    );
  });

  it('renders the shared PageHeader (page variant) with a breadcrumb back to Quotes', () => {
    const host = fixture.nativeElement as HTMLElement;
    const header = host.querySelector('app-page-header') as HTMLElement;
    expect(header).toBeTruthy();
    expect(header.getAttribute('variant')).toBe('page');
    // No object label / highlights: this is a create page, not a record header.
    expect(header.querySelector('.page-header-object-label')).toBeNull();
    expect(header.querySelector('.page-header-highlights [highlights]')).toBeNull();
    expect(header.querySelector('h1')?.textContent?.trim()).toBe('New Quote');

    const back = header.querySelector<HTMLButtonElement>('nav[breadcrumb] button');
    // UAT quotes.create.go-back locates this button by its accessible name.
    expect(back?.getAttribute('aria-label')).toBe('Go back');
    expect(back?.textContent).toContain('Quotes');
    back?.click();
    expect(router.navigate).toHaveBeenCalledWith(['/quotes']);
  });

  it('lays the form out in the shared crm-form-shell with sections and a sticky actions bar', () => {
    const host = fixture.nativeElement as HTMLElement;
    const shell = host.querySelector('mat-card.crm-form-shell') as HTMLElement;
    expect(shell).toBeTruthy();
    expect(Array.from(shell.querySelectorAll('.section-title')).map(t => t.textContent?.trim())).toEqual([
      'Quote Information',
      'Commercial Terms',
      'Opportunity',
    ]);
    expect(shell.querySelectorAll('.form-row').length).toBe(5);
    const fields = Array.from(shell.querySelectorAll('mat-form-field'));
    expect(fields.every(f => f.classList.contains('mat-form-field-appearance-outline'))).toBe(true);

    const actions = shell.querySelector('form .form-actions') as HTMLElement;
    const buttons = Array.from(actions.querySelectorAll('button')).map(b => b.textContent?.trim());
    expect(buttons).toEqual(['Cancel', 'Create quote']);
    const submit = actions.querySelector<HTMLButtonElement>('button[type="submit"]');
    expect(submit?.hasAttribute('mat-flat-button')).toBe(true);
  });

  it('keeps the error banner outside the form card', () => {
    createSpy.mockReturnValue(throwError(() => ({ error: { message: 'Boom' } })));
    component.form.patchValue({ name: 'Fail', customerExternalId: 'cust-x' });
    component.onSubmit();
    fixture.detectChanges();

    const banner = (fixture.nativeElement as HTMLElement).querySelector('.error-banner[role="alert"]');
    expect(banner?.textContent).toContain('Boom');
    expect(banner?.closest('mat-card')).toBeNull();
  });

  it('navigates back to list on cancel', () => {
    component.goBack();
    expect(router.navigate).toHaveBeenCalledWith(['/quotes']);
  });
});
