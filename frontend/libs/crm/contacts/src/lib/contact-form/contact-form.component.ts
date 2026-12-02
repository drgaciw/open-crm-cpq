import { Component, inject, OnInit, input, signal, effect, untracked, ChangeDetectionStrategy, Injector } from '@angular/core';
import { Router } from '@angular/router';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { TextFieldModule } from '@angular/cdk/text-field';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatAutocompleteModule } from '@angular/material/autocomplete';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { finalize } from 'rxjs';
import { ContactService } from '../contact.service';
import { OrganizationService } from '@frontend/crm-organizations';
import { OrganizationDto } from '@frontend/shared-models';
import { displayLookup, FormValidators, resolveLookupId } from '@frontend/shared-utils';
import { PageHeaderComponent } from '@frontend/shared-ui';

@Component({
  selector: 'app-contact-form',
  standalone: true,
  imports: [
    ReactiveFormsModule, TextFieldModule, MatCardModule, MatFormFieldModule, MatInputModule,
    MatButtonModule, MatIconModule, MatAutocompleteModule, MatProgressSpinnerModule,
    PageHeaderComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header [title]="isEditMode ? 'Edit Contact' : 'New Contact'">
      <nav breadcrumb aria-label="Breadcrumb">
        <button mat-button type="button" [disabled]="saving()" (click)="goBack()">
          <mat-icon>arrow_back</mat-icon>
          {{ isEditMode ? 'Contact' : 'Contacts' }}
        </button>
      </nav>
    </app-page-header>

    <mat-card class="crm-form-shell">
      <mat-card-content>
        <form [formGroup]="form" (ngSubmit)="onSubmit()">
          <h3 class="section-title">Personal Information</h3>
          <div class="form-row two-col">
            <mat-form-field appearance="outline">
              <mat-label>First Name</mat-label>
              <input matInput formControlName="firstName">
              @if (form.get('firstName')?.hasError('required')) { <mat-error>Required</mat-error> }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Last Name</mat-label>
              <input matInput formControlName="lastName">
              @if (form.get('lastName')?.hasError('required')) { <mat-error>Required</mat-error> }
            </mat-form-field>
          </div>

          <div class="form-row two-col">
            <mat-form-field appearance="outline">
              <mat-label>Email</mat-label>
              <input matInput formControlName="email" type="email">
              @if (form.get('email')?.hasError('email')) { <mat-error>Invalid email</mat-error> }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Phone</mat-label>
              <input matInput formControlName="phone">
            </mat-form-field>
          </div>

          <h3 class="section-title">Work Information</h3>
          <div class="form-row two-col">
            <mat-form-field appearance="outline">
              <mat-label>Job Title</mat-label>
              <input matInput formControlName="jobTitle" placeholder="e.g. VP of Sales">
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Department</mat-label>
              <input matInput formControlName="department">
            </mat-form-field>
          </div>

          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Organization</mat-label>
              <input matInput formControlName="organizationSearch"
                     [matAutocomplete]="orgAuto"
                     (input)="searchOrgs($event)">
              <mat-autocomplete #orgAuto="matAutocomplete"
                                [displayWith]="displayOrg"
                                (optionSelected)="onOrgSelected($event.option.value)">
                @for (org of filteredOrgs(); track org.id) {
                  <mat-option [value]="org">{{ org.name }}</mat-option>
                }
              </mat-autocomplete>
              @if (form.get('organizationSearch')?.hasError('orgNotPicked')) {
                <mat-error>Pick an organization from the list, or clear the field.</mat-error>
              }
            </mat-form-field>
          </div>

          <h3 class="section-title">Additional</h3>
          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Notes</mat-label>
              <textarea matInput formControlName="notes" cdkTextareaAutosize cdkAutosizeMinRows="3" cdkAutosizeMaxRows="10"></textarea>
            </mat-form-field>
          </div>

          <div class="form-actions">
            <button mat-button type="button" [disabled]="saving()" (click)="goBack()">Cancel</button>
            <button mat-raised-button color="primary" type="submit" [disabled]="form.invalid || saving() || isEditLoadBlocked()"
                    [attr.aria-label]="saving() ? (isEditMode ? 'Update' : 'Create') : null">
              @if (saving()) { <mat-spinner diameter="20" aria-label="Saving contact"></mat-spinner> }
              @else { {{ isEditMode ? 'Update' : 'Create' }} }
            </button>
          </div>
        </form>
      </mat-card-content>
    </mat-card>
  `,
  styles: [`
    :host { display: block; }
  `],
})
export class ContactFormComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly contactService = inject(ContactService);
  private readonly orgService = inject(OrganizationService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);

  id = input<string>();
  form!: FormGroup;
  isEditMode = false;
  /** Signal so OnPush refreshes after async HTTP error (chaos: offline/500). */
  saving = signal(false);
  selectedOrgId: number | null = null;
  /** Name of the organization behind selectedOrgId, so edited text can be told apart from it. */
  private selectedOrgName: string | null = null;
  filteredOrgs = signal<OrganizationDto[]>([]);

  constructor() {
    // F1: effect() created once in constructor to reactively update filteredOrgs
    effect(() => {
      const orgs = this.orgService.organizations();
      if (orgs.length > 0 || !this.orgService.loading()) {
        this.filteredOrgs.set(orgs);
      }
    });
  }

  ngOnInit(): void {
    this.form = this.fb.group({
      firstName: ['', FormValidators.requiredTrimmed],
      lastName: ['', FormValidators.requiredTrimmed],
      email: ['', Validators.email],
      phone: [''],
      jobTitle: [''],
      department: [''],
      organizationSearch: [''],
      notes: [''],
    });

    const idVal = this.id();
    if (idVal) {
      this.isEditMode = true;
      let lastRequestedId: string | null = null;
      effect(() => {
        const currentId = this.id();
        if (!currentId) return;
        untracked(() => {
          if (lastRequestedId !== null && lastRequestedId !== currentId) {
            this.resetEditState();
          }
          lastRequestedId = currentId;
          this.contactService.getById(Number(currentId));
        });
      }, { injector: this.injector });
      effect(() => {
        const currentId = this.id();
        const c = this.contactService.selectedContact();
        if (c && currentId && c.id === Number(currentId) && !this.contactService.error?.()) {
          this.form.patchValue({
            firstName: c.firstName, lastName: c.lastName,
            email: c.email, phone: c.phone, jobTitle: c.jobTitle,
            department: c.department, notes: c.notes,
            organizationSearch: c.organizationName ?? '',
          });
          if (c.organizationId) {
            this.selectedOrgId = c.organizationId;
            this.selectedOrgName = c.organizationName ?? null;
          }
        }
      }, { injector: this.injector });
    }
  }

  isEditLoadBlocked(): boolean {
    return this.isEditMode && Boolean(this.contactService.loading?.() || this.contactService.error?.());
  }

  private resetEditState(): void {
    this.selectedOrgId = null;
    this.selectedOrgName = null;
    this.form.reset({
      firstName: '',
      lastName: '',
      email: '',
      phone: '',
      jobTitle: '',
      department: '',
      organizationSearch: '',
      notes: '',
    });
  }

  searchOrgs(event: Event): void {
    const q = (event.target as HTMLInputElement).value;
    if (q.length >= 2) {
      this.orgService.search(q);
    }
  }

  /** The control holds an OrganizationDto once picked, but a plain name when patched or typed (H-CRM-033). */
  readonly displayOrg = displayLookup<OrganizationDto>((org) => org.name ?? '');

  onOrgSelected(org: OrganizationDto): void {
    this.selectedOrgId = org.id;
    this.selectedOrgName = org.name;
    this.form.get('organizationSearch')?.setErrors(null);
  }

  onSubmit(): void {
    if (this.form.invalid || this.saving()) return;
    // H-CRM-022: typed-but-not-picked text is resolved or blocked, never silently dropped.
    const org = resolveLookupId(
      this.form.value.organizationSearch,
      this.selectedOrgId === null ? null : { id: this.selectedOrgId, label: this.selectedOrgName },
      this.filteredOrgs(),
      (o) => o.name ?? '',
    );
    if (!org.ok) {
      const control = this.form.get('organizationSearch');
      control?.setErrors({ orgNotPicked: true });
      control?.markAsTouched();
      return;
    }
    const { organizationSearch, email, phone, jobTitle, department, notes, ...rest } =
      this.form.value;
    const data = {
      ...rest,
      email: email?.trim() ? email.trim() : undefined,
      phone: phone?.trim() ? phone.trim() : undefined,
      jobTitle: jobTitle?.trim() ? jobTitle.trim() : undefined,
      department: department?.trim() ? department.trim() : undefined,
      notes: notes?.trim() ? notes.trim() : undefined,
      ...(org.id != null ? { organizationId: org.id } : {}),
      primary: false,
    };

    const editId = this.isEditMode ? this.id() : undefined;
    const request = editId
      ? this.contactService.update(Number(editId), data)
      : this.contactService.create(data);
    this.saving.set(true);
    this.form.disable({ emitEvent: false });
    request.pipe(finalize(() => {
      this.form.enable({ emitEvent: false });
      this.saving.set(false);
    })).subscribe({
      next: (contact) => this.router.navigate(['/contacts', editId ?? contact.id]),
      error: () => undefined,
    });
  }

  goBack(): void {
    if (this.saving()) return;
    const idVal = this.id();
    this.router.navigate(this.isEditMode && idVal ? ['/contacts', idVal] : ['/contacts']);
  }
}
