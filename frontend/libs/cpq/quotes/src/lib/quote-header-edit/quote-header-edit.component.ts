import { TextFieldModule } from '@angular/cdk/text-field';
import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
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
import { MatSelectModule } from '@angular/material/select';
import { MatSnackBar } from '@angular/material/snack-bar';
import { QuoteDto, QuoteUpdateRequest } from '@frontend/shared-models';
import { FormValidators } from '@frontend/shared-utils';
import { QuoteService } from '../quote.service';

function toDateInput(value: string | undefined | null): string {
  if (!value) {
    return '';
  }
  return value.length >= 10 ? value.slice(0, 10) : value;
}

/**
 * Prefer message; append errorCode (e.g. QUOTE_NOT_EDITABLE) when present.
 * Handles HttpErrorResponse body and ApiError from apiResponseInterceptor.
 */
export function quoteHeaderHttpErrorMessage(err: unknown): string {
  const e = err as {
    error?: { message?: string; errorCode?: string };
    message?: string;
    errorCode?: string;
  } | null;
  const message = e?.error?.message || e?.message || 'An error occurred';
  const code = e?.error?.errorCode || e?.errorCode;
  if (code && !message.includes(code)) {
    // H-CPQ-Q-004: same "message [CODE]" format as the page and the rest of the app.
    return `${message} [${code}]`;
  }
  return message;
}

/**
 * Inline panel for editing quote header fields matching QuoteUpdateRequest.
 * Visible Edit/Save when {@link editable} (DRAFT|REJECTED). Does not send
 * customerExternalId / dealType / status / money fields.
 */
