import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { By } from '@angular/platform-browser';
import { CdkTextareaAutosize } from '@angular/cdk/text-field';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { Subject } from 'rxjs';
import { LeadFormComponent } from './lead-form.component';
import { LeadService } from '../lead.service';
import { ContactService } from '@frontend/crm-contacts';
import { OrganizationService } from '@frontend/crm-organizations';
import { ContactDto, LeadDto, OrganizationDto } from '@frontend/shared-models';

@Component({ standalone: true, template: '' })
class RouterStubComponent {}

const ACME = { id: 3, name: 'Acme Corp' } as OrganizationDto;
const GLOBEX = { id: 7, name: 'Globex' } as OrganizationDto;
const ADA = { id: 5, firstName: 'Ada', lastName: 'Lovelace' } as ContactDto;

describe('LeadFormComponent linked records and validation (H-CRM-016, H-CRM-023, H-CRM-034)', () => {
  let fixture: ComponentFixture<LeadFormComponent>;
  let component: LeadFormComponent;
  let leadService: {
    create: ReturnType<typeof vi.fn>;
    update: ReturnType<typeof vi.fn>;
    getById: ReturnType<typeof vi.fn>;
    selectedLead: ReturnType<typeof signal<LeadDto | null>>;
  };

  async function setup(id?: string): Promise<void> {
    const save = new Subject<LeadDto>();
    leadService = {
      create: vi.fn(() => save.asObservable()),
      update: vi.fn(() => save.asObservable()),
      getById: vi.fn(),
      selectedLead: signal<LeadDto | null>(null),
    };
    await TestBed.configureTestingModule({
      imports: [LeadFormComponent],
      providers: [
        provideRouter([
          { path: 'leads/:id', component: RouterStubComponent },
          { path: 'leads', component: RouterStubComponent },
        ]),
        provideNoopAnimations(),
        { provide: LeadService, useValue: leadService },
        { provide: ContactService, useValue: { contacts: signal([ADA]), loading: signal(false), search: vi.fn() } },
        { provide: OrganizationService, useValue: { organizations: signal([ACME, GLOBEX]), loading: signal(false), search: vi.fn() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(LeadFormComponent);
    component = fixture.componentInstance;
    if (id) fixture.componentRef.setInput('id', id);
    fixture.detectChanges();
  }

  const control = (name: string) => component.form.controls[name];
  const input = (name: string): HTMLInputElement =>
    fixture.nativeElement.querySelector(`input[formcontrolname="${name}"]`);

  function loadLinkedLead(): void {
    leadService.selectedLead.set({
      id: 9, title: 'Renewal', status: 'NEW', priority: 'MEDIUM',
      contactId: 5, contactName: 'Ada Lovelace', organizationId: 7, organizationName: 'Globex',
    } as LeadDto);
    fixture.detectChanges();
  }

  it('edit mode shows the linked contact and organization names (H-CRM-034)', async () => {
    await setup('9');
    loadLinkedLead();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(input('contactSearch').value).toBe('Ada Lovelace');
    expect(input('organizationSearch').value).toBe('Globex');
  });

  it('edit mode keeps the linked records when unchanged', async () => {
    await setup('9');
    loadLinkedLead();

    component.onSubmit();

    expect(leadService.update).toHaveBeenCalledWith(9, expect.objectContaining({ contactId: 5, organizationId: 7 }));
  });

  it.each([
    ['Create', undefined],
    ['Update', '9'],
  ])('keeps the %s action and save progress named while the request is pending', async (label, id) => {
    await setup(id);
    control('title').setValue('Lead ready to save');
    fixture.detectChanges();

    const submit: HTMLButtonElement = fixture.nativeElement.querySelector('button[type="submit"]');
    expect(submit.textContent?.trim()).toBe(label);
    expect(submit.disabled).toBe(false);

    submit.click();
    fixture.detectChanges();

    expect(submit.disabled).toBe(true);
    const progress = submit.querySelector('[role="progressbar"]');
    expect([submit.getAttribute('aria-label'), progress?.getAttribute('aria-label')]).toEqual([
      label,
      'Saving lead',
    ]);
  });

  it('typed exact organization and contact names without picking still link them (H-CRM-023)', async () => {
    await setup();
    control('title').setValue('New lead');
    control('organizationSearch').setValue('acme corp');
    control('contactSearch').setValue('Ada Lovelace');

    component.onSubmit();

    expect(leadService.create).toHaveBeenCalledWith(expect.objectContaining({ organizationId: 3, contactId: 5 }));
  });

  it('typed organization text that matches nothing blocks save with a visible message (H-CRM-023)', async () => {
    await setup();
    control('title').setValue('New lead');
    control('organizationSearch').setValue('Initech');

    component.onSubmit();
    fixture.detectChanges();

    expect(leadService.create).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('Pick an organization from the list');
  });

  it('a negative estimated value is rejected in the form (H-CRM-016)', async () => {
    await setup();
    control('title').setValue('New lead');
    control('estimatedValue').setValue(-5);
    control('estimatedValue').markAsTouched();
    fixture.detectChanges();

    expect(component.form.invalid).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Estimated value cannot be negative');
    const submit: HTMLButtonElement = fixture.nativeElement.querySelector('button[type="submit"]');
    expect(submit.disabled).toBe(true);
  });

  // Found by the Jev + Playwright MCP UAT (2026-11-15): the Priority options read "LOW", "MEDIUM",
  // "HIGH", "URGENT" — the raw enum — and the closed select showed "MEDIUM".
  it('shows lead priority in words, not as the raw enum', async () => {
    await setup();
    await fixture.whenStable();
    fixture.detectChanges();
    const shown = (fixture.nativeElement as HTMLElement).querySelector('mat-select[formcontrolname="priority"] .mat-mdc-select-value-text');
    expect(shown?.textContent?.trim()).toBe('Medium');
    expect(component.priorities.map((p) => component.priorityLabel(p))).toEqual(['Low', 'Medium', 'High', 'Urgent']);
  });

  it('zero is a valid estimated value', async () => {
    await setup();
    control('title').setValue('New lead');
    control('estimatedValue').setValue(0);

    expect(component.form.valid).toBe(true);
  });

  it('clearing a linked record submits no link', async () => {
    await setup('9');
    loadLinkedLead();
    component.clearOrg();

    component.onSubmit();

    expect(leadService.update).toHaveBeenCalledWith(9, expect.objectContaining({ organizationId: null, contactId: 5 }));
  });

  it('applies cdkTextareaAutosize with min/max rows to the description textarea', async () => {
    await setup();
    const textareaDe = fixture.debugElement.query(By.directive(CdkTextareaAutosize));
    expect(textareaDe).toBeTruthy();
    const autosize = textareaDe.injector.get(CdkTextareaAutosize);
    expect(autosize.minRows).toBe(3);
    expect(autosize.maxRows).toBe(10);
  });
});

describe('LeadFormComponent stale-record regression (C1)', () => {
  let httpMock: HttpTestingController;
  let leadService: LeadService;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [LeadFormComponent],
      providers: [
        LeadService,
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideNoopAnimations(),
        { provide: ContactService, useValue: { contacts: signal([]), loading: signal(false), search: vi.fn() } },
        { provide: OrganizationService, useValue: { organizations: signal([]), loading: signal(false), search: vi.fn() } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    leadService = TestBed.inject(LeadService);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('does not patch stale lead A into the edit form when loading lead B fails', () => {
    leadService.getById(7);
    httpMock.expectOne('/api/v1/leads/7').flush({
      id: 7,
      uuid: 'u-7',
      title: 'Fresh Lead Alpha',
      status: 'NEW',
      priority: 'HIGH',
      estimatedValue: 9000,
      createdAt: '',
      updatedAt: '',
    });

    const fixture = TestBed.createComponent(LeadFormComponent);
    fixture.componentRef.setInput('id', '999');
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/leads/999').flush(
      { message: 'Lead missing', errorCode: 'LEAD_NOT_FOUND' },
      { status: 404, statusText: 'Not Found' },
    );
    fixture.detectChanges();

    expect(fixture.componentInstance.form.controls['title'].value).toBe('');
    expect(fixture.componentInstance.form.controls['estimatedValue'].value).toBe('');

    fixture.componentInstance.form.controls['title'].setValue('Typed over failed load');
    fixture.detectChanges();
    const submit = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('button[type="submit"]');
    assert.exists(submit);
    expect(submit.disabled).toBe(true);
  });
});
