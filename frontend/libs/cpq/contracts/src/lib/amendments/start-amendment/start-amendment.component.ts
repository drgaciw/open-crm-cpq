import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import {
  FormArray,
  FormBuilder,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { PageHeaderComponent } from '@frontend/shared-ui';
import {
  ALLOWED_SIGNATURE_POLICIES,
  AmendmentActionCode,
  AmendmentApiError,
  AmendmentBusinessCategory,
  AmendmentSignaturePolicy,
  CreateAmendmentLineRequest,
  CreateAmendmentRequest,
} from '../lifecycle-amendment.models';
import {
  LifecycleAmendmentService,
  extractAmendmentError,
  generateIdempotencyKey,
} from '../lifecycle-amendment.service';

interface AmendmentLineFormGroup {
  changeLineRef: FormControl<string>;
  action: FormControl<AmendmentActionCode>;
  targetSubscriptionId: FormControl<string>;
  sourceAcceptedLineUuid: FormControl<string>;
  observedCommercialRevision: FormControl<number>;
  startQty: FormControl<string>;
  deltaQty: FormControl<string>;
  endQty: FormControl<string>;
  effectiveFrom: FormControl<string>;
  effectiveTo: FormControl<string>;
}

const ISO_DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/;
const DECIMAL_PATTERN = /^-?\d+(?:\.\d{1,4})?$/;
const NON_NEGATIVE_DECIMAL_PATTERN = /^\d+(?:\.\d{1,4})?$/;

function todayIso(): string {
  return new Date().toISOString().slice(0, 10);
}

/**
 * DRG-537 amend-first Start Amendment form (`/contracts/:id/amendments/new`).
 *
 * - Intent is fixed to `AMEND`. DEC-018 adopted OQ-548 (backend allows `AMEND` and `RENEW`), but this UI stays
 *   amend-only (OQ-537-4).
 * - No price inputs or pricing call here; continuation evaluate still returns every line `UNBOUND` (DRG-974).
 * - Signature policy defaults to `CLICK_THROUGH` with only `CLICK_THROUGH` and `NOT_REQUIRED` selectable (OQ-537-8).
 * - Preserves a stable `Idempotency-Key` across retries of the same payload and regenerates on form edits.
 */
@Component({
  selector: 'cpq-start-amendment',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    PageHeaderComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header
      title="Start Amendment"
      [subtitle]="headerSubtitle()"
    >
      <div actions>
        <button mat-stroked-button type="button" (click)="cancel()">
          <mat-icon aria-hidden="true">arrow_back</mat-icon>
          Back to amendments
        </button>
      </div>
    </app-page-header>

    <section class="scope-notice" role="note" data-testid="amend-first-notice">
      <mat-icon aria-hidden="true">info</mat-icon>
      <p>
        <strong>Amend-first workflow (intent: AMEND).</strong>
        Renewals are not available on this screen, and amendment lines are not priced here.
        Commercial Opportunities remain linked through the owning quote.
      </p>
    </section>

    @if (error(); as err) {
      <div class="error-banner" role="alert" data-testid="start-amendment-error">
        <mat-icon aria-hidden="true">error_outline</mat-icon>
        <div class="error-copy">
          @if (err.errorCode) {
            <strong>{{ err.errorCode }}</strong>
          }
          <span>{{ err.message }}</span>
        </div>
      </div>
    }

    <form class="amendment-form" [formGroup]="form" (ngSubmit)="submit()" novalidate>
      <mat-card appearance="outlined" class="form-card">
        <mat-card-header>
          <mat-card-title>Amendment header</mat-card-title>
        </mat-card-header>
        <mat-card-content class="header-grid">
          <mat-form-field appearance="outline">
            <mat-label>Intent</mat-label>
            <input matInput [value]="'AMEND'" readonly data-testid="amendment-intent-input" />
            <mat-hint>Fixed to AMEND in this slice</mat-hint>
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Signature policy</mat-label>
            <mat-select formControlName="signaturePolicy" data-testid="signature-policy-select">
              @for (policy of signaturePolicies; track policy.value) {
                <mat-option [value]="policy.value">{{ policy.label }}</mat-option>
              }
            </mat-select>
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Currency</mat-label>
            <input matInput formControlName="currency" maxlength="3" data-testid="currency-input" />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Action date</mat-label>
            <input matInput formControlName="actionDate" placeholder="YYYY-MM-DD" data-testid="action-date-input" />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Contract effective date</mat-label>
            <input
              matInput
              formControlName="contractEffectiveDate"
              placeholder="YYYY-MM-DD"
              data-testid="contract-effective-date-input"
            />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Target quote ID (UUID)</mat-label>
            <input matInput formControlName="targetQuoteId" data-testid="target-quote-id-input" />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Lifecycle change ID (UUID)</mat-label>
            <input matInput formControlName="lifecycleChangeId" data-testid="lifecycle-change-id-input" />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Inputs snapshot ref</mat-label>
            <input matInput formControlName="inputsSnapshotRef" data-testid="inputs-snapshot-ref-input" />
          </mat-form-field>
        </mat-card-content>
      </mat-card>

      <mat-card appearance="outlined" class="form-card">
        <mat-card-header class="lines-header">
          <mat-card-title>Amendment lines ({{ linesArray.length }})</mat-card-title>
          <button
            mat-stroked-button
            type="button"
            data-testid="add-amendment-line-btn"
            (click)="addLine()"
          >
            <mat-icon aria-hidden="true">add</mat-icon>
            Add line
          </button>
        </mat-card-header>

        <mat-card-content formArrayName="lines" class="lines-list">
          @for (lineCtrl of lineControls(); track lineCtrl; let idx = $index) {
            <div class="line-row" [formGroupName]="idx" [attr.data-testid]="'amendment-line-' + idx">
              <div class="line-row-header">
                <span class="line-label">Line {{ idx + 1 }}</span>
                <button
                  mat-button
                  color="warn"
                  type="button"
                  [disabled]="linesArray.length <= 1"
                  [attr.data-testid]="'remove-amendment-line-' + idx"
                  (click)="removeLine(idx)"
                >
                  <mat-icon aria-hidden="true">delete_outline</mat-icon>
                  Remove line
                </button>
              </div>

              <div class="line-grid">
                <mat-form-field appearance="outline">
                  <mat-label>Action</mat-label>
                  <mat-select formControlName="action" [attr.data-testid]="'line-action-' + idx">
                    @for (action of allowedActions; track action) {
                      <mat-option [value]="action">{{ action }}</mat-option>
                    }
                  </mat-select>
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Target subscription ID (UUID)</mat-label>
                  <input
                    matInput
                    formControlName="targetSubscriptionId"
                    [attr.data-testid]="'line-subscription-' + idx"
                  />
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Source accepted line UUID</mat-label>
                  <input
                    matInput
                    formControlName="sourceAcceptedLineUuid"
                    [attr.data-testid]="'line-source-uuid-' + idx"
                  />
                  <mat-hint>Required for UPDATE and REMOVE</mat-hint>
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Observed revision</mat-label>
                  <input
                    matInput
                    type="number"
                    formControlName="observedCommercialRevision"
                    [attr.data-testid]="'line-revision-' + idx"
                  />
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Start qty</mat-label>
                  <input matInput formControlName="startQty" [attr.data-testid]="'line-start-qty-' + idx" />
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Delta qty</mat-label>
                  <input matInput formControlName="deltaQty" [attr.data-testid]="'line-delta-qty-' + idx" />
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>End qty</mat-label>
                  <input matInput formControlName="endQty" [attr.data-testid]="'line-end-qty-' + idx" />
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Effective from</mat-label>
                  <input
                    matInput
                    formControlName="effectiveFrom"
                    placeholder="YYYY-MM-DD"
                    [attr.data-testid]="'line-effective-from-' + idx"
                  />
                </mat-form-field>

                <mat-form-field appearance="outline">
                  <mat-label>Effective to</mat-label>
                  <input
                    matInput
                    formControlName="effectiveTo"
                    placeholder="YYYY-MM-DD"
                    [attr.data-testid]="'line-effective-to-' + idx"
                  />
                </mat-form-field>
              </div>
            </div>
          }
        </mat-card-content>
      </mat-card>

      <div class="form-actions">
        <button mat-stroked-button type="button" (click)="cancel()">Cancel</button>
        <button
          mat-flat-button
          color="primary"
          type="submit"
          data-testid="create-amendment-submit"
          [disabled]="submitting()"
        >
          {{ submitting() ? 'Creating amendment…' : 'Create amendment' }}
        </button>
      </div>
    </form>
  `,
  styles: [
    `
      .scope-notice {
        display: flex;
        align-items: flex-start;
        gap: 10px;
        margin: 0 32px 16px;
        padding: 12px 16px;
        border-radius: 8px;
        background: var(--crm-color-info-container, #e3f2fd);
        color: var(--crm-color-ink, #181818);
      }
      .scope-notice p {
        margin: 0;
        font-size: 13px;
        line-height: 1.5;
      }
      .error-banner {
        display: flex;
        align-items: center;
        gap: 8px;
        margin: 0 32px 16px;
        padding: 12px 16px;
        border-radius: 8px;
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }
      .error-copy {
        display: flex;
        flex-wrap: wrap;
        gap: 6px;
      }
      .amendment-form {
        display: flex;
        flex-direction: column;
        gap: 16px;
        margin: 0 32px 32px;
      }
      .header-grid,
      .line-grid {
        display: grid;
        grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
        gap: 12px 16px;
        padding-top: 12px;
      }
      .lines-header {
        display: flex;
        justify-content: space-between;
        align-items: center;
      }
      .lines-list {
        display: flex;
        flex-direction: column;
        gap: 16px;
      }
      .line-row {
        padding: 12px 16px;
        border-radius: 8px;
        border: 1px solid var(--mat-sys-outline-variant, #ddd);
      }
      .line-row-header {
        display: flex;
        justify-content: space-between;
        align-items: center;
      }
      .line-label {
        font-weight: 600;
        font-size: 14px;
      }
      .form-actions {
        display: flex;
        justify-content: flex-end;
        gap: 12px;
      }
    `,
  ],
})
export class StartAmendmentComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly service = inject(LifecycleAmendmentService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly signaturePolicies = ALLOWED_SIGNATURE_POLICIES;
  readonly allowedActions: readonly AmendmentActionCode[] = ['UPDATE', 'ADD', 'REMOVE'];

  readonly contractId = signal<string>('');
  readonly submitting = signal(false);
  readonly error = signal<AmendmentApiError | null>(null);
  private readonly lineCount = signal(1);
  private activeIdempotencyKey: string | null = null;
  private cachedSubmission: { idempotencyKey: string; payload: CreateAmendmentRequest } | null =
    null;

  readonly form = this.fb.group({
    signaturePolicy: this.fb.nonNullable.control<AmendmentSignaturePolicy>('CLICK_THROUGH', [
      Validators.required,
    ]),
    currency: this.fb.nonNullable.control('USD', [
      Validators.required,
      Validators.minLength(3),
      Validators.maxLength(3),
    ]),
    actionDate: this.fb.nonNullable.control(todayIso(), [
      Validators.required,
      Validators.pattern(ISO_DATE_PATTERN),
    ]),
    contractEffectiveDate: this.fb.nonNullable.control(todayIso(), [
      Validators.required,
      Validators.pattern(ISO_DATE_PATTERN),
    ]),
    targetQuoteId: this.fb.nonNullable.control(generateIdempotencyKey(), [Validators.required]),
    lifecycleChangeId: this.fb.nonNullable.control(generateIdempotencyKey(), [Validators.required]),
    inputsSnapshotRef: this.fb.nonNullable.control('ui-amendment-draft', [Validators.required]),
    lines: this.fb.array<FormGroup<AmendmentLineFormGroup>>([this.buildLineGroup()]),
  });

  readonly headerSubtitle = computed(() =>
    this.contractId()
      ? `Contract ${this.contractId()} · Amend-first draft`
      : 'Amend-first draft',
  );

  readonly lineControls = computed(() => {
    this.lineCount();
    return this.linesArray.controls;
  });

  get linesArray(): FormArray<FormGroup<AmendmentLineFormGroup>> {
    return this.form.controls.lines;
  }

  ngOnInit(): void {
    this.contractId.set(this.route.snapshot.paramMap.get('id') ?? '');
    this.form.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      this.activeIdempotencyKey = null;
      this.cachedSubmission = null;
    });
  }

  addLine(): void {
    this.linesArray.push(this.buildLineGroup('ADD'));
    this.lineCount.set(this.linesArray.length);
    this.activeIdempotencyKey = null;
    this.cachedSubmission = null;
  }

  removeLine(index: number): void {
    if (this.linesArray.length <= 1) {
      return;
    }
    this.linesArray.removeAt(index);
    this.lineCount.set(this.linesArray.length);
    this.activeIdempotencyKey = null;
    this.cachedSubmission = null;
  }

  submit(): void {
    this.error.set(null);
    this.form.markAllAsTouched();
    const validationError = this.validateBeforeSubmit();
    if (validationError) {
      this.error.set({
        status: 400,
        errorCode: 'VALIDATION_REJECTED',
        message: validationError,
      });
      return;
    }

    const contractId = this.contractId();
    if (!contractId) {
      this.error.set({
        status: 400,
        errorCode: 'INVALID_CONTRACT_ID',
        message: 'A contract identifier is required to create an amendment.',
      });
      return;
    }

    if (!this.cachedSubmission) {
      const idempotencyKey = this.activeIdempotencyKey ?? generateIdempotencyKey();
      this.activeIdempotencyKey = idempotencyKey;
      this.cachedSubmission = {
        idempotencyKey,
        payload: this.buildPayload(),
      };
    }
    const { idempotencyKey, payload } = this.cachedSubmission;

    this.submitting.set(true);
    this.service
      .createAmendment(contractId, payload, idempotencyKey)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (created) => {
          this.submitting.set(false);
          this.activeIdempotencyKey = null;
          this.cachedSubmission = null;
          void this.router.navigate(['/contracts', contractId, 'amendments', created.id], { queryParamsHandling: 'preserve' });
        },
        error: (err: unknown) => {
          this.submitting.set(false);
          this.error.set(extractAmendmentError(err, 'Amendment document could not be created.'));
        },
      });
  }

  cancel(): void {
    void this.router.navigate(['/contracts', this.contractId(), 'amendments'], { queryParamsHandling: 'preserve' });
  }

  private buildLineGroup(action: AmendmentActionCode = 'UPDATE'): FormGroup<AmendmentLineFormGroup> {
    const today = todayIso();
    return this.fb.group<AmendmentLineFormGroup>({
      changeLineRef: this.fb.nonNullable.control(generateIdempotencyKey()),
      action: this.fb.nonNullable.control(action, [Validators.required]),
      targetSubscriptionId: this.fb.nonNullable.control('', [Validators.required]),
      sourceAcceptedLineUuid: this.fb.nonNullable.control(''),
      observedCommercialRevision: this.fb.nonNullable.control(0, [
        Validators.required,
        Validators.min(0),
      ]),
      startQty: this.fb.nonNullable.control('0', [
        Validators.required,
        Validators.pattern(NON_NEGATIVE_DECIMAL_PATTERN),
      ]),
      deltaQty: this.fb.nonNullable.control('1', [
        Validators.required,
        Validators.pattern(DECIMAL_PATTERN),
      ]),
      endQty: this.fb.nonNullable.control('1', [
        Validators.required,
        Validators.pattern(NON_NEGATIVE_DECIMAL_PATTERN),
      ]),
      effectiveFrom: this.fb.nonNullable.control(today, [
        Validators.required,
        Validators.pattern(ISO_DATE_PATTERN),
      ]),
      effectiveTo: this.fb.nonNullable.control('', [Validators.pattern(/^$|^\d{4}-\d{2}-\d{2}$/)]),
    });
  }

  private validateBeforeSubmit(): string | null {
    if (this.form.invalid || this.linesArray.length === 0) {
      return 'Complete all required amendment header and line fields before submitting.';
    }
    for (let i = 0; i < this.linesArray.length; i++) {
      const line = this.linesArray.at(i).getRawValue();
      if (
        (line.action === 'UPDATE' || line.action === 'REMOVE') &&
        line.sourceAcceptedLineUuid.trim().length === 0
      ) {
        return `Line ${i + 1}: sourceAcceptedLineUuid is required for ${line.action}.`;
      }
      if (line.effectiveTo.trim() && line.effectiveTo.trim() < line.effectiveFrom.trim()) {
        return `Line ${i + 1}: effectiveTo cannot be before effectiveFrom.`;
      }
    }
    return null;
  }

  private buildPayload(): CreateAmendmentRequest {
    const raw = this.form.getRawValue();
    const lines: CreateAmendmentLineRequest[] = raw.lines.map((line, index) => {
      const action = line.action;
      const deltaNum = Number(line.deltaQty);
      const category: AmendmentBusinessCategory =
        action === 'REMOVE' ? 'CANCELLATION' : deltaNum < 0 ? 'DOWNSELL' : 'UPSELL';
      const source = line.sourceAcceptedLineUuid.trim();
      const effectiveTo = line.effectiveTo.trim();
      return {
        changeLineRef: line.changeLineRef,
        action,
        category,
        targetType: 'SUBSCRIPTION',
        targetSubscriptionId: line.targetSubscriptionId.trim(),
        sourceAcceptedLineUuid: source.length > 0 ? source : null,
        semantics: action === 'ADD' ? 'ABSOLUTE' : 'DELTA',
        startQty: line.startQty.trim(),
        deltaQty: line.deltaQty.trim(),
        endQty: line.endQty.trim(),
        effectiveFrom: line.effectiveFrom.trim(),
        effectiveTo: effectiveTo.length > 0 ? effectiveTo : null,
        chargeType: 'RECURRING',
        priceAsOf: 'EFFECTIVE_DATE',
        policySlot: 'AMENDMENT',
        applicationUnitNo: index + 1,
        observedCommercialRevision: Number(line.observedCommercialRevision),
      };
    });

    return {
      lifecycleChangeId: raw.lifecycleChangeId.trim(),
      lifecycleChangeRevision: 1,
      targetQuoteId: raw.targetQuoteId.trim(),
      inputsSnapshotRef: raw.inputsSnapshotRef.trim(),
      signaturePolicy: raw.signaturePolicy,
      actionDate: raw.actionDate.trim(),
      contractEffectiveDate: raw.contractEffectiveDate.trim(),
      backdatingReasonCode: null,
      currency: raw.currency.trim().toUpperCase(),
      lines,
      intent: 'AMEND',
    };
  }
}