@Component({
  selector: 'cpq-quote-header-edit',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    TextFieldModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="header-edit-card">
      <mat-card-header>
        <mat-card-title>Quote header</mat-card-title>
        <div class="header-actions">
          @if (editable()) {
            @if (!editing()) {
              <button
                mat-stroked-button
                type="button"
                (click)="startEdit()"
                [disabled]="saving()"
              >
                <mat-icon>edit</mat-icon>
                Edit
              </button>
            } @else {
              <button
                mat-button
                type="button"
                (click)="cancelEdit()"
                [disabled]="saving()"
              >
                Cancel
              </button>
              <button
                mat-flat-button
                type="button"
                (click)="onSave()"
                [disabled]="form.invalid || saving()"
              >
                @if (saving()) {
                  <mat-spinner diameter="20" />
                } @else {
                  <span>
                    <mat-icon>save</mat-icon>
                    Save
                  </span>
                }
              </button>
            }
          }
        </div>
      </mat-card-header>

      <mat-card-content>
        @if (error(); as err) {
          <div class="error-banner" role="alert">
            <mat-icon>error_outline</mat-icon>
            <span>{{ err }}</span>
            <button mat-button type="button" (click)="clearError()">Dismiss</button>
          </div>
        }

        @if (editing() && editable()) {
          <form class="edit-form" [formGroup]="form" (ngSubmit)="onSave()">
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Name</mat-label>
              <input matInput formControlName="name" maxlength="255" autocomplete="off" />
              @if (form.controls.name.hasError('required') && form.controls.name.touched) {
                <mat-error>Name is required</mat-error>
              }
              @if (form.controls.name.hasError('maxlength')) {
                <mat-error>Name must be at most 255 characters</mat-error>
              }
            </mat-form-field>

            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Description</mat-label>
              <textarea
                matInput
                formControlName="description"
                cdkTextareaAutosize
                cdkAutosizeMinRows="3"
                cdkAutosizeMaxRows="10"
              ></textarea>
            </mat-form-field>

            <div class="row">
              <mat-form-field appearance="outline" class="half">
                <mat-label>Deal external ID</mat-label>
                <input matInput formControlName="dealExternalId" autocomplete="off" />
              </mat-form-field>
              <mat-form-field appearance="outline" class="half">
                <mat-label>Subscription type</mat-label>
                <!-- H-CPQ-Q-009: the API only accepts these values; free text answered HTTP 409. -->
                <mat-select formControlName="subscriptionType">
                  <mat-option value="">—</mat-option>
                  @for (t of subscriptionTypes; track t.value) {
                    <mat-option [value]="t.value">{{ t.label }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
            </div>

            <div class="row">
              <mat-form-field appearance="outline" class="half">
                <mat-label>Currency</mat-label>
                <input
                  matInput
                  formControlName="currency"
                  maxlength="3"
                  placeholder="USD"
                  autocomplete="off"
                />
                @if (form.controls.currency.hasError('maxlength')) {
                  <mat-error>Currency must be 3 characters</mat-error>
                }
              </mat-form-field>
              <mat-form-field appearance="outline" class="half">
                <mat-label>Region</mat-label>
                <input
                  matInput
                  formControlName="region"
                  maxlength="20"
                  placeholder="NA"
                  autocomplete="off"
                />
                @if (form.controls.region.hasError('maxlength')) {
                  <mat-error>Region must be at most 20 characters</mat-error>
                }
              </mat-form-field>
            </div>

            <div class="row">
              <mat-form-field appearance="outline" class="half">
                <mat-label>Duration (months)</mat-label>
                <input matInput type="number" formControlName="durationInMonths" min="1" />
              </mat-form-field>
              <mat-form-field appearance="outline" class="half">
                <mat-label>Start date</mat-label>
                <input matInput type="date" formControlName="startDate" />
              </mat-form-field>
            </div>

            <div class="row">
              <mat-form-field appearance="outline" class="half">
                <mat-label>End date</mat-label>
                <input matInput type="date" formControlName="endDate" />
              </mat-form-field>
              <mat-form-field appearance="outline" class="half">
                <mat-label>Notes</mat-label>
                <input matInput formControlName="notes" autocomplete="off" />
              </mat-form-field>
            </div>
          </form>
        } @else {
          <p class="hint">
            @if (editable()) {
              Edit header fields (name, dates, region, notes). Customer, deal type, status, and
              totals are not editable here.
            } @else {
              Header edit is available only for DRAFT or REJECTED quotes.
            }
          </p>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: [
    `
      .header-edit-card {
        margin-top: 0;
      }

      mat-card-header {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        justify-content: space-between;
        gap: var(--crm-space-sm, 8px);
      }

      .header-actions {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
        margin-left: auto;
      }

      .error-banner {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        margin: var(--crm-space-md, 12px) 0;
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }

      /* Form rows per the form shell (§5.6): md(12) gap between fields, sm(8) between rows. */
      .edit-form {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-sm, 8px);
        margin-top: var(--crm-space-md, 12px);
      }

      .full-width {
        width: 100%;
      }

      .row {
        display: flex;
        gap: var(--crm-space-md, 12px);
        flex-wrap: wrap;
      }

      .half {
        flex: 1 1 180px;
      }

      .hint {
        margin: var(--crm-space-md, 12px) 0 0;
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-muted, #5c5c5c);
        line-height: 1.5;
      }

      @media (max-width: 767.98px) {
        .row {
          flex-direction: column;
          gap: 0;
        }
      }
    `,
  ],
})
export class QuoteHeaderEditComponent {
  /** chk_quotes_subscription_type: SAAS, ONPREM or HYBRID (or none). */
  readonly subscriptionTypes = [
    { value: 'SAAS', label: 'SaaS' },
    { value: 'ONPREM', label: 'On-premises' },
    { value: 'HYBRID', label: 'Hybrid' },
  ] as const;
  private readonly fb = inject(FormBuilder);
  private readonly quoteService = inject(QuoteService);
  private readonly snackBar = inject(MatSnackBar);
  private datesAtEditStart = { startDate: '', endDate: '' };
  private optionalTextAtEditStart = { description: '', notes: '' };

  /** Quote whose header is being edited. */
  readonly quote = input.required<QuoteDto>();
  /** True when status is DRAFT or REJECTED (parent `canEditLines`). */
  readonly editable = input(false);

  /** Emitted after successful PUT + parent should refresh UI. */
  readonly saved = output<QuoteDto>();

  readonly editing = signal(false);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);

  readonly form = this.fb.nonNullable.group({
    name: ['', [FormValidators.requiredTrimmed, Validators.maxLength(255)]],
    description: [''],
    dealExternalId: [''],
    subscriptionType: [''],
    currency: ['', [Validators.maxLength(3)]],
    region: ['', [Validators.maxLength(20)]],
    durationInMonths: [null as number | null],
    startDate: [''],
    endDate: [''],
    notes: [''],
  });

  /** Exit edit mode when quote becomes non-editable (e.g. after submit). */
  private readonly syncEditable = effect(() => {
    const canEdit = this.editable();
    untracked(() => {
      if (!canEdit && this.editing()) {
        this.editing.set(false);
        this.error.set(null);
      }
    });
  });

  startEdit(): void {
    if (!this.editable() || this.saving()) {
      return;
    }
    this.patchFromQuote(this.quote());
    this.error.set(null);
    this.editing.set(true);
  }

  cancelEdit(): void {
    if (this.saving()) {
      return;
    }
    this.editing.set(false);
    this.error.set(null);
  }

  clearError(): void {
    this.error.set(null);
  }

  onSave(): void {
    if (!this.editable() || this.form.invalid || this.saving()) {
      this.form.markAllAsTouched();
      return;
    }
    const { id, dealType, status, targetSubscriptionNumber, continuationOperation } = this.quote();
    const request = this.toRequest();
    if ((request.clearStartDate || request.clearEndDate) &&
        (dealType !== 'NEW' || targetSubscriptionNumber != null || continuationOperation != null ||
         (status !== 'DRAFT' && status !== 'REJECTED'))) {
      this.error.set('Quote dates can only be cleared on new draft or rejected quotes.');
      return;
    }

    this.saving.set(true);
    this.error.set(null);
    this.quoteService.update(id, request).subscribe({
      next: (updated) => {
        this.saving.set(false);
        if ((request.clearStartDate && updated.startDate) || (request.clearEndDate && updated.endDate)) {
          this.error.set('The server kept a date you cleared. Reload the quote before retrying.');
          return;
        }
        this.editing.set(false);
        this.saved.emit(updated);
        this.snackBar.open('Quote saved', 'Dismiss', { duration: 3000 });
        this.quoteService.getById(id);
      },
      error: (err) => {
        this.saving.set(false);
        this.error.set(quoteHeaderHttpErrorMessage(err));
      },
    });
  }

  private patchFromQuote(q: QuoteDto): void {
    this.datesAtEditStart = {
      startDate: toDateInput(q.startDate),
      endDate: toDateInput(q.endDate),
    };
    this.optionalTextAtEditStart = { description: q.description ?? '', notes: q.notes ?? '' };
    this.form.setValue({
      name: q.name ?? '',
      description: this.optionalTextAtEditStart.description,
      dealExternalId: q.dealExternalId ?? '',
      subscriptionType: q.subscriptionType ?? '',
      currency: q.currency ?? '',
      region: q.region ?? '',
      durationInMonths: q.durationInMonths ?? null,
      ...this.datesAtEditStart,
      notes: this.optionalTextAtEditStart.notes,
    });
  }

  private toRequest(): QuoteUpdateRequest {
    const raw = this.form.getRawValue();
    const request: QuoteUpdateRequest = {
      name: raw.name.trim(),
    };
    const initialText = this.optionalTextAtEditStart;
    const description = raw.description.trim();
    if (description || (initialText.description !== '' && raw.description !== initialText.description)) {
      request.description = description;
    }
    const dealExternalId = raw.dealExternalId.trim();
    if (dealExternalId) {
      request.dealExternalId = dealExternalId;
    }
    const subscriptionType = raw.subscriptionType.trim();
    if (subscriptionType) {
      request.subscriptionType = subscriptionType;
    }
    const currency = raw.currency.trim();
    if (currency) {
      request.currency = currency.toUpperCase();
    }
    const region = raw.region.trim();
    if (region) {
      request.region = region;
    }
    if (raw.durationInMonths != null && Number.isFinite(raw.durationInMonths)) {
      request.durationInMonths = Number(raw.durationInMonths);
    }
    if (raw.startDate) {
      request.startDate = raw.startDate;
    } else if (this.datesAtEditStart.startDate) {
      request.clearStartDate = true;
    }
    if (raw.endDate) {
      request.endDate = raw.endDate;
    } else if (this.datesAtEditStart.endDate) {
      request.clearEndDate = true;
    }
    const notes = raw.notes.trim();
    if (notes || (initialText.notes !== '' && raw.notes !== initialText.notes)) {
      request.notes = notes;
    }
    return request;
  }
}
