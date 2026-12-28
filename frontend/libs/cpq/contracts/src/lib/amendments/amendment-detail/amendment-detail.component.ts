import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import {
  DataTableComponent,
  EmptyStateComponent,
  PageHeaderComponent,
  StatusBadgeComponent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  AMENDMENT_CREATED_NAV_STATE,
  AmendmentApiError,
  AmendmentLineView,
  AmendmentViewDto,
  OPEN_AMENDMENT_STATUSES,
} from '../lifecycle-amendment.models';
import {
  LifecycleAmendmentService,
  extractAmendmentError,
  generateIdempotencyKey,
} from '../lifecycle-amendment.service';

interface DetailLineRow {
  changeLineRef: string;
  revisionNo: number;
  productExternalId: string;
  businessCategory: string;
  sourceAcceptedLineUuid: string;
  pricebookVersion: string;
  policyDecisionId: string;
}

const APPROVAL_REF_PATTERN = /^[A-Za-z0-9._:/-]{1,128}$/;

/**
 * DRG-537 Amendment Document detail & status-gated workflow transitions
 * (`/contracts/:id/amendments/:amendmentId`).
 *
 * Never mutates local status optimistically on workflow errors; surfaces structured
 * `role="alert"` banners for 409 LEGAL_REVIEW_REQUIRED, 409 IDEMPOTENCY_CONFLICT, 403, 404, 503.
 */
