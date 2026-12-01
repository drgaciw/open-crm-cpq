import {
  ChangeDetectionStrategy,
  Component,
  inject,
  signal,
} from '@angular/core';
import {
  FormBuilder,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatIconModule } from '@angular/material/icon';
import { FormValidators } from '@frontend/shared-utils';
import { finalize } from 'rxjs';
import {
  ADJUSTMENT_TYPE_LABELS,
  ADJUSTMENT_TYPES,
  AdjustmentType,
  OptionCreateRequest,
  ProductOptionGroupDto,
} from '@frontend/shared-models';
import { ProductOptionService } from '../product-option.service';

export interface OptionCreateDialogData {
  groupId: number;
  groupName: string;
  productId: number;
}

function httpErrorMessage(err: unknown, fallback: string): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || fallback;
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

@Component({
  selector: 'cpq-option-create-dialog',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatDialogModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatCheckboxModule,
    MatButtonModule,
    MatProgressSpinnerModule,
    MatIconModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Add option</h2>
    <mat-dialog-content>
      <p class="subtitle">Group: {{ data.groupName }}</p>
      @if (error()) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ error() }}</span>
        </div>
      }
      <form [formGroup]="form" class="create-form" (ngSubmit)="onSubmit()">
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Name</mat-label>
          <input
            matInput
            formControlName="name"
            maxlength="255"
            autocomplete="off"
          />
          @if (form.get('name')?.hasError('required')) {
            <mat-error>Name is required</mat-error>
          }
        </mat-form-field>

        <div class="row">
          <mat-form-field appearance="outline" class="half">
            <mat-label>Price adjustment</mat-label>
            <input
              matInput
              type="number"
              formControlName="priceAdjustment"
              step="0.01"
            />
          </mat-form-field>
          <mat-form-field appearance="outline" class="half">
            <mat-label>Adjustment type</mat-label>
            <mat-select
              formControlName="adjustmentType"
              aria-label="Adjustment type"
            >
              <mat-option [value]="null">—</mat-option>
              @for (t of adjustmentTypes; track t) {
                <mat-option [value]="t">{{ adjustmentTypeLabels[t] ?? t }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        </div>

        <mat-checkbox formControlName="defaultOption">Default option</mat-checkbox>
      </form>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" [disabled]="saving()" (click)="onCancel()">
        Cancel
      </button>
      <button
        mat-raised-button
        color="primary"
        type="button"
        [disabled]="form.invalid || saving()"
        [attr.aria-label]="saving() ? 'Add' : null"
        (click)="onSubmit()"
      >
        @if (saving()) {
          <mat-spinner diameter="20" aria-label="Adding option" />
        } @else {
          Add
        }
      </button>
    </mat-dialog-actions>
  `,
  styles: [
    `
      .subtitle {
        margin: 0 0 8px;
        color: #616161;
        font-size: 0.875rem;
      }
      .create-form {
        display: flex;
        flex-direction: column;
        gap: 8px;
        min-width: min(420px, 90vw);
        padding-top: 4px;
      }
      .full-width {
        width: 100%;
      }
      .row {
        display: flex;
        gap: 12px;
        flex-wrap: wrap;
      }
      .half {
        flex: 1 1 140px;
      }
      .error-banner {
        display: flex;
        align-items: center;
        gap: 8px;
        margin-bottom: 12px;
        padding: 8px 10px;
        border-radius: 8px;
        background: #ffebee;
        color: #c62828;
        font-size: 0.875rem;
      }
    `,
  ],
})
export class OptionCreateDialogComponent {
  private readonly dialogRef = inject(
    MatDialogRef<OptionCreateDialogComponent, ProductOptionGroupDto | null>,
  );
  readonly data = inject<OptionCreateDialogData>(MAT_DIALOG_DATA);
  private readonly fb = inject(FormBuilder);
  private readonly optionService = inject(ProductOptionService);

  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly adjustmentTypes: AdjustmentType[] = [...ADJUSTMENT_TYPES];
  readonly adjustmentTypeLabels: Record<string, string> = ADJUSTMENT_TYPE_LABELS;

  readonly form = this.fb.nonNullable.group({
    name: ['', [FormValidators.requiredTrimmed, Validators.maxLength(255)]],
    priceAdjustment: this.fb.control<number | null>(null),
    adjustmentType: this.fb.control<AdjustmentType | null>(null),
    defaultOption: this.fb.nonNullable.control(false),
  });

  onCancel(): void {
    if (this.saving()) return;
    this.dialogRef.close(null);
  }

  onSubmit(): void {
    if (this.form.invalid || this.saving()) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const request: OptionCreateRequest = {
      productId: this.data.productId,
      name: value.name.trim(),
      defaultOption: value.defaultOption,
      // Backend rejects omitted sortOrder under Jackson creator-binding; always send 0.
      sortOrder: 0,
    };
    if (
      value.priceAdjustment != null &&
      !Number.isNaN(Number(value.priceAdjustment))
    ) {
      request.priceAdjustment = Number(value.priceAdjustment);
    }
    if (value.adjustmentType) {
      request.adjustmentType = value.adjustmentType;
    }

    const previousDisableClose = this.dialogRef.disableClose;
    this.dialogRef.disableClose = true;
    this.error.set(null);
    this.saving.set(true);
    this.form.disable({ emitEvent: false });
    this.optionService.addOption(this.data.groupId, request).pipe(
      finalize(() => {
        this.dialogRef.disableClose = previousDisableClose;
        this.form.enable({ emitEvent: false });
        this.saving.set(false);
      }),
    ).subscribe({
      next: (updated) => {
        this.dialogRef.close(updated);
      },
      error: (err: unknown) => {
        this.error.set(httpErrorMessage(err, 'Failed to add option'));
      },
    });
  }
}
