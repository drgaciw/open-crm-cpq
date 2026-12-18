import { SelectionModel } from '@angular/cdk/collections';
import {
  QuoteRejectDialogComponent,
  QuoteRejectResult,
} from '../quote-reject-dialog/quote-reject-dialog.component';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { DatePipe, PercentPipe } from '@angular/common';
import {
  type AbstractControl,
  FormBuilder,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTabsModule } from '@angular/material/tabs';
import {
  ADVISORY_CONFIDENCE_THRESHOLDS,
  AdvisoryActionsComponent,
  AdvisoryChipComponent,
  AdvisoryPromptComponent,
  AdvisorySuggestionComponent,
  AgentPanelComponent,
  AgentPanelState,
  ConfirmDialogComponent,
  CopyButtonComponent,
  CurrencyFormatPipe,
  EmptyStateComponent,
  PageHeaderComponent,
  StatusBadgeComponent,
  advisoryNeedsPrompt,
  resolveAdvisoryThreshold,
} from '@frontend/shared-ui';
import { DecisionAuditService, NotificationService } from '@frontend/shared-data-access';
import { FormValidators } from '@frontend/shared-utils';
import {
  APPROVAL_TIER_LABELS,
  AdvisoryDecision,
  JevSuggestionEnvelope,
  LineItemCreateRequest,
  QuoteLineItemDto,
} from '@frontend/shared-models';
import { QuoteService } from '../quote.service';
import { QuoteComparisonComponent } from '../quote-comparison/quote-comparison.component';
import { QuoteDocumentsPanelComponent } from '../quote-documents-panel/quote-documents-panel.component';
import { QuoteHeaderEditComponent } from '../quote-header-edit/quote-header-edit.component';
import { QuoteRampEditorComponent } from '../quote-ramp-editor/quote-ramp-editor.component';
import { rampLineAllowsSchedule, validateRampSchedule } from '../quote-ramp-editor/quote-ramp-editor.component';

function httpErrorMessage(err: unknown): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || 'An error occurred';
  if (code === 'RAMP_SCHEDULE_STALE') {
    return 'The ramp schedule has changed. Check its periods against the quote term, save, and Calculate before continuing. [RAMP_SCHEDULE_STALE]';
  }
  if (code === 'APPROVAL_SUPERSEDED') {
    return 'This approval was replaced after the quote changed. Refresh the quote and use the current request in Approvals. [APPROVAL_SUPERSEDED]';
  }
  if (code === 'RAMP_APPROVAL_REQUIRED') {
    return 'The current ramp approval is not complete. Refresh the quote and resolve the current request in Approvals before sending or accepting. [RAMP_APPROVAL_REQUIRED]';
  }
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

