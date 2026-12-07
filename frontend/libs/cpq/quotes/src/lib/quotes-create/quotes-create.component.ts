import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import {
  FormBuilder,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { QuoteCreateRequest } from '@frontend/shared-models';
import { PageHeaderComponent } from '@frontend/shared-ui';
import { QuoteService } from '../quote.service';

function httpErrorMessage(err: unknown): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || 'An error occurred';
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

/**
 * New quote form (UI-CRM-SLDS §5.3 / §5.6): page-variant `PageHeaderComponent` with a breadcrumb
 * back to Quotes, and the shared `.crm-form-shell` card (section titles, form rows, sticky
 * actions bar) used by the CRM create / edit forms.
 */
@Component({
  selector: 'cpq-quotes-create',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    PageHeaderComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header variant="page" title="New Quote">
      <nav breadcrumb aria-label="Breadcrumb">
        <!-- Accessible name stays "Go back": browser UAT (quotes.create.go-back) clicks it by that name. -->
        <button mat-button type="button" (click)="goBack()" aria-label="Go back">
          <mat-icon>arrow_back</mat-icon>
          Quotes
        </button>
      </nav>
    </app-page-header>

    @if (error(); as err) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>{{ err }}</span>
        <button mat-button type="button" (click)="clearError()">Dismiss</button>
      </div>
    }

    <mat-card class="crm-form-shell">
      <mat-card-content>
        <form [formGroup]="form" (ngSubmit)="onSubmit()">
          <h3 class="section-title">Quote Information</h3>
          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Name</mat-label>
              <input matInput formControlName="name" autocomplete="off" />
              @if ((form.controls.name.hasError('required') || form.controls.name.hasError('pattern')) &&
                form.controls.name.touched) {
                <mat-error>Name is required</mat-error>
              }
            </mat-form-field>
          </div>

          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Customer external ID</mat-label>
              <input matInput formControlName="customerExternalId" autocomplete="off" />
              @if (
                (form.controls.customerExternalId.hasError('required') ||
                  form.controls.customerExternalId.hasError('pattern')) &&
                form.controls.customerExternalId.touched
              ) {
                <mat-error>Customer external ID is required</mat-error>
              }
            </mat-form-field>
          </div>

          <h3 class="section-title">Commercial Terms</h3>
          <div class="form-row two-col">
            <mat-form-field appearance="outline">
              <mat-label>Currency</mat-label>
              <input
                matInput
                formControlName="currency"
                maxlength="3"
                placeholder="USD"
                autocomplete="off"
              />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Duration (months)</mat-label>
              <input matInput type="number" formControlName="durationInMonths" min="1" />
            </mat-form-field>
          </div>

          <div class="form-row">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Deal type</mat-label>
              <input matInput value="New" readonly />
            </mat-form-field>
          </div>

          <h3 class="section-title">Opportunity</h3>
          <div class="form-row two-col">
            <mat-form-field appearance="outline">
              <mat-label>Deal external ID</mat-label>
              <input matInput formControlName="dealExternalId" autocomplete="off" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Region</mat-label>
              <input
                matInput
                formControlName="region"
                maxlength="20"
                placeholder="NA"
                autocomplete="off"
              />
            </mat-form-field>
          </div>

          <div class="form-actions">
            <button mat-button type="button" (click)="goBack()" [disabled]="saving()">
              Cancel
            </button>
            <button
              mat-flat-button
              type="submit"
              [disabled]="form.invalid || saving()"
              [attr.aria-label]="saving() ? 'Create quote' : null"
            >
              @if (saving()) {
                <mat-spinner diameter="20" aria-label="Creating quote" />
              } @else {
                Create quote
              }
            </button>
          </div>
        </form>
      </mat-card-content>
    </mat-card>
  `,
  styles: [
    `
      :host {
        display: block;
      }

      .error-banner {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        max-width: 800px;
        margin: 0 0 var(--crm-space-lg, 16px);
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }

      @media (max-width: 767.98px) {
        .form-row.two-col {
          flex-direction: column;
          gap: 0;
        }
      }
    `,
  ],
})
export class QuotesCreateComponent {
  private readonly fb = inject(FormBuilder);
  private readonly quoteService = inject(QuoteService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly saving = signal(false);
  readonly error = signal<string | null>(null);

  readonly form = this.fb.nonNullable.group({
    name: ['', [Validators.required, Validators.pattern(/\S/)]],
    customerExternalId: ['', [Validators.required, Validators.pattern(/\S/)]],
    currency: [''],
    durationInMonths: [null as number | null],
    dealExternalId: [''],
    region: [''],
  });

  onSubmit(): void {
    if (this.form.invalid || this.saving()) {
      this.form.markAllAsTouched();
      return;
    }

    this.saving.set(true);
    this.error.set(null);

    this.quoteService.create(this.toRequest())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (quote) => {
          void this.router.navigate(['/quotes', quote.id]);
        },
        error: (err) => {
          this.saving.set(false);
          this.error.set(httpErrorMessage(err));
        },
      });
  }

  goBack(): void {
    void this.router.navigate(['/quotes']);
  }

  clearError(): void {
    this.error.set(null);
  }

  private toRequest(): QuoteCreateRequest {
    const raw = this.form.getRawValue();
    const request: QuoteCreateRequest = {
      name: raw.name.trim(),
      customerExternalId: raw.customerExternalId.trim(),
    };
    const currency = raw.currency.trim();
    if (currency) {
      request.currency = currency;
    }
    const dealExternalId = raw.dealExternalId.trim();
    if (dealExternalId) {
      request.dealExternalId = dealExternalId;
    }
    const region = raw.region.trim();
    if (region) {
      request.region = region;
    }
    if (raw.durationInMonths != null && Number.isFinite(raw.durationInMonths)) {
      request.durationInMonths = Number(raw.durationInMonths);
    }
    return request;
  }
}