@Component({
  selector: 'cpq-amendment-detail',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    PageHeaderComponent,
    StatusBadgeComponent,
    DataTableComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div #region class="outcome" role="group" tabindex="-1" aria-label="Amendment status">
      <p role="status" id="amendment-status" data-testid="amendment-status">{{ statusMessage() }}</p>
    </div>

    @if (amendment(); as doc) {
      <app-page-header
        variant="record"
        objectLabel="Amendment Document"
        icon="description"
        iconTone="teal"
        [title]="doc.amendmentNumber || doc.provisionalNumber"
        [subtitle]="headerSubtitle()"
      >
        <app-status-badge status [status]="doc.status" type="quote" />

        <div actions class="header-actions">
          @if (doc.status === 'DRAFT') {
            <button
              mat-flat-button
              color="primary"
              type="button"
              data-testid="submit-amendment-btn"
              [disabled]="busy()"
              [attr.aria-describedby]="busy() ? 'amendment-status' : null"
              (click)="submitForReview()"
            >
              Submit for review
            </button>
          }

          @if (doc.status === 'APPROVED') {
            <button
              mat-flat-button
              color="primary"
              type="button"
              data-testid="accept-amendment-btn"
              [disabled]="busy()"
              [attr.aria-describedby]="busy() ? 'amendment-status' : null"
              (click)="accept()"
            >
              Accept
            </button>
            <button
              mat-stroked-button
              type="button"
              data-testid="send-signature-btn"
              [disabled]="busy()"
              [attr.aria-describedby]="busy() ? 'amendment-status' : null"
              (click)="sendForSignature()"
            >
              Send for signature
            </button>
          }

          @if (doc.status === 'ACCEPTED') {
            <button
              mat-flat-button
              color="primary"
              type="button"
              data-testid="execute-amendment-btn"
              [disabled]="busy()"
              [attr.aria-describedby]="busy() ? 'amendment-status' : null"
              (click)="execute()"
            >
              Execute
            </button>
          }

          @if (canWithdraw()) {
            <button
              mat-stroked-button
              color="warn"
              type="button"
              data-testid="withdraw-amendment-btn"
              [disabled]="busy()"
              [attr.aria-describedby]="busy() ? 'amendment-status' : null"
              (click)="withdraw()"
            >
              Withdraw
            </button>
          }

          <button mat-stroked-button type="button" (click)="backToList()">
            <mat-icon aria-hidden="true">arrow_back</mat-icon>
            Back to amendments
          </button>
        </div>

        <div highlights>
          <div class="highlight">
            <span class="highlight-label">Provisional #</span>
            <span class="highlight-value">{{ doc.provisionalNumber }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Amendment #</span>
            <span class="highlight-value">{{ doc.amendmentNumber || '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Version</span>
            <span class="highlight-value">{{ doc.version }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Signature policy</span>
            <span class="highlight-value">{{ doc.signaturePolicy || 'CLICK_THROUGH' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">TCV delta</span>
            <span class="highlight-value">{{ formatAmount(doc.tcvDelta) }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">ARR delta</span>
            <span class="highlight-value">{{ formatAmount(doc.arrDelta) }}</span>
          </div>
        </div>
      </app-page-header>

      @if (actionError(); as err) {
        <div class="error-banner" role="alert" data-testid="amendment-action-error">
          <mat-icon aria-hidden="true">error_outline</mat-icon>
          <div class="error-copy">
            @if (err.errorCode) {
              <strong>{{ err.errorCode }}</strong>
            }
            <span>{{ err.message }}</span>
          </div>
        </div>
      }

      @if (doc.status === 'IN_REVIEW') {
        <mat-card appearance="outlined" class="detail-card" data-testid="approval-panel">
          <mat-card-header>
            <mat-card-title>Record approval</mat-card-title>
          </mat-card-header>
          <mat-card-content class="approval-form">
            <mat-form-field appearance="outline" class="approval-ref-field">
              <mat-label>Approval reference</mat-label>
              <input
                matInput
                [formControl]="approvalRefControl"
                placeholder="e.g. APR-2026-001"
                data-testid="approval-ref-input"
              />
              <mat-hint>1–128 characters: letters, numbers, . _ : / -</mat-hint>
            </mat-form-field>
            <button
              mat-flat-button
              color="primary"
              type="button"
              data-testid="record-approval-btn"
              [disabled]="busy()"
              [attr.aria-describedby]="busy() ? 'amendment-status' : null"
              (click)="recordApproval()"
            >
              Record approval
            </button>
          </mat-card-content>
        </mat-card>
      }

      <mat-card appearance="outlined" class="detail-card">
        <mat-card-header>
          <mat-card-title>Amendment lines ({{ lineRows().length }})</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          @if (lineRows().length === 0) {
            <app-empty-state
              icon="list_alt"
              title="No amendment lines"
              message="This amendment document currently has no recorded line items."
            />
          } @else {
            <app-data-table
              [columns]="lineColumns"
              [data]="lineRows()"
              [clickable]="false"
              tableLabel="Amendment lines"
            />
          }
        </mat-card-content>
      </mat-card>
    } @else if (loadError(); as err) {
      <app-page-header title="Amendment Document" />
      <div class="error-banner" role="alert" data-testid="amendment-load-error">
        <mat-icon aria-hidden="true">error_outline</mat-icon>
        <div class="error-copy">
          @if (err.errorCode) {
            <strong>{{ err.errorCode }}</strong>
          }
          <span>{{ err.message }}</span>
        </div>
        <button mat-button type="button" (click)="retry()">Retry</button>
        <button mat-button type="button" (click)="backToList()">Back to amendments</button>
      </div>
    }
  `,
  styles: [
    `
      .header-actions {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
      }
      .detail-card {
        margin: 0 32px 16px;
      }
      .approval-form {
        display: flex;
        flex-wrap: wrap;
        align-items: flex-start;
        gap: 12px;
        padding-top: 12px;
      }
      .approval-ref-field {
        min-width: 280px;
        flex: 1;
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
        flex: 1;
      }
      .outcome p {
        margin: 16px 32px;
      }
      .outcome p:empty {
        margin: 0;
      }
    `,
  ],
})
export class AmendmentDetailComponent implements OnInit {
  private readonly service = inject(LifecycleAmendmentService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** Set only when Start Amendment navigated here after a successful create; consumed by the first load. */
  private focusHeadingOnLoad = false;

  readonly lineColumns: TableColumn[] = [
    { key: 'productExternalId', header: 'Product', sortable: false },
    { key: 'businessCategory', header: 'Category', sortable: false },
    { key: 'sourceAcceptedLineUuid', header: 'Source line UUID', sortable: false },
    { key: 'pricebookVersion', header: 'Pricebook', sortable: false },
    { key: 'policyDecisionId', header: 'Policy decision', sortable: false },
    { key: 'revisionNo', header: 'Revision', type: 'number', sortable: false },
  ];

  readonly contractId = signal<string>('');
  readonly amendmentId = signal<string>('');
  readonly amendment = signal<AmendmentViewDto | null>(null);
  readonly busy = signal(false);
  readonly loadError = signal<AmendmentApiError | null>(null);
  readonly actionError = signal<AmendmentApiError | null>(null);

  private readonly notice = signal('');
  private readonly region = viewChild.required<ElementRef<HTMLElement>>('region');

  /** Text of the persistent live region: loading, in-flight action, or last success. */
  readonly statusMessage = computed(() => {
    if (!this.amendment()) {
      return this.loadError() ? '' : 'Loading amendment document…';
    }
    return this.busy() ? 'Updating amendment…' : this.notice();
  });

  readonly approvalRefControl = new FormControl<string>('', {
    nonNullable: true,
    validators: [Validators.required, Validators.pattern(APPROVAL_REF_PATTERN)],
  });

  readonly canWithdraw = computed(() => {
    const status = this.amendment()?.status;
    return status ? OPEN_AMENDMENT_STATUSES.has(status) : false;
  });

  readonly headerSubtitle = computed(() => {
    const doc = this.amendment();
    if (!doc) {
      return '';
    }
    return `Contract ${doc.contractId} · Intent ${doc.intent || 'AMEND'}`;
  });

  readonly lineRows = computed<DetailLineRow[]>(() =>
    (this.amendment()?.lines ?? []).map((line) => this.toLineRow(line)),
  );

  ngOnInit(): void {
    this.focusHeadingOnLoad = this.arrivedFromCreate();
    this.contractId.set(this.route.snapshot.paramMap.get('id') ?? '');
    this.amendmentId.set(this.route.snapshot.paramMap.get('amendmentId') ?? '');
    this.reload();
  }

  reload(): void {
    const id = this.amendmentId();
    if (!id) {
      this.loadError.set({
        status: 400,
        errorCode: 'INVALID_AMENDMENT_ID',
        message: 'An amendment identifier is required.',
      });
      return;
    }
    this.loadError.set(null);
    this.service
      .getAmendment(id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (doc) => {
          this.amendment.set(doc);
          if (this.focusHeadingOnLoad) {
            this.focusHeadingOnLoad = false;
            afterNextRender(() => this.focusHeading(), { injector: this.injector });
          }
        },
        error: (err: unknown) => {
          this.loadError.set(extractAmendmentError(err, 'Amendment document could not be loaded.'));
        },
      });
  }

  retry(): void {
    // The Retry button is removed with the error banner; keep focus on the page.
    this.region().nativeElement.focus();
    this.reload();
  }

  submitForReview(): void {
    const doc = this.amendment();
    if (!doc) {
      return;
    }
    this.runTransition(() =>
      this.service.submitAmendment(doc.id, doc.version, generateIdempotencyKey()),
      'Submitted for review.',
    );
  }

  recordApproval(): void {
    const doc = this.amendment();
    if (!doc) {
      return;
    }
    this.approvalRefControl.markAsTouched();
    const ref = this.approvalRefControl.value.trim();
    if (!APPROVAL_REF_PATTERN.test(ref)) {
      // A rejected approval must not sit next to an earlier step's success text.
      this.notice.set('');
      this.actionError.set({
        status: 400,
        errorCode: 'VALIDATION_REJECTED',
        message: 'Approval reference must be 1 to 128 characters using letters, numbers, or . _ : / -.',
      });
      return;
    }
    this.runTransition(() =>
      this.service.recordApproval(doc.id, doc.version, ref, generateIdempotencyKey()),
      'Approval recorded.',
    );
  }

  accept(): void {
    const doc = this.amendment();
    if (!doc) {
      return;
    }
    this.runTransition(() =>
      this.service.acceptAmendment(doc.id, doc.version, generateIdempotencyKey()),
      'Amendment accepted.',
    );
  }

  sendForSignature(): void {
    const doc = this.amendment();
    if (!doc) {
      return;
    }
    this.runTransition(() =>
      this.service.sendForSignature(doc.id, doc.version, generateIdempotencyKey()),
      'Sent for signature.',
    );
  }

  execute(): void {
    const doc = this.amendment();
    if (!doc) {
      return;
    }
    this.runTransition(() =>
      this.service.executeAmendment(doc.id, doc.version, generateIdempotencyKey()),
      'Amendment executed.',
    );
  }

  withdraw(): void {
    const doc = this.amendment();
    if (!doc) {
      return;
    }
    this.runTransition(() =>
      this.service.withdrawAmendment(doc.id, doc.version, generateIdempotencyKey()),
      'Amendment withdrawn.',
    );
  }

  backToList(): void {
    const targetContractId = this.contractId() || this.amendment()?.contractId || '';
    if (targetContractId) {
      void this.router.navigate(['/contracts', targetContractId, 'amendments'], { queryParamsHandling: 'preserve' });
    } else {
      void this.router.navigate(['/contracts']);
    }
  }

  formatAmount(value: string | number | null | undefined): string {
    if (value === null || value === undefined || value === '') {
      return '—';
    }
    return String(value);
  }

  /** Moves focus from the removed create form to the new amendment's heading, unless the user already moved it. */
  private focusHeading(): void {
    const active = document.activeElement;
    if (active && active !== document.body && this.host.nativeElement.contains(active) === false) {
      return;
    }
    const heading = this.host.nativeElement.querySelector<HTMLElement>('h1');
    if (!heading) {
      return;
    }
    heading.setAttribute('tabindex', '-1');
    heading.focus();
  }

  /**
   * True only for the in-app navigation Start Amendment makes after a create. Back/forward restores the same
   * history state (trigger `popstate`) and a page reload replays it as the first navigation, so both are excluded.
   */
  private arrivedFromCreate(): boolean {
    // The route component may be created after the navigation has finished, so fall back to the last one.
    const navigation = this.router.currentNavigation() ?? this.router.lastSuccessfulNavigation();
    return (
      navigation?.trigger === 'imperative' &&
      navigation.previousNavigation !== null &&
      navigation.extras.state?.[AMENDMENT_CREATED_NAV_STATE] === true
    );
  }

  private runTransition(
    call: () => ReturnType<LifecycleAmendmentService['getAmendment']>,
    successMessage: string,
  ): void {
    // The action button is disabled or removed by this transition; keep focus on the page.
    this.region().nativeElement.focus();
    this.notice.set('');
    this.busy.set(true);
    this.actionError.set(null);
    call()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (updated) => {
          this.amendment.set(updated);
          this.notice.set(successMessage);
          this.busy.set(false);
        },
        error: (err: unknown) => {
          // Never mutate local status optimistically on failure.
          this.actionError.set(extractAmendmentError(err, 'Amendment transition failed.'));
          this.busy.set(false);
        },
      });
  }

  private toLineRow(line: AmendmentLineView): DetailLineRow {
    const dash = (value: string | null | undefined) => (value && value.trim() ? value : '—');
    return {
      changeLineRef: line.changeLineRef,
      revisionNo: line.revisionNo,
      productExternalId: dash(line.productExternalId),
      businessCategory: dash(line.businessCategory),
      sourceAcceptedLineUuid: dash(line.sourceAcceptedLineUuid),
      pricebookVersion: dash(line.pricebookVersion),
      policyDecisionId: dash(line.policyDecisionId),
    };
  }
}
