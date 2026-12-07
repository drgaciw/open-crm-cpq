import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { By } from '@angular/platform-browser';
import { signal } from '@angular/core';
import { of } from 'rxjs';
import { CopyButtonComponent } from '@frontend/shared-ui';
import { ContactDto } from '@frontend/shared-models';
import { ContactDetailComponent } from './contact-detail.component';
import { ContactService } from '../contact.service';

function highlightFields(el: HTMLElement): Record<string, string> {
  const fields: Record<string, string> = {};
  el.querySelectorAll('app-page-header .page-header-highlights .highlight').forEach((item) => {
    const label = item.querySelector('.highlight-label')?.textContent?.trim() ?? '';
    fields[label] = (item.querySelector('.highlight-value')?.textContent ?? '').replace(/\s+/g, ' ').trim();
  });
  return fields;
}

describe('ContactDetailComponent', () => {
  let fixture: ComponentFixture<ContactDetailComponent>;
  const loading = signal(false);
  const selectedContact = signal<ContactDto | null>({
    id: 11,
    uuid: 'c-11',
    firstName: 'Ada',
    lastName: 'Lovelace',
    email: 'ada@example.com',
    phone: '+1-555-0100',
    department: 'Engineering',
    createdAt: '',
    updatedAt: '',
  });

  beforeEach(async () => {
    loading.set(false);
    await TestBed.configureTestingModule({
      imports: [ContactDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: ContactService,
          useValue: {
            selectedContact,
            loading,
            error: signal<string | null>(null),
            getById: vi.fn(),
            delete: vi.fn(() => of(void 0)),
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(ContactDetailComponent);
    fixture.componentRef.setInput('id', '11');
    fixture.detectChanges();
  });

  it('names the progress indicator while contact detail is loading', () => {
    loading.set(true);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    const status = host.querySelector('[role="status"]');
    expect(status?.getAttribute('aria-live')).toBe('polite');
    expect(status?.querySelector('[role="progressbar"]')?.getAttribute('aria-label')).toBe('Loading contact');
    expect(host.querySelector('h1')).toBeNull();
  });

  it('renders the SLDS record highlights panel with key contact fields', () => {
    const base = selectedContact() as ContactDto;
    selectedContact.set({
      ...base,
      jobTitle: 'Analyst',
      organizationId: 9,
      organizationName: 'Northwind',
    });
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('.detail-header')).toBeNull();
    const header = el.querySelector('app-page-header') as HTMLElement;
    expect(header.querySelector('.page-header-object-label')?.textContent?.trim()).toBe('Contact');
    expect(header.querySelector('h1.page-header-title')?.textContent?.trim()).toBe('Ada Lovelace');
    const fields = highlightFields(el);
    expect(Object.keys(fields)).toEqual(['Title', 'Account', 'Email', 'Phone']);
    expect(fields['Title']).toBe('Analyst');
    expect(fields['Account']).toBe('Northwind');
    expect(fields['Email']).toBe('ada@example.com');
    expect(fields['Phone']).toBe('+1-555-0100');
    const buttons = Array.from(header.querySelectorAll('button')).map((b) => b.textContent?.trim() ?? '');
    expect(buttons.some((t) => t.endsWith('Edit'))).toBe(true);
    expect(buttons.some((t) => t.endsWith('Delete'))).toBe(true);
    expect(header.querySelector('button[aria-label="Go back to contacts"]')).toBeTruthy();
    selectedContact.set(base);
  });

  it('wires CopyButtonComponent for email and phone (DoD P1.2)', () => {
    const copyButtons = fixture.debugElement.queryAll(
      By.directive(CopyButtonComponent),
    );
    expect(copyButtons).toHaveLength(2);
    const values = copyButtons.map((de) =>
      (de.componentInstance as CopyButtonComponent).value(),
    );
    expect(values).toEqual(['ada@example.com', '+1-555-0100']);
  });
});

describe('ContactDetailComponent stale-record regression (C1)', () => {
  let fixture: ComponentFixture<ContactDetailComponent>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ContactDetailComponent],
      providers: [
        ContactService,
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideNoopAnimations(),
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ContactDetailComponent);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('does not render previously loaded contact A when navigating to failing contact B, even after dismissing error', () => {
    fixture.componentRef.setInput('id', '11');
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/contacts/11').flush({
      id: 11,
      uuid: 'c-11',
      firstName: 'Ada',
      lastName: 'Lovelace',
      email: 'ada@example.com',
      createdAt: '',
      updatedAt: '',
    });
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    expect(host.textContent).toContain('Ada Lovelace');

    fixture.componentRef.setInput('id', '999');
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/contacts/999').flush(
      { message: 'Contact missing', errorCode: 'CONTACT_NOT_FOUND' },
      { status: 404, statusText: 'Not Found' },
    );
    fixture.detectChanges();

    expect(host.querySelector('.error-banner[role="alert"]')?.textContent).toContain('Contact missing');
    expect(host.textContent).not.toContain('Ada Lovelace');

    const dismissBtn = Array.from(host.querySelectorAll<HTMLButtonElement>('.error-banner button'))
      .find((b) => b.textContent?.trim() === 'Dismiss');
    dismissBtn?.click();
    fixture.detectChanges();

    expect(host.textContent).not.toContain('Ada Lovelace');
  });
});