@Component({
  selector: 'cpq-quotes-detail',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    AdvisoryActionsComponent,
    AdvisoryChipComponent,
    AdvisoryPromptComponent,
    AdvisorySuggestionComponent,
    AgentPanelComponent,
    MatButtonModule,
    MatCardModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatMenuModule,
    MatProgressSpinnerModule,
    MatTabsModule,
    PageHeaderComponent,
    StatusBadgeComponent,
    CopyButtonComponent,
    EmptyStateComponent,
    CurrencyFormatPipe,
    DatePipe,
    PercentPipe,
    QuoteDocumentsPanelComponent,
    QuoteComparisonComponent,
    QuoteHeaderEditComponent,
    QuoteRampEditorComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (loading() && !quote()) {
      <div class="loading" role="status" aria-live="polite">
        <mat-spinner diameter="40" aria-label="Loading quote details" />
      </div>
    } @else if (!detailNotFound() && error(); as err) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>{{ err }}</span>
        <button mat-button type="button" (click)="retry()">Retry</button>
        <button mat-button type="button" (click)="goBack()">Back to quotes</button>
      </div>
    } @else if (quote(); as quote) {
      <app-page-header
        variant="record"
        objectLabel="Quote"
        icon="request_quote"
        iconTone="info"
        [title]="quote.name"
      >
        <div actions class="header-actions">
          <button mat-stroked-button type="button" (click)="goBack()">
            <mat-icon>arrow_back</mat-icon>
            Back to quotes
          </button>
          <button
            mat-stroked-button
            type="button"
            (click)="onResumeInWizard()"
            data-testid="resume-in-wizard"
            title="Resume this quote in the guided wizard"
          >
            <mat-icon>auto_fix_high</mat-icon>
            Resume in Wizard
          </button>
          <button
            mat-stroked-button
            type="button"
            (click)="onCalculate()"
            [disabled]="!canCalculate() || actionBusy()"
            [title]="
              canCalculate()
                ? 'Recalculate pricing for this quote'
                : 'Calculate is available for DRAFT or REJECTED quotes'
            "
          >
            <mat-icon>calculate</mat-icon>
            Calculate
          </button>
          <button
            mat-flat-button
            type="button"
            (click)="onSubmit()"
            [disabled]="!canSubmit() || actionBusy()"
            [title]="
              canSubmit()
                ? 'Submit quote for approval'
                : quote.status !== 'DRAFT' ? 'Submit is available only for DRAFT quotes'
                : !lineItemCount() ? 'Add a line item before submitting'
                : rampPricingBlocked() ? 'Check the ramp schedule and Calculate before submitting'
                : 'Correct the line item before submitting'
            "
          >
            <mat-icon>send</mat-icon>
            Submit
          </button>
          @if (canSubmit() && tierSuggestion()?.status === 'READY') {
            <app-advisory-chip
              [suggestion]="tierSuggestion()?.suggestion"
              [labels]="tierLabels"
              area="approval-tier"
              [decision]="tierDecision()?.outcome"
              (open)="agentPanel()?.reveal()" />
          }
          <button
            mat-flat-button
            type="button"
            (click)="onSend()"
            [disabled]="!canSend() || actionBusy()"
            [title]="
              canSend()
                ? 'Send approved quote to customer'
                : rampPricingBlocked() ? 'Check the ramp schedule and Calculate before sending' : rampApprovalBlocked() ? 'Resolve the current request in Approvals before sending' : 'Send is available only for APPROVED quotes'
            "
          >
            <mat-icon>outgoing_mail</mat-icon>
            Send
          </button>
          <button
            mat-flat-button
            type="button"
            (click)="onAccept()"
            [disabled]="!canAccept() || actionBusy()"
            [title]="
              canAccept()
                ? 'Mark sent quote as accepted'
                : rampPricingBlocked() ? 'Check the ramp schedule and Calculate before accepting' : rampApprovalBlocked() ? 'Resolve the current request in Approvals before accepting' : 'Accept is available only for SENT quotes'
            "
          >
            <mat-icon>done_all</mat-icon>
            Accept
          </button>
          <button
            mat-stroked-button
            type="button"
            [matMenuTriggerFor]="moreActions"
            [disabled]="actionBusy()"
            aria-label="More quote actions"
            data-testid="quote-more-actions"
          >
            <mat-icon>more_vert</mat-icon>
            More
          </button>
          <mat-menu #moreActions="matMenu">
            <button
              mat-menu-item
              type="button"
              (click)="onApprove()"
              [disabled]="!canApproveReject() || actionBusy()"
              [title]="
                canApproveReject()
                  ? 'Approve this quote'
                  : 'Approve is available in review; pending approvals are decided in Approvals'
              "
            >
              <mat-icon>check_circle</mat-icon>
              <span>Approve</span>
            </button>
            <button
              mat-menu-item
              type="button"
              (click)="onReject()"
              aria-haspopup="dialog"
              [disabled]="!canApproveReject() || actionBusy()"
              [title]="
                canApproveReject()
                  ? 'Reject this quote (optional reason)'
                  : 'Reject is available in review; pending approvals are decided in Approvals'
              "
            >
              <mat-icon>cancel</mat-icon>
              <span>Reject</span>
            </button>
            <button
              mat-menu-item
              type="button"
              (click)="onExpire()"
              aria-haspopup="dialog"
              [disabled]="!canExpire() || actionBusy()"
              [title]="
                canExpire()
                  ? 'Mark sent quote as expired'
                  : 'Expire is available only for SENT quotes'
              "
            >
              <mat-icon>hourglass_empty</mat-icon>
              <span>Expire</span>
            </button>
            <button
              mat-menu-item
              type="button"
              (click)="onCancelQuote()"
              aria-haspopup="dialog"
              [disabled]="!canCancel() || actionBusy()"
              [title]="
                canCancel()
                  ? 'Cancel this quote'
                  : 'Cancel is unavailable for ACCEPTED or CANCELLED quotes'
              "
            >
              <mat-icon>block</mat-icon>
              <span>Cancel quote</span>
            </button>
            <button
              mat-menu-item
              type="button"
              (click)="onClone()"
              aria-haspopup="dialog"
              [disabled]="actionBusy()"
              title="Clone header and line items into a new DRAFT. Run Calculate for waterfall/ARR."
            >
              <mat-icon>content_copy</mat-icon>
              <span>Clone</span>
            </button>
            <button
              mat-menu-item
              type="button"
              (click)="onDelete()"
              aria-haspopup="dialog"
              [disabled]="!canDelete() || actionBusy()"
              [title]="
                canDelete()
                  ? 'Soft-delete this quote'
                  : 'Accepted quotes cannot be deleted'
              "
            >
              <mat-icon>delete</mat-icon>
              <span>Delete</span>
            </button>
          </mat-menu>
        </div>
        <div highlights class="quote-highlights">
          <div class="highlight">
            <span class="highlight-label">Quote #</span>
            <span class="highlight-value highlight-copy-value">
              <span>{{ quote.quoteNumber ?? 'Quote ' + quote.id }}</span>
              @if (quote.quoteNumber) {
                <app-copy-button
                  [value]="quote.quoteNumber"
                  label="quote number"
                  tooltip="Copy quote number"
                />
              }
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Customer</span>
            <span class="highlight-value">{{ quote.customerExternalId || '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Status</span>
            <app-status-badge [status]="quote.status" type="quote" />
          </div>
          <div class="highlight">
            <span class="highlight-label">Total</span>
            <span class="highlight-value">{{
              quote.totalAmount !== null && quote.totalAmount !== undefined
                ? (quote.totalAmount | currencyFormat: quote.currency || 'USD')
                : '—'
            }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">ARR</span>
            <span class="highlight-value">{{
              quote.arr !== null && quote.arr !== undefined
                ? (quote.arr | currencyFormat: quote.currency || 'USD')
                : '—'
            }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Valid Until</span>
            <span class="highlight-value">{{ quote.validUntil ? (quote.validUntil | date: 'mediumDate') : '—' }}</span>
          </div>
        </div>
      </app-page-header>

      @if (submitPromptOpen()) {
        <app-advisory-prompt
          [suggestion]="tierSuggestion()?.suggestion"
          [labels]="tierLabels"
          heading="Review the approval tier advisory before you submit"
          message="You have not accepted, dismissed or overridden the approval tier advisory."
          proceedLabel="Submit anyway"
          (proceed)="onSubmitPromptProceed()"
          (revise)="onSubmitPromptRevise()" />
      }

      @if (canSubmit()) {
        <app-agent-panel
          title="Approval tier advisory"
          [state]="tierAgentPanelState()"
          emptyMessage="Ask for an advisory tier suggestion. It never selects or submits a tier; Jev flags stay off unless already configured server-side."
          loadingMessage="Evaluating advisory tier…"
          errorMessage="No suggestion available from the advisory service."
          [evidence]="tierEvidence()"
        >
          <div tools>
            <button
              mat-stroked-button
              type="button"
              (click)="onSuggestTier()"
              [disabled]="tierSuggestionLoading()"
              title="Ask for an advisory suggestion. It never selects or submits a tier."
            >
              <mat-icon>tips_and_updates</mat-icon>
              Suggest approval tier (advisory)
            </button>
          </div>
          @if (tierSuggestion(); as envelope) {
            @if (envelope.status === 'READY' && envelope.suggestion) {
              <app-advisory-suggestion
                [suggestion]="envelope.suggestion"
                heading="Suggested approval tier"
                [labels]="tierLabels" />
              <app-advisory-actions
                subject="the approval tier advisory"
                [recorded]="tierDecision()?.outcome"
                [recordedReason]="tierDecision()?.reason"
                (decided)="onTierAdvisoryDecided($event)" />
            }
          }
        </app-agent-panel>
      }

      @if (actionError(); as actionErr) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ actionErr }}</span>
          <button mat-button type="button" (click)="clearActionError()">Dismiss</button>
        </div>
      }

      <div class="detail-body">
        @if (rampPricingBlocked()) {
          <section class="ramp-feedback" role="alert" data-testid="ramp-stale-banner">
            <strong>Ramp schedule needs review and recalculation</strong>
            <p>Check the periods against the {{ quote.durationInMonths }}-month quote term, save the schedule, and Calculate. Submit, Send and Accept are unavailable until pricing is current.</p>
          </section>
        } @else if (quote.rampGovernance; as governance) {
          <section class="ramp-feedback" role="status" aria-live="polite" data-testid="ramp-governance-banner">
            <strong>Ramp approval policy</strong>
            @if (governance.governingPeriod !== null && governance.governingPeriod !== undefined) {
              <p>Governing period: {{ governance.governingPeriod }}{{ governingLineName() ? ' — ' + governingLineName() : '' }}.
                @if (governance.discountPercent !== null && governance.discountPercent !== undefined) { Discount: {{ governance.discountPercent }}%. }
              </p>
            }
            @if (quote.approvalTier) { <p>Approval tier: {{ tierLabels[quote.approvalTier] || quote.approvalTier }}.</p> }
            @if (quote.approvalState) { <p>Approval status: {{ quote.approvalState }}.</p> }
            @if (quote.approvalState === 'PENDING') { <p>Use the current request in Approvals to record a decision.</p> }
            @if (quote.status === 'PENDING_APPROVAL' && canEditLines()) { <p>Editing this ramp retires its current approval. Calculate the changed draft before resubmitting.</p> }
            @if (governance.stepDown) { <p>A decrease in quantity or unit price requires approval unless the product or rule permits it.</p> }
            @if (rampApprovalBlocked()) { <p>Resolve the current request in Approvals before sending or accepting this quote.</p> }
            @for (reason of governance.reasons ?? []; track $index) { <p>{{ reason }}</p> }
          </section>
        }
        @if (quote.dealExternalId; as opportunityId) {
          <cpq-quote-comparison [dealExternalId]="opportunityId" (primaryChanged)="refreshAfterPrimaryChange()" />
        }

        <cpq-quote-header-edit
          [quote]="quote"
          [editable]="canEditLines()"
          (saved)="onHeaderSaved()"
        />

        <mat-tab-group class="quote-tabs" animationDuration="0ms">
          <mat-tab label="Lines">
            <div class="tab-panel">
              <mat-card class="line-item-card">
                <mat-card-header>
                  <mat-card-title>Line items</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  @if (lineItems().length === 0) {
                    <p class="empty-lines">No line items yet.</p>
                  } @else {
                    <div class="line-table" role="table" data-testid="quote-lines-table">
                      <div class="line-row line-head" [class.with-select]="canEditLines()" role="row">
                        @if (canEditLines()) {
                          <span role="columnheader" class="select-col">
                            <mat-checkbox
                              [checked]="allLinesSelected()"
                              [indeterminate]="someLinesSelected()"
                              (change)="toggleSelectAllLines()"
                              aria-label="Select all line items"
                            ></mat-checkbox>
                          </span>
                        }
                        <span role="columnheader">Product</span>
                        <span role="columnheader">Name</span>
                        <span role="columnheader">Qty</span>
                        <span role="columnheader">List price</span>
                        <span role="columnheader">Discount</span>
                        <span role="columnheader">Net</span>
                        <span role="columnheader">Margin</span>
                        <span role="columnheader">Actions</span>
                      </div>
                      @for (line of lineItems(); track line.id) {
                        <div class="line-row" [class.with-select]="canEditLines()" role="row">
                          @if (canEditLines()) {
                            <span role="cell" class="select-col">
                              <mat-checkbox
                                [checked]="selectedLineIds().has(line.id)"
                                (change)="toggleLineSelection(line)"
                                [aria-label]="'Select line ' + (line.productName || line.productExternalId)"
                              ></mat-checkbox>
                            </span>
                          }
                          @if (editingLineId() === line.id) {
                            <span role="cell">{{ line.productExternalId }}</span>
                            <span role="cell">
                              <mat-form-field appearance="outline" class="edit-field">
                                <mat-label>Name</mat-label>
                                <input matInput [formControl]="editForm.controls.productName" [readonly]="actionBusy()" />
                              </mat-form-field>
                            </span>
                            <span role="cell">
                              <mat-form-field appearance="outline" class="edit-field narrow">
                                <mat-label>Qty</mat-label>
                                <input
                                  matInput
                                  type="number"
                                  min="1"
                                  [formControl]="editForm.controls.quantity"
                                  [readonly]="actionBusy()"
                                />
                              </mat-form-field>
                            </span>
                            <span role="cell">
                              <mat-form-field appearance="outline" class="edit-field">
                                <mat-label>List price</mat-label>
                                <input
                                  matInput
                                  type="number"
                                  min="0"
                                  step="0.01"
                                  [formControl]="editForm.controls.listPrice"
                                  [readonly]="actionBusy()"
                                />
                              </mat-form-field>
                            </span>
                            <span role="cell" data-testid="line-discount">{{
                              line.discountAmount !== null && line.discountAmount !== undefined
                                ? (line.discountAmount | currencyFormat: quote.currency || 'USD')
                                : '—'
                            }}</span>
                            <span role="cell">{{
                              line.netPrice !== null && line.netPrice !== undefined
                                ? (line.netPrice | currencyFormat: quote.currency || 'USD')
                                : '—'
                            }}</span>
                            <span role="cell" data-testid="line-margin">{{
                              line.marginFraction !== null && line.marginFraction !== undefined
                                ? (line.marginFraction | percent: '1.1-1')
                                : '—'
                            }}</span>
                            <span role="cell" class="line-actions">
                              <button
                                mat-button
                                color="primary"
                                type="button"
                                (click)="onSaveLineEdit(line)"
                                [disabled]="editForm.invalid || actionBusy()"
                              >
                                Save
                              </button>
                              <button
                                mat-button
                                type="button"
                                (click)="cancelLineEdit()"
                                [disabled]="actionBusy()"
                              >
                                Cancel
                              </button>
                            </span>
                          } @else {
                            <span role="cell">{{ line.productExternalId }}</span>
                            <span role="cell">{{ line.productName || '—' }}</span>
                            <span role="cell">{{ line.quantity }}</span>
                            <span role="cell">{{
                              line.listPrice !== null && line.listPrice !== undefined
                                ? (line.listPrice | currencyFormat: quote.currency || 'USD')
                                : '—'
                            }}</span>
                            <span role="cell" data-testid="line-discount">{{
                              line.discountAmount !== null && line.discountAmount !== undefined
                                ? (line.discountAmount | currencyFormat: quote.currency || 'USD')
                                : '—'
                            }}</span>
                            <span role="cell">{{
                              line.netPrice !== null && line.netPrice !== undefined
                                ? (line.netPrice | currencyFormat: quote.currency || 'USD')
                                : '—'
                            }}</span>
                            <span role="cell" data-testid="line-margin">{{
                              line.marginFraction !== null && line.marginFraction !== undefined
                                ? (line.marginFraction | percent: '1.1-1')
                                : '—'
                            }}</span>
                            <span role="cell" class="line-actions">
                              @if (canEditLines()) {
                                <button
                                  mat-button
                                  type="button"
                                  (click)="startLineEdit(line)"
                                  [disabled]="actionBusy()"
                                >
                                  Edit
                                </button>
                                <button
                                  mat-button
                                  color="warn"
                                  type="button"
                                  (click)="onRemoveLineItem(line)"
                                  [disabled]="actionBusy()"
                                >
                                  Remove
                                </button>
                              } @else {
                                <span class="muted">—</span>
                              }
                            </span>
                          }
                        </div>
                      }
                    </div>
                    @if (canEditLines() && selectedLineIds().size > 0) {
                      <div class="bulk-actions" data-testid="quote-lines-bulk-actions">
                        <span>{{ selectedLineIds().size }} selected</span>
                        <button
                          mat-stroked-button
                          color="warn"
                          type="button"
                          (click)="onRemoveSelectedLines()"
                          [disabled]="actionBusy()"
                        >
                          <mat-icon>delete_sweep</mat-icon>
                          Remove selected
                        </button>
                      </div>
                    }
                  }
                </mat-card-content>
              </mat-card>

              @if (canEditLines()) {
                <mat-card class="line-item-card">
                  <mat-card-header>
                    <mat-card-title>Add line item</mat-card-title>
                  </mat-card-header>
                  <mat-card-content>
                    <form class="line-form" [formGroup]="lineForm" (ngSubmit)="onAddLineItem()">
                      <mat-form-field appearance="outline">
                        <mat-label>Product external ID</mat-label>
                        <input matInput formControlName="productExternalId" autocomplete="off" />
                        @if (
                          lineForm.controls.productExternalId.hasError('required') &&
                          lineForm.controls.productExternalId.touched
                        ) {
                          <mat-error>Required</mat-error>
                        }
                      </mat-form-field>
                      <mat-form-field appearance="outline">
                        <mat-label>Product name</mat-label>
                        <input matInput formControlName="productName" autocomplete="off" />
                      </mat-form-field>
                      <mat-form-field appearance="outline">
                        <mat-label>List price</mat-label>
                        <input matInput type="number" formControlName="listPrice" min="0" step="0.01" />
                        @if (
                          lineForm.controls.listPrice.hasError('required') &&
                          lineForm.controls.listPrice.touched
                        ) {
                          <mat-error>Required</mat-error>
                        }
                      </mat-form-field>
                      <mat-form-field appearance="outline">
                        <mat-label>Quantity</mat-label>
                        <input matInput type="number" formControlName="quantity" min="1" step="1" />
                        @if (lineForm.controls.quantity.hasError('wholeNumber')) {
                          <mat-error>Quantity must be a whole number</mat-error>
                        }
                      </mat-form-field>
                      <mat-form-field appearance="outline" class="notes-field">
                        <mat-label>Notes</mat-label>
                        <input matInput formControlName="notes" autocomplete="off" />
                      </mat-form-field>
                      <button
                        mat-stroked-button
                        color="primary"
                        type="submit"
                        [disabled]="lineForm.invalid || actionBusy()"
                      >
                        <mat-icon>add</mat-icon>
                        Add line
                      </button>
                    </form>
                  </mat-card-content>
                </mat-card>
              }
            </div>
          </mat-tab>

          <mat-tab label="Pricing">
            <div class="tab-panel">
              <mat-card>
                <mat-card-header>
                  <mat-card-title>Quote details</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  <div class="info-grid">
                    <div class="info-item">
                      <span class="label">Status</span>
                      <app-status-badge [status]="quote.status" type="quote" />
                    </div>
                    <div class="info-item">
                      <span class="label">Deal type</span>
                      <span class="value">{{ quote.dealType || '—' }}</span>
                    </div>
                    <div class="info-item">
                      <span class="label">Customer</span>
                      <span class="value">{{ quote.customerExternalId }}</span>
                    </div>
                    <div class="info-item">
                      <span class="label">Deal</span>
                      <span class="value">{{ quote.dealExternalId || '—' }}</span>
                    </div>
                    <div class="info-item">
                      <span class="label">Total amount</span>
                      <span class="value">{{
                        quote.totalAmount !== null && quote.totalAmount !== undefined
                          ? (quote.totalAmount | currencyFormat: quote.currency || 'USD')
                          : '—'
                      }}</span>
                    </div>
                    <div class="info-item">
                      <span class="label">ARR</span>
                      <span class="value">{{
                        quote.arr !== null && quote.arr !== undefined
                          ? (quote.arr | currencyFormat: quote.currency || 'USD')
                          : '—'
                      }}</span>
                    </div>
                    <div class="info-item">
                      <span class="label">Duration</span>
                      <span class="value">{{ quote.durationInMonths }} months</span>
                    </div>
                    <div class="info-item">
                      <span class="label">Region</span>
                      <span class="value">{{ quote.region || '—' }}</span>
                    </div>
                    <div class="info-item">
                      <span class="label">Line items</span>
                      <span class="value">{{ lineItemCount() }}</span>
                    </div>
                    <div class="info-item full-width">
                      <span class="label">Description</span>
                      <span class="value quote-description">{{ quote.description || '—' }}</span>
                    </div>
                  </div>
                </mat-card-content>
              </mat-card>

              <mat-card data-testid="quote-pricing-waterfall">
                <mat-card-header>
                  <mat-card-title>Pricing waterfall</mat-card-title>
                </mat-card-header>
                <mat-card-content>
                  @for (line of lineItems(); track line.id) {
                    <div class="waterfall-line" [attr.data-testid]="'quote-waterfall-line-' + line.id">
                      <span class="label">{{ line.productName || line.productExternalId }}</span>
                      <span data-testid="waterfall-unit">{{
                        line.unitPrice !== null && line.unitPrice !== undefined
                          ? (line.unitPrice | currencyFormat: quote.currency || 'USD')
                          : '—'
                      }}</span>
                      <span data-testid="waterfall-extended">{{
                        line.extendedAmount !== null && line.extendedAmount !== undefined
                          ? (line.extendedAmount | currencyFormat: quote.currency || 'USD')
                          : '—'
                      }}</span>
                      <span data-testid="waterfall-revision">{{ line.pricingRevision || '—' }}</span>
                      <span data-testid="waterfall-reason">{{
                        line.pricingReason || line.pricingExplanationCode || '—'
                      }}</span>
                    </div>
                  }
                </mat-card-content>
              </mat-card>

              <cpq-quote-ramp-editor
                [quoteId]="numericId()"
                [lines]="lineItems()"
                [durationInMonths]="quote.durationInMonths"
                [quoteVersion]="quote.version ?? null"
                [currency]="quote.currency || 'USD'"
                [editable]="canEditLines()"
                [tcv]="quote.tcv ?? null"
                [acv]="quote.acv ?? null"
                [exitArr]="quote.exitArr ?? null"
              />
            </div>
          </mat-tab>

          <mat-tab label="Documents">
            <div class="tab-panel">
              <cpq-quote-documents-panel [quoteId]="numericId()" />

              <p class="clone-note" role="note">
                Clone creates a new DRAFT and copies the quote header and line items.
                Pricing waterfall and ARR are not copied — run Calculate on the clone.
              </p>
            </div>
          </mat-tab>
        </mat-tab-group>
      </div>
    } @else {
      <app-empty-state
        icon="search_off"
        title="Quote not found"
        message="This quote could not be loaded from the API."
        actionLabel="Back to quotes"
        (action)="goBack()"
      />
    }
  `,
  styles: [
    `
      .loading {
        display: flex;
        justify-content: center;
        padding: var(--crm-space-xxl, 32px);
      }

      .header-actions {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
      }

      app-agent-panel {
        display: block;
        margin-bottom: var(--crm-space-lg, 16px);
      }

      .quote-highlights {
        display: contents;
      }

      .highlight-copy-value {
        display: inline-flex;
        align-items: center;
        gap: var(--crm-space-xs, 4px);
      }

      .error-banner {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        margin: 0 0 var(--crm-space-lg, 16px);
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }

      .detail-body {
        padding: 0 0 var(--crm-space-xxl, 32px);
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-lg, 16px);
      }

      /* Card per §5.7: radius lg(20), surface, 1px line, shadow-card; title 16px / 700. */
      .detail-body mat-card {
        background: var(--crm-color-surface, #fff);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-lg, 20px);
        box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      }

      .detail-body mat-card-title {
        font-size: var(--crm-font-size-xl, 1rem);
        font-weight: var(--crm-font-weight-bold, 700);
        line-height: 1.25;
        color: var(--crm-color-ink, #181818);
      }

      .ramp-feedback {
        padding: var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-warning-container, #fef1cd);
        color: var(--crm-color-warning-ink, #8c4b02);
      }

      .ramp-feedback p {
        margin: var(--crm-space-sm, 8px) 0 0;
      }

      .waterfall-line {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-md, 12px);
        padding: var(--crm-space-sm, 8px) 0;
      }

      .info-grid {
        display: grid;
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: var(--crm-space-md, 12px) var(--crm-space-xxl, 32px);
        margin-top: var(--crm-space-lg, 16px);
      }

      .info-item {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-xxs, 2px);
        min-width: 0;
        padding-bottom: var(--crm-space-xs, 4px);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }

      .info-item.full-width {
        grid-column: 1 / -1;
      }

      .label {
        font-size: var(--crm-font-size-xs, 0.75rem);
        line-height: 1.25;
        color: var(--crm-color-muted, #5c5c5c);
      }

      .value {
        font-size: var(--crm-font-size-md, 0.875rem);
        color: var(--crm-color-ink, #181818);
      }

      .quote-description {
        overflow-wrap: anywhere;
      }

      .empty-lines {
        margin: var(--crm-space-lg, 16px) 0 0;
        color: var(--crm-color-muted, #5c5c5c);
      }

      .line-table {
        margin-top: var(--crm-space-md, 12px);
        display: flex;
        flex-direction: column;
      }

      /* Rows follow the data-table spec (§5.4): 36px rows, 13px ink, 1px line separators. */
      .line-row {
        display: grid;
        grid-template-columns: 1.2fr 1.2fr 0.6fr 1fr 1fr 1fr 0.8fr 1.2fr;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
        min-height: 36px;
        padding: var(--crm-space-xs, 4px) var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-ink, #181818);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }

      .line-row.with-select {
        grid-template-columns: 40px 1.2fr 1.2fr 0.6fr 1fr 1fr 1fr 0.8fr 1.2fr;
      }

      .select-col {
        display: flex;
        align-items: center;
        justify-content: center;
      }

      .bulk-actions {
        display: flex;
        align-items: center;
        gap: var(--crm-space-md, 12px);
        margin-top: var(--crm-space-md, 12px);
        padding: var(--crm-space-sm, 8px);
        color: var(--crm-color-muted, #5c5c5c);
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      .quote-tabs {
        background: transparent;
      }

      .tab-panel {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-lg, 16px);
        padding: var(--crm-space-lg, 16px) 0;
      }

      /* Header band (§5.4): 32px, neutral-container fill, 12px / 600 muted. */
      .line-head {
        min-height: 32px;
        padding-top: 0;
        padding-bottom: 0;
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-muted, #5c5c5c);
        background: var(--crm-color-neutral-container, #f3f3f3);
      }

      .line-actions {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-xs, 4px);
        align-items: center;
      }

      .muted {
        color: var(--crm-color-muted, #5c5c5c);
      }

      .edit-field {
        width: 100%;
      }

      .edit-field.narrow {
        max-width: 88px;
      }

      .line-form {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-md, 12px);
        align-items: flex-start;
        margin-top: var(--crm-space-sm, 8px);
      }

      .line-form mat-form-field {
        flex: 1 1 160px;
        min-width: 140px;
      }

      .line-form .notes-field {
        flex: 2 1 220px;
      }

      .line-item-card {
        margin-top: 0;
      }

      .clone-note {
        margin: 0;
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-muted, #5c5c5c);
        line-height: 1.5;
      }

      @media (max-width: 767.98px) {
        .line-table {
          overflow-x: auto;
        }

        .detail-body {
          padding: 0 0 var(--crm-space-xl, 24px);
        }

        .info-grid {
          grid-template-columns: 1fr;
        }

        .line-row {
          grid-template-columns: 1fr 1fr;
        }
      }
    `,
  ],
})
export class QuotesDetailComponent {
  readonly quoteService = inject(QuoteService);
  private readonly router = inject(Router);
  private readonly fb = inject(FormBuilder);
  private readonly dialog = inject(MatDialog);
  private readonly notifications = inject(NotificationService);
  private readonly decisionAudit = inject(DecisionAuditService);
  protected readonly agentPanel = viewChild(AgentPanelComponent);

  /** Route param `:id` (string from Angular router). */
  readonly id = input.required<string>();

  readonly loading = computed(() => this.quoteService.loading());
  readonly error = computed(() => this.quoteService.error());
  protected readonly detailNotFound = computed(() => {
    const missing = this.quoteService.missingQuoteId();
    return missing !== null && missing === this.numericId();
  });
  readonly quote = computed(() => this.quoteService.selectedQuote());
  readonly lineItems = computed(() => this.quote()?.lineItems ?? []);
  readonly lineItemCount = computed(() => this.lineItems().length);
  readonly rampPricingBlocked = computed(() => {
    const quote = this.quote();
    if (!quote) { return false; }
    return quote.rampScheduleStale === true || this.lineItems().some((line) => {
      const steps = line.schedule?.steps ?? [];
      return steps.length > 0 && validateRampSchedule(steps, quote.durationInMonths, rampLineAllowsSchedule(line)).length > 0;
    });
  });
  readonly governingLineName = computed(() => {
    const lineId = this.quote()?.rampGovernance?.governingLineItemId;
    const line = this.lineItems().find((item) => item.id === lineId);
    return line?.productName || line?.productExternalId || '';
  });
  readonly rampApprovalBlocked = computed(() => {
    const quote = this.quote();
    const hasRamp = quote?.rampGovernance != null || this.lineItems().some((line) => (line.schedule?.steps.length ?? 0) > 0);
    return hasRamp && (quote?.approvalState === 'PENDING' || quote?.approvalState === 'REJECTED');
  });

  readonly actionBusy = signal(false);
  readonly actionError = signal<string | null>(null);

  /** Advisory only (ADR-015). Fetched on demand so an ordinary page load makes no extra request. */
  readonly tierSuggestion = signal<JevSuggestionEnvelope | null>(null);
  readonly tierSuggestionLoading = signal(false);
  readonly tierLabels: Record<string, string> = APPROVAL_TIER_LABELS;
  readonly editingLineId = signal<number | null>(null);

  /** Bulk-select affordance for line items (Phase 3.4 CDK SelectionModel); cleared on reload. */
  readonly lineSelection = new SelectionModel<number>(true, []);
  private readonly lineSelectionVersion = signal(0);
  private readonly lineSelectionSync = this.lineSelection.changed
    .pipe(takeUntilDestroyed())
    .subscribe(() => this.lineSelectionVersion.update((v) => v + 1));

  readonly selectedLineIds = computed<ReadonlySet<number>>(() => {
    this.lineSelectionVersion();
    return new Set(this.lineSelection.selected);
  });

  readonly allLinesSelected = computed(() => {
    this.lineSelectionVersion();
    const ids = this.lineItems().map((line) => line.id);
    return ids.length > 0 && ids.every((id) => this.lineSelection.isSelected(id));
  });

  readonly someLinesSelected = computed(() => {
    this.lineSelectionVersion();
    const ids = this.lineItems().map((line) => line.id);
    if (ids.length === 0) {
      return false;
    }
    const selectedCount = ids.filter((id) => this.lineSelection.isSelected(id)).length;
    return selectedCount > 0 && selectedCount < ids.length;
  });

  /** Reload when route `:id` changes (e.g. after clone navigation). */
  private readonly loadOnIdChange = effect(() => {
    const _id = this.id();
    untracked(() => {
      this.tierSuggestion.set(null);
      this.submitPromptOpen.set(false);
      this.load();
    });
  });

  readonly canSubmit = computed(() =>
    this.quote()?.status === 'DRAFT' && this.lineItemCount() > 0 &&
    !this.rampPricingBlocked() && !this.lineEditInvalid()
  );

  /** A bound pending ramp may be amended; the server retires its approval and returns it to DRAFT. */
  readonly canEditLines = computed(() => {
    const quote = this.quote();
    return quote?.status === 'DRAFT' || quote?.status === 'REJECTED' ||
      (quote?.status === 'PENDING_APPROVAL' && quote.rampGovernance != null &&
        this.lineItems().some((line) => (line.schedule?.steps.length ?? 0) > 0));
  });

  /** Reprice after a commercial edit moves the pending ramp back to DRAFT. */
  readonly canCalculate = computed(() => this.quote()?.status === 'DRAFT' || this.quote()?.status === 'REJECTED');

  /**
   * Approve / Reject a review. A PENDING_APPROVAL quote is decided in the approvals inbox,
   * where approval-routing checks the approver's role (ADR-016 step 4); the quote API refuses it.
   */
  readonly canApproveReject = computed(() => this.quote()?.status === 'IN_REVIEW');

  readonly canSend = computed(() => this.quote()?.status === 'APPROVED' && !this.rampPricingBlocked() && !this.rampApprovalBlocked());

  readonly canAccept = computed(() => this.quote()?.status === 'SENT' && !this.rampPricingBlocked() && !this.rampApprovalBlocked());

  /** Expire only from SENT (matches quote-service). */
  readonly canExpire = computed(() => this.quote()?.status === 'SENT');

  /** Cancel when not ACCEPTED and not already CANCELLED. */
  readonly canCancel = computed(() => {
    const status = this.quote()?.status;
    return status != null && status !== 'ACCEPTED' && status !== 'CANCELLED';
  });

  /**
   * Soft-delete allowed for all statuses except ACCEPTED
   * (matches BE `QUOTE_ACCEPTED_NO_DELETE`). CANCELLED/EXPIRED/DRAFT allowed.
   */
  readonly canDelete = computed(() => {
    const status = this.quote()?.status;
    return status != null && status !== 'ACCEPTED';
  });

  readonly lineForm = this.fb.nonNullable.group({
    productExternalId: ['', FormValidators.requiredTrimmed],
    productName: [''],
    listPrice: [null as number | null, Validators.required],
    quantity: [
      1 as number | null,
      (control: AbstractControl<number | null>) =>
        control.value == null || Number.isInteger(control.value) ? null : { wholeNumber: true },
    ],
    notes: [''],
  });

  readonly editForm = this.fb.nonNullable.group({
    productName: [''],
    listPrice: [null as number | null, Validators.required],
    quantity: [1 as number | null, Validators.required],
  });

  /**
   * Signal mirror of `editForm`'s validity (Phase 4 dirty/line-error coordination).
   * Reactive forms don't expose status as a signal, so this tracks `statusChanges`.
   */
  private readonly editFormInvalid = signal(this.editForm.invalid);
  private readonly editFormStatusSync = this.editForm.statusChanges
    .pipe(takeUntilDestroyed())
    .subscribe(() => this.editFormInvalid.set(this.editForm.invalid));

  /** True while an open line edit is invalid; the parent workspace uses this to gate Submit. */
  readonly lineEditInvalid = computed(
    () => this.editingLineId() !== null && this.editFormInvalid(),
  );

  goBack(): void {
    void this.router.navigate(['/quotes']);
  }

  onResumeInWizard(): void {
    const current = this.quote();
    if (!current || !Number.isInteger(current.id) || current.id <= 0) {
      return;
    }
    void this.router.navigate(['/quotes', current.id, 'wizard']);
  }

  retry(): void {
    this.load();
  }

  clearActionError(): void {
    this.actionError.set(null);
  }

  /** After header PUT succeeds, child already calls getById; clear line edit state. */
  onHeaderSaved(): void {
    this.actionError.set(null);
    this.editingLineId.set(null);
  }

  onCalculate(): void {
    this.runQuoteAction(
      () => this.canCalculate(),
      (id) => this.quoteService.calculate(id),
      'Pricing recalculated.',
    );
  }

  tierAgentPanelState(): AgentPanelState {
    if (this.tierSuggestionLoading()) {
      return 'loading';
    }
    const envelope = this.tierSuggestion();
    if (!envelope) {
      return 'empty';
    }
    if (envelope.status === 'PENDING') {
      return 'loading';
    }
    if (envelope.status === 'READY' && envelope.suggestion) {
      return 'ready';
    }
    if (envelope.status === 'UNAVAILABLE') {
      return 'error';
    }
    return 'empty';
  }

  tierEvidence(): string[] {
    const suggestion = this.tierSuggestion()?.suggestion;
    if (!suggestion) {
      return [];
    }
    return [
      `Model ${suggestion.model}`,
      `Rubric ${suggestion.rubricVersion}`,
      'Never preselects or submits an approval tier',
    ];
  }

  onSuggestTier(): void {
    const id = this.quote()?.id;
    if (id == null || this.tierSuggestionLoading()) {
      return;
    }
    this.tierSuggestionLoading.set(true);
    this.quoteService.getTierSuggestion(id).subscribe({
      next: (envelope) => {
        this.tierSuggestion.set(envelope);
        this.tierSuggestionLoading.set(false);
      },
      // Advisory: a failure is "no suggestion", never an error banner.
      error: () => {
        this.tierSuggestion.set({ status: 'UNAVAILABLE', suggestion: null });
        this.tierSuggestionLoading.set(false);
      },
    });
  }

  protected onSubmitPromptProceed(): void {
    this.submitPromptOpen.set(false);
    this.onSubmit(true);
  }

  protected onSubmitPromptRevise(): void {
    this.submitPromptOpen.set(false);
    this.agentPanel()?.reveal();
  }

  /** The person's latest decision on the current tier advisory (client telemetry). */
  readonly tierDecision = computed(() => {
    const id = this.quote()?.id;
    const suggestion = this.tierSuggestion()?.suggestion;
    return id == null ? null : this.decisionAudit.latestFor('QUOTE', id, suggestion);
  });

  /**
   * Records the person's decision in client telemetry only. Nothing is selected or submitted; a dismissed advisory is
   * also cleared from the panel.
   */
  protected onTierAdvisoryDecided(decision: AdvisoryDecision): void {
    const id = this.quote()?.id;
    const suggestion = this.tierSuggestion()?.suggestion;
    if (id == null || !suggestion) {
      return;
    }
    this.decisionAudit.record({ recordType: 'QUOTE', recordId: id, area: 'approval-tier', suggestion, decision });
    if (decision.outcome === 'DISMISSED') {
      this.tierSuggestion.set(null);
    }
    this.notifications.info('Decision recorded (nothing submitted)');
  }

  private readonly tierThreshold = resolveAdvisoryThreshold(inject(ADVISORY_CONFIDENCE_THRESHOLDS), 'approval-tier');
  /** Whether the decision prompt is showing in front of Submit. */
  protected readonly submitPromptOpen = signal(false);

  /**
   * Submit first shows the decision prompt when a confident tier advisory is ready and the person has not decided on
   * it. The prompt never blocks: "Submit anyway" submits as asked.
   */
  onSubmit(skipPrompt = false): void {
    const envelope = this.tierSuggestion();
    if (
      !skipPrompt &&
      this.canSubmit() &&
      envelope?.status === 'READY' &&
      advisoryNeedsPrompt({
        suggestion: envelope.suggestion,
        decision: this.tierDecision()?.outcome,
        threshold: this.tierThreshold,
        disagrees: true,
      })
    ) {
      this.submitPromptOpen.set(true);
      return;
    }
    this.submitPromptOpen.set(false);
    const expectedVersion = this.quote()?.version ?? 0;
    this.runQuoteAction(
      () => this.canSubmit(),
      (id) => this.quoteService.submit(id, expectedVersion),
      'Quote submitted for approval.',
    );
  }

  onApprove(): void {
    this.runQuoteAction(
      () => this.canApproveReject(),
      (id) => this.quoteService.approve(id),
    );
  }

  onReject(): void {
    if (!this.canApproveReject() || this.actionBusy()) {
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    // H-CPQ-Q-005: a Material dialog collects the optional reason (was window.prompt).
    this.dialog
      .open(QuoteRejectDialogComponent, { width: '480px' })
      .afterClosed()
      .subscribe((result: QuoteRejectResult | undefined) => {
        if (!result) {
          return;
        }
        this.actionBusy.set(true);
        this.actionError.set(null);
        this.quoteService.reject(numericId, result.reason || undefined).subscribe({
          next: (updated) => {
            this.quoteService.selectedQuote.set(updated);
            this.editingLineId.set(null);
            this.actionBusy.set(false);
          },
          error: (err) => {
            this.actionBusy.set(false);
            this.actionError.set(httpErrorMessage(err));
          },
        });
      });
  }

  onSend(): void {
    this.runQuoteAction(
      () => this.canSend(),
      (id) => this.quoteService.send(id),
      'Quote sent to customer.',
    );
  }

  onAccept(): void {
    this.runQuoteAction(
      () => this.canAccept(),
      (id) => this.quoteService.accept(id),
    );
  }

  onExpire(): void {
    if (!this.canExpire() || this.actionBusy()) {
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '420px',
      data: {
        title: 'Expire quote',
        message: `Mark quote #${numericId} as expired? This applies only to SENT quotes.`,
        confirmText: 'Expire',
        cancelText: 'Keep',
        confirmColor: 'warn' as const,
      },
    });
    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.runQuoteAction(
        () => this.canExpire(),
        (id) => this.quoteService.expire(id),
      );
    });
  }

  onCancelQuote(): void {
    if (!this.canCancel() || this.actionBusy()) {
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '420px',
      data: {
        title: 'Cancel quote',
        message: `Cancel quote #${numericId}? Accepted quotes cannot be cancelled.`,
        confirmText: 'Cancel quote',
        cancelText: 'Keep',
        confirmColor: 'warn' as const,
      },
    });
    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.runQuoteAction(
        () => this.canCancel(),
        (id) => this.quoteService.cancel(id),
      );
    });
  }

  onClone(): void {
    if (this.actionBusy()) {
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '480px',
      data: {
        title: 'Clone quote',
        message:
          `Clone quote #${numericId} into a new DRAFT?\n\n` +
          'The backend copies the quote header and line items. ' +
          'Pricing waterfall and ARR are not copied — run Calculate on the clone.',
        confirmText: 'Clone',
        cancelText: 'Cancel',
        confirmColor: 'primary' as const,
      },
    });
    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.actionBusy.set(true);
      this.actionError.set(null);
      this.quoteService.cloneQuote(numericId).subscribe({
        next: (cloned) => {
          this.actionBusy.set(false);
          void this.router.navigate(['/quotes', cloned.id]);
        },
        error: (err) => {
          this.actionBusy.set(false);
          this.actionError.set(httpErrorMessage(err));
        },
      });
    });
  }

  /** Soft-delete via ConfirmDialog; blocked for ACCEPTED (BE QUOTE_ACCEPTED_NO_DELETE). */
  onDelete(): void {
    if (!this.canDelete() || this.actionBusy()) {
      return;
    }
    const quote = this.quote();
    const numericId = this.numericId();
    if (quote == null || numericId == null) {
      return;
    }
    const label = quote.quoteNumber ?? `Quote ${numericId}`;
    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '420px',
      data: {
        title: 'Delete quote',
        message: `Soft-delete "${quote.name}" (${label})? It will be removed from the active quote list.`,
        confirmText: 'Delete',
        cancelText: 'Cancel',
        confirmColor: 'warn' as const,
      },
    });
    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.actionBusy.set(true);
      this.actionError.set(null);
      this.quoteService.delete(numericId).subscribe({
        next: () => {
          this.actionBusy.set(false);
          this.quoteService.selectedQuote.set(null);
          void this.router.navigate(['/quotes']);
        },
        error: (err) => {
          this.actionBusy.set(false);
          this.actionError.set(httpErrorMessage(err));
        },
      });
    });
  }

  onAddLineItem(): void {
    if (!this.canEditLines() || this.lineForm.invalid || this.actionBusy()) {
      this.lineForm.markAllAsTouched();
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    const raw = this.lineForm.getRawValue();
    const request: LineItemCreateRequest = {
      productExternalId: raw.productExternalId.trim(),
      listPrice: Number(raw.listPrice),
      quantity:
        raw.quantity != null && Number.isFinite(raw.quantity)
          ? Number(raw.quantity)
          : 1,
    };
    const productName = raw.productName.trim();
    if (productName) {
      request.productName = productName;
    }
    const notes = raw.notes.trim();
    if (notes) {
      request.notes = notes;
    }
    const reprice = this.canAutoReprice();
    this.actionBusy.set(true);
    this.actionError.set(null);
    this.quoteService.addLineItem(numericId, request).subscribe({
      next: () => {
        this.lineForm.reset({
          productExternalId: '',
          productName: '',
          listPrice: null,
          quantity: 1,
          notes: '',
        });
        this.actionBusy.set(false);
        this.refreshAfterLineChange(numericId, reprice);
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
      },
    });
  }

  startLineEdit(line: QuoteLineItemDto): void {
    if (!this.canEditLines() || this.actionBusy()) {
      return;
    }
    this.editingLineId.set(line.id);
    this.editForm.setValue({
      productName: line.productName ?? '',
      listPrice: line.listPrice ?? null,
      quantity: line.quantity,
    });
  }

  cancelLineEdit(): void {
    this.editingLineId.set(null);
  }

  onSaveLineEdit(line: QuoteLineItemDto): void {
    if (!this.canEditLines() || this.editForm.invalid || this.actionBusy()) {
      this.editForm.markAllAsTouched();
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    const raw = this.editForm.getRawValue();
    const request: LineItemCreateRequest = {
      productExternalId: line.productExternalId,
      listPrice: Number(raw.listPrice),
      quantity:
        raw.quantity != null && Number.isFinite(raw.quantity)
          ? Number(raw.quantity)
          : 1,
    };
    const productName = raw.productName.trim();
    if (productName) {
      request.productName = productName;
    }
    if (line.schedule) {
      request.schedule = line.schedule;
    }
    // This endpoint replaces the line. The inline editor only changes name, price and quantity.
    if (line.productType != null) { request.productType = line.productType; }
    if (line.lineItemType != null) { request.lineItemType = line.lineItemType; }
    if (line.billingFrequency != null) { request.billingFrequency = line.billingFrequency; }
    if (line.unitOfMeasure != null) { request.unitOfMeasure = line.unitOfMeasure; }
    if (line.notes != null) { request.notes = line.notes; }
    request.sortOrder = line.sortOrder;
    const reprice = this.canAutoReprice();
    this.actionBusy.set(true);
    this.actionError.set(null);
    this.quoteService.updateLineItem(numericId, line.id, request).subscribe({
      next: (updatedLine) => {
        this.applyUpdatedLine(updatedLine);
        this.editingLineId.set(null);
        this.actionBusy.set(false);
        this.refreshAfterLineChange(numericId, reprice);
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
      },
    });
  }

  /** Patch the edited line in place so the row never renders stale pre-edit values while re-pricing runs or fails. */
  private applyUpdatedLine(updatedLine: QuoteLineItemDto | null | undefined): void {
    if (!updatedLine) {
      return;
    }
    this.quoteService.selectedQuote.update((current) => {
      if (!current?.lineItems) {
        return current;
      }
      return {
        ...current,
        lineItems: current.lineItems.map((item) =>
          item.id === updatedLine.id ? { ...item, ...updatedLine } : item,
        ),
      };
    });
  }

  onRemoveLineItem(line: QuoteLineItemDto): void {
    if (!this.canEditLines() || this.actionBusy()) {
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    const reprice = this.canAutoReprice();
    this.actionBusy.set(true);
    this.actionError.set(null);
    this.quoteService.removeLineItem(numericId, line.id).subscribe({
      next: () => {
        if (this.editingLineId() === line.id) {
          this.editingLineId.set(null);
        }
        this.lineSelection.deselect(line.id);
        this.actionBusy.set(false);
        this.refreshAfterLineChange(numericId, reprice);
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
      },
    });
  }

  /**
   * DRG-449 / BC-05-03. A line change on a flat DRAFT or REJECTED quote re-prices it on the server (calculate), so
   * the lines and totals shown are always pricing-service's. A ramp or continuation quote is left to the seller, who
   * checks its schedule against the term and runs Calculate; there the stale banner already blocks Submit.
   */
  private canAutoReprice(): boolean {
    const quote = this.quote();
    if (!quote || !this.canCalculate()) {
      return false;
    }
    const rampOrContinuation =
      quote.rampScheduleStale === true ||
      quote.rampGovernance != null ||
      !!quote.targetSubscriptionNumber ||
      this.lineItems().some((line) => (line.schedule?.steps.length ?? 0) > 0);
    return !rampOrContinuation;
  }

  /** Reload after a line change, re-pricing first when {@link canAutoReprice} held before the change. */
  private refreshAfterLineChange(numericId: number, reprice: boolean): void {
    if (!reprice) {
      this.quoteService.getById(numericId);
      return;
    }
    this.actionBusy.set(true);
    this.quoteService.calculate(numericId).subscribe({
      next: (priced) => {
        this.quoteService.selectedQuote.set(priced);
        this.actionBusy.set(false);
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(
          `The line change was saved, but automatic re-pricing failed: ${httpErrorMessage(err)} Use Calculate to retry.`,
        );
        this.quoteService.getById(numericId);
      },
    });
  }

  private runQuoteAction(
    canRun: () => boolean,
    call: (id: number) => ReturnType<QuoteService['approve']>,
    successMessage?: string,
  ): void {
    if (!canRun() || this.actionBusy()) {
      return;
    }
    const numericId = this.numericId();
    if (numericId == null) {
      return;
    }
    this.actionBusy.set(true);
    this.actionError.set(null);
    call(numericId).subscribe({
      next: (updated) => {
        this.quoteService.selectedQuote.set(updated);
        this.editingLineId.set(null);
        this.actionBusy.set(false);
        if (successMessage) {
          this.notifications.success(successMessage);
        }
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
      },
    });
  }

  /** Toggle a single line in the CDK SelectionModel. */
  toggleLineSelection(line: QuoteLineItemDto): void {
    this.lineSelection.toggle(line.id);
  }

  /** Select or clear every currently loaded line item. */
  toggleSelectAllLines(): void {
    if (this.allLinesSelected()) {
      this.lineSelection.clear();
      return;
    }
    this.lineSelection.setSelection(...this.lineItems().map((line) => line.id));
  }

  /** Remove the current selection in a single quote transaction. */
  onRemoveSelectedLines(): void {
    if (!this.canEditLines() || this.actionBusy() || this.lineSelection.isEmpty()) {
      return;
    }
    const numericId = this.numericId();
    const expectedQuoteVersion = this.quote()?.version;
    if (numericId == null) {
      return;
    }
    if (expectedQuoteVersion == null) {
      this.actionError.set('Reload the quote before removing selected lines.');
      return;
    }

    const lineItemIds = [...this.lineSelection.selected];
    const reprice = this.canAutoReprice();
    this.actionBusy.set(true);
    this.actionError.set(null);
    this.quoteService.bulkRemoveLineItems(numericId, { lineItemIds, expectedQuoteVersion }).subscribe({
      next: () => {
        this.lineSelection.clear();
        this.editingLineId.set(null);
        this.actionBusy.set(false);
        this.refreshAfterLineChange(numericId, reprice);
      },
      error: (err: unknown) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
        if ((err as { status?: number } | null)?.status === 409) {
          this.lineSelection.clear();
          this.editingLineId.set(null);
          this.quoteService.getById(numericId);
        }
      },
    });
  }

  /** Exposed for documents panel binding and action handlers. */
  numericId(): number | null {
    const numericId = Number(this.id());
    return Number.isFinite(numericId) ? numericId : null;
  }

  refreshAfterPrimaryChange(): void {
    const quoteId = this.numericId();
    if (quoteId !== null) {
      this.quoteService.getById(quoteId);
    }
  }

  private load(): void {
    this.actionError.set(null);
    this.editingLineId.set(null);
    this.lineSelection.clear();
    const numericId = this.numericId();
    if (numericId == null) {
      this.quoteService.selectedQuote.set(null);
      this.quoteService.error.set('Invalid quote id');
      this.quoteService.loading.set(false);
      return;
    }
    this.quoteService.selectedQuote.set(null);
    this.quoteService.getById(numericId);
  }
}
