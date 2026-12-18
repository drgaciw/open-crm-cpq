import { DecimalPipe, NgTemplateOutlet } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { EmptyStateComponent } from '@frontend/shared-ui';
import {
  DIRTY_REVISION_BLOCKER,
  blankContextDraft,
  classifyAction,
  compareContextBlockers,
  comparisonIsFresh,
  definitionBlockers,
  describePolicy,
  endpointBlocker,
  namedSeatPolicyTemplate,
  rollbackState,
  toCompareContexts,
} from './managed-policy.logic';
import type {
  ClassifiedAction,
  ConditionField,
  ConditionOperator,
  ConflictPolicy,
  ManagedCompareResponse,
  ManagedContextDraft,
  ManagedEndpointAction,
  PolicyCondition,
  PolicyDecision,
  PolicyDefinition,
  PolicyRevision,
  TierAction,
} from './managed-policy.models';
import { ManagedPolicyService } from './managed-policy.service';

interface StoredComparison {
  revisionId: number;
  digest: string;
  contextKey: string;
  response: ManagedCompareResponse;
}

const TIER_ACTIONS: readonly { action: TierAction; label: string }[] = [
  { action: 'PERCENT_OFF', label: 'Percent off' },
  { action: 'FIXED_OFF', label: 'Amount off' },
  { action: 'OVERRIDE', label: 'Override' },
  { action: 'SURCHARGE', label: 'Surcharge' },
  { action: 'GRADUATED', label: 'Marginal price' },
];

const CONDITION_FIELDS: readonly { field: ConditionField; label: string }[] = [
  { field: 'PRODUCT', label: 'Product' },
  { field: 'REGION', label: 'Region' },
  { field: 'SEGMENT', label: 'Segment' },
  { field: 'DEAL_TYPE', label: 'Deal type' },
];

const WORKFLOW: readonly ManagedEndpointAction[] = ['submit', 'approve', 'publish', 'compare'];

@Component({
  selector: 'cpq-managed-policies',
  standalone: true,
  imports: [
    DecimalPipe,
    EmptyStateComponent,
    NgTemplateOutlet,
    MatButtonModule,
    MatButtonToggleModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="managed-policies" aria-labelledby="managed-policies-title" data-testid="managed-policies">
      <h1 id="managed-policies-title">Managed pricing policies</h1>

      @if (loading()) {
        <div class="loading" role="status" aria-live="polite">
          <mat-spinner diameter="36"></mat-spinner>
          <span>Loading revision history</span>
        </div>
      } @else if (historyError(); as message) {
        <app-empty-state
          icon=""
          title="Managed policies unavailable"
          [message]="message"
          actionLabel="Try again"
          (action)="reload()"
        />
      } @else {
        <ng-container *ngTemplateOutlet="policyWorkspace" />
      }
    </section>

    <ng-template #policyWorkspace>
      <p>
        Review tenant snapshots of line pricing, compare a draft with what is published, and
        send a revision through approval. Saving a new draft invalidates previous pending
        approvals for this policy key.
      </p>

      @if (error(); as message) {
        <div class="banner-error" role="alert">
          <span>{{ message }}</span>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
        </div>
      }

      <div class="layout">
        <section aria-labelledby="history-heading">
          <h2 id="history-heading">Revision history</h2>
          @if (revisions().length === 0) {
            <p>No managed revisions yet.</p>
          } @else {
            <ul data-testid="history-list">
              @for (rev of revisions(); track rev.id) {
                <li>
                  <button
                    mat-stroked-button
                    type="button"
                    [attr.aria-pressed]="selectedId() === rev.id"
                    (click)="selectRevision(rev)"
                  >
                    {{ rev.definition.name }} v{{ rev.version }} {{ rev.status }}
                  </button>
                </li>
              }
            </ul>
          }
        </section>

        <section aria-labelledby="review-heading" data-testid="review-panel">
          <h2 id="review-heading">Review</h2>
          @if (selected(); as rev) {
            <p>Revisions are immutable. Rollback clones a published or superseded snapshot into a new draft.</p>
            <dl>
              <div><dt>Status</dt><dd>{{ rev.status }}</dd></div>
              <div><dt>Version</dt><dd>{{ rev.version }}</dd></div>
              <div><dt>Author</dt><dd>{{ rev.author || 'Unknown' }}</dd></div>
              <div><dt>Approver</dt><dd>{{ rev.approver || 'None' }}</dd></div>
              <div><dt>Digest</dt><dd>{{ rev.digest }}</dd></div>
            </dl>
            <p data-testid="review-example">{{ savedExample() }}</p>
          } @else {
            <p>Select a revision to review its saved snapshot.</p>
          }
        </section>

        <section aria-labelledby="editor-heading">
          <h2 id="editor-heading">Working copy</h2>
          <p>The example below updates as you edit. It describes the pricing policy in words.</p>
          <button mat-stroked-button type="button" (click)="applyNamedSeat()">Use named seat template</button>

          <div class="fields">
            <mat-form-field appearance="outline">
              <mat-label>Policy key</mat-label>
              <input matInput data-testid="policy-key" [value]="draft().key" (input)="setText('key', $event)" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Policy name</mat-label>
              <input matInput data-testid="policy-name" [value]="draft().name" (input)="setText('name', $event)" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Effective date</mat-label>
              <input matInput type="date" [value]="draft().effectiveDate" (input)="setText('effectiveDate', $event)" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Expiration date</mat-label>
              <input
                matInput
                type="date"
                [value]="draft().expirationDate || ''"
                (input)="setOptionalText('expirationDate', $event)"
              />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Region</mat-label>
              <input matInput [value]="draft().region || ''" (input)="setOptionalText('region', $event)" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Segment</mat-label>
              <input matInput [value]="draft().segment || ''" (input)="setOptionalText('segment', $event)" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Deal type</mat-label>
              <input matInput [value]="draft().dealType || ''" (input)="setOptionalText('dealType', $event)" />
            </mat-form-field>
          </div>

          <button mat-stroked-button type="button" (click)="addDecision()">Add decision</button>

          @for (rule of draft().rules; track $index; let ruleIndex = $index) {
            <fieldset>
              <legend>Decision {{ ruleIndex + 1 }}</legend>
              <div class="fields">
                <mat-form-field appearance="outline">
                  <mat-label>Decision key</mat-label>
                  <input matInput [value]="rule.key" (input)="setRuleText(ruleIndex, 'key', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Decision name</mat-label>
                  <input matInput [value]="rule.name" (input)="setRuleText(ruleIndex, 'name', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Explanation code</mat-label>
                  <input matInput [value]="rule.explanationCode" (input)="setRuleText(ruleIndex, 'explanationCode', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Line item type</mat-label>
                  <input
                    matInput
                    [attr.data-testid]="'line-type-' + ruleIndex"
                    [value]="rule.lineItemType"
                    (input)="setRuleText(ruleIndex, 'lineItemType', $event)"
                  />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Priority</mat-label>
                  <input matInput type="number" [value]="rule.priority" (input)="setRuleNumber(ruleIndex, 'priority', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Minimum months</mat-label>
                  <input
                    matInput
                    type="number"
                    [value]="rule.minimumMonths"
                    (input)="setRuleNumber(ruleIndex, 'minimumMonths', $event)"
                  />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Floor</mat-label>
                  <input
                    matInput
                    type="number"
                    [attr.data-testid]="'floor-' + ruleIndex"
                    [value]="rule.floor ?? ''"
                    (input)="setBound(ruleIndex, 'floor', $event)"
                  />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Ceiling</mat-label>
                  <input matInput type="number" [value]="rule.ceiling ?? ''" (input)="setBound(ruleIndex, 'ceiling', $event)" />
                </mat-form-field>
              </div>

              <div role="group" [attr.aria-label]="'Stacking for decision ' + (ruleIndex + 1)">
                <mat-button-toggle
                  [checked]="rule.conflictPolicy === 'EXCLUSIVE'"
                  (click)="setConflict(ruleIndex, 'EXCLUSIVE')"
                >
                  Exclusive
                </mat-button-toggle>
                <mat-button-toggle
                  [checked]="rule.conflictPolicy === 'STACK'"
                  [attr.data-testid]="'conflict-stack-' + ruleIndex"
                  (click)="setConflict(ruleIndex, 'STACK')"
                >
                  Stack
                </mat-button-toggle>
              </div>

              <h3>Tiers</h3>
              @for (tier of rule.tiers; track $index; let tierIndex = $index) {
                <div class="tier">
                  <mat-form-field appearance="outline">
                    <mat-label>Minimum quantity</mat-label>
                    <input
                      matInput
                      type="number"
                      [value]="tier.minimumQuantity"
                      (input)="setTierQuantity(ruleIndex, tierIndex, $event)"
                    />
                  </mat-form-field>
                  <div role="group" [attr.aria-label]="'Tier ' + (tierIndex + 1) + ' action'">
                    @for (choice of tierActions; track choice.action) {
                      <mat-button-toggle
                        [checked]="tier.action === choice.action"
                        [attr.data-testid]="'tier-' + choice.action.toLowerCase() + '-' + ruleIndex + '-' + tierIndex"
                        (click)="setTierAction(ruleIndex, tierIndex, choice.action)"
                      >
                        {{ choice.label }}
                      </mat-button-toggle>
                    }
                  </div>
                  <mat-form-field appearance="outline">
                    <mat-label>Value</mat-label>
                    <input matInput type="number" [value]="tier.value" (input)="setTierValue(ruleIndex, tierIndex, $event)" />
                  </mat-form-field>
                  <button mat-button type="button" [attr.aria-label]="'Remove tier ' + (tierIndex + 1)" (click)="removeTier(ruleIndex, tierIndex)">
                    Remove tier
                  </button>
                </div>
              }
              <button mat-stroked-button type="button" (click)="addTier(ruleIndex)">Add tier</button>

              <h3>Conditions</h3>
              <ng-container
                *ngTemplateOutlet="conditionNode; context: { $implicit: rule.condition, ruleIndex: ruleIndex, path: emptyPath }"
              />
            </fieldset>
          }

          <p data-testid="policy-example" aria-live="polite">{{ example() }}</p>
        </section>

        <section aria-labelledby="compare-heading">
          <h2 id="compare-heading">Draft and published comparison</h2>
          <p>Add one or many pricing contexts. Delta is the candidate extended price minus the baseline, per currency.</p>
          @for (ctx of contexts(); track $index; let contextIndex = $index) {
            <fieldset>
              <legend>Pricing context {{ contextIndex + 1 }}</legend>
              <div class="fields">
                <mat-form-field appearance="outline">
                  <mat-label>Customer</mat-label>
                  <input
                    matInput
                    [attr.data-testid]="'context-customer-' + contextIndex"
                    [value]="ctx.customerExternalId"
                    (input)="setContextText(contextIndex, 'customerExternalId', $event)"
                  />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Quote</mat-label>
                  <input matInput [value]="ctx.quoteExternalId" (input)="setContextText(contextIndex, 'quoteExternalId', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Context region</mat-label>
                  <input matInput [value]="ctx.region" (input)="setContextText(contextIndex, 'region', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Currency</mat-label>
                  <input
                    matInput
                    [attr.data-testid]="'context-currency-' + contextIndex"
                    [value]="ctx.currency"
                    (input)="setContextText(contextIndex, 'currency', $event)"
                  />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Term months</mat-label>
                  <input matInput type="number" [value]="ctx.durationInMonths ?? ''" (input)="setContextMonths(contextIndex, $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Pricing date</mat-label>
                  <input matInput type="date" [value]="ctx.pricingDate" (input)="setContextText(contextIndex, 'pricingDate', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Term start</mat-label>
                  <input matInput type="date" [value]="ctx.termStartDate" (input)="setContextText(contextIndex, 'termStartDate', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Subscription type</mat-label>
                  <input
                    matInput
                    [value]="ctx.subscriptionType"
                    (input)="setContextText(contextIndex, 'subscriptionType', $event)"
                  />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Context segment</mat-label>
                  <input matInput [value]="ctx.segment" (input)="setContextText(contextIndex, 'segment', $event)" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Context deal type</mat-label>
                  <input matInput [value]="ctx.dealType" (input)="setContextText(contextIndex, 'dealType', $event)" />
                </mat-form-field>
              </div>
              @for (line of ctx.lines; track $index; let lineIndex = $index) {
                <div class="fields">
                  <mat-form-field appearance="outline">
                    <mat-label>Product</mat-label>
                    <input
                      matInput
                      [attr.data-testid]="'context-product-' + contextIndex + '-' + lineIndex"
                      [value]="line.productExternalId"
                      (input)="setLineText(contextIndex, lineIndex, 'productExternalId', $event)"
                    />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Context line type</mat-label>
                    <input
                      matInput
                      [value]="line.lineItemType"
                      (input)="setLineText(contextIndex, lineIndex, 'lineItemType', $event)"
                    />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Quantity</mat-label>
                    <input
                      matInput
                      type="number"
                      [attr.data-testid]="'context-quantity-' + contextIndex + '-' + lineIndex"
                      [value]="line.quantity ?? ''"
                      (input)="setLineQuantity(contextIndex, lineIndex, $event)"
                    />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>List price override</mat-label>
                    <input
                      matInput
                      type="number"
                      [value]="line.listPriceOverride ?? ''"
                      (input)="setLinePrice(contextIndex, lineIndex, $event)"
                    />
                  </mat-form-field>
                </div>
              }
            </fieldset>
          }
          <button mat-stroked-button type="button" (click)="addContext()">Add pricing context</button>
          <button
            mat-flat-button
            color="primary"
            type="button"
            data-testid="compare-button"
            [disabled]="compareState().availability !== 'ready'"
            [attr.data-availability]="compareState().availability"
            (click)="compare()"
          >
            Compare with published
          </button>

          @if (visibleComparison(); as stored) {
            <p data-testid="live-flag">
              {{ stored.response.liveEnabled ? 'Live pricing is on' : 'Live pricing is off' }}
            </p>
            <table data-testid="compare-results">
              <caption>Draft compared with the published snapshot</caption>
              <thead>
                <tr>
                  <th scope="col">Currency</th>
                  <th scope="col">Baseline</th>
                  <th scope="col">Candidate</th>
                  <th scope="col">Candidate minus baseline</th>
                  <th scope="col">Result</th>
                </tr>
              </thead>
              <tbody>
                @for (row of stored.response.results; track $index) {
                  <tr data-testid="compare-row">
                    <td>{{ row.currency }}</td>
                    <td>{{ (row.baseline?.waterfall?.netPrice | number:'1.2-2') ?? '—' }}</td>
                    <td>{{ (row.candidate?.waterfall?.netPrice | number:'1.2-2') ?? '—' }}</td>
                    <td>{{ row.delta ?? '—' }}</td>
                    <td>
                      @if (row.error) {
                        <span class="reason-blocked" role="alert">Blocked: {{ row.error }}</span>
                      } @else {
                        <span>Compared</span>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
            <p>
              Totals
              @for (entry of totalEntries(stored.response.totals); track entry.currency) {
                <span>{{ entry.currency }} {{ entry.amount }}</span>
              }
            </p>
          }
        </section>

        <section aria-labelledby="workflow-heading">
          <h2 id="workflow-heading">Review workflow</h2>
          <div id="blockers" data-testid="blockers" role="status" aria-live="polite">
            <h3>Blockers</h3>
            @if (blockerMessages().length === 0) {
              <p>No blockers.</p>
            } @else {
              <ul>
                @for (reason of blockerMessages(); track $index) {
                  <li class="reason-blocked">Blocked: {{ reason }}</li>
                }
              </ul>
            }
          </div>
          <div id="unavailable-actions" data-testid="unavailable-actions">
            <h3>Unavailable actions</h3>
            @if (unavailableMessages().length === 0) {
              <p>Every workflow action is available.</p>
            } @else {
              <ul>
                @for (reason of unavailableMessages(); track $index) {
                  <li class="reason-disabled">Unavailable: {{ reason }}</li>
                }
              </ul>
            }
          </div>

          <div class="actions">
            <button
              mat-stroked-button
              type="button"
              data-testid="save-draft"
              [disabled]="saveState().availability !== 'ready'"
              [attr.data-availability]="saveState().availability"
              (click)="saveDraft()"
            >
              Save as new draft
            </button>
            <button
              mat-flat-button
              color="primary"
              type="button"
              data-testid="submit-button"
              [disabled]="submitState().availability !== 'ready'"
              [attr.data-availability]="submitState().availability"
              (click)="runAction('submit')"
            >
              Submit for review
            </button>
            <button
              mat-flat-button
              type="button"
              data-testid="approve-button"
              [disabled]="approveState().availability !== 'ready'"
              [attr.data-availability]="approveState().availability"
              (click)="runAction('approve')"
            >
              Approve
            </button>
            <button
              mat-flat-button
              type="button"
              data-testid="publish-button"
              [disabled]="publishState().availability !== 'ready'"
              [attr.data-availability]="publishState().availability"
              (click)="runAction('publish')"
            >
              Publish
            </button>
            <button
              mat-stroked-button
              type="button"
              data-testid="rollback-button"
              [disabled]="rollback().availability !== 'ready'"
              [attr.data-availability]="rollback().availability"
              (click)="prepareRollback()"
            >
              Prepare rollback
            </button>
          </div>
        </section>
      </div>
    </ng-template>

    <ng-template #conditionNode let-condition let-ruleIndex="ruleIndex" let-path="path">
      @if (!condition) {
        <div class="condition-actions">
          <button mat-stroked-button type="button" data-testid="add-all-group" (click)="addGroup(ruleIndex, path, 'ALL')">
            Add all-of group
          </button>
          <button mat-stroked-button type="button" data-testid="add-any-group" (click)="addGroup(ruleIndex, path, 'ANY')">
            Add any-of group
          </button>
          <button mat-stroked-button type="button" data-testid="add-comparison" (click)="addComparison(ruleIndex, path)">
            Add comparison
          </button>
        </div>
      } @else {
        <fieldset>
          <legend>{{ groupLegend(condition.operator) }}</legend>
          @if (condition.operator === 'EQ') {
            <div role="group" [attr.aria-label]="'Comparison field ' + pathLabel(path)">
              @for (choice of conditionFields; track choice.field) {
                <mat-button-toggle
                  [checked]="condition.field === choice.field"
                  (click)="setConditionField(ruleIndex, path, choice.field)"
                >
                  {{ choice.label }}
                </mat-button-toggle>
              }
            </div>
            <mat-form-field appearance="outline">
              <mat-label>Comparison value</mat-label>
              <input
                matInput
                [attr.data-testid]="'condition-value-' + pathLabel(path)"
                [value]="condition.value || ''"
                (input)="setConditionValue(ruleIndex, path, $event)"
              />
            </mat-form-field>
          } @else {
            @for (child of condition.children ?? []; track $index) {
              <ng-container
                *ngTemplateOutlet="conditionNode; context: { $implicit: child, ruleIndex: ruleIndex, path: childPath(path, $index) }"
              />
            }
            @if (path.length === 0) {
              <button mat-stroked-button type="button" data-testid="add-any-root" (click)="addGroup(ruleIndex, path, 'ANY')">
                Add any-of group
              </button>
            }
            <button mat-stroked-button type="button" (click)="addGroup(ruleIndex, path, 'ALL')">Add nested all-of</button>
            <button mat-stroked-button type="button" (click)="addComparison(ruleIndex, path)">Add comparison</button>
          }
          <button mat-button type="button" aria-label="Remove condition" (click)="removeCondition(ruleIndex, path)">
            Remove condition
          </button>
        </fieldset>
      }
    </ng-template>
  `,
  styles: [
    `
      :host {
        display: block;
      }
      .layout,
      .fields,
      .actions,
      .tier,
      .condition-actions {
        display: flex;
        flex-wrap: wrap;
        gap: 0.75rem;
        align-items: center;
      }
      .layout {
        flex-direction: column;
        align-items: stretch;
      }
      section {
        display: flex;
        flex-direction: column;
        gap: 0.75rem;
      }
      fieldset {
        border: 1px solid #d0d7de;
        margin: 0;
        padding: 0.75rem;
      }
      ul {
        list-style: none;
        padding: 0;
        display: flex;
        flex-direction: column;
        gap: 0.5rem;
      }
      .reason-blocked {
        border-left: 4px solid #8a5a00;
        font-weight: 700;
        padding-left: 0.75rem;
      }
      .reason-disabled {
        border-left: 4px solid #5f6b7a;
        font-style: italic;
        padding-left: 0.75rem;
      }
      .banner-error {
        border-left: 4px solid #8a1c13;
        padding: 0.75rem;
      }
      button:focus-visible,
      input:focus-visible {
        outline: 2px solid #0b5cab;
        outline-offset: 2px;
      }
      table {
        border-collapse: collapse;
        width: 100%;
      }
      th,
      td {
        border-bottom: 1px solid #d0d7de;
        text-align: left;
        padding: 0.4rem;
      }
      .loading {
        display: flex;
        gap: 0.75rem;
        align-items: center;
      }
    `,
  ],
})
export class ManagedPoliciesComponent implements OnInit {
  private readonly service = inject(ManagedPolicyService);

  readonly tierActions = TIER_ACTIONS;
  readonly conditionFields = CONDITION_FIELDS;
  readonly emptyPath: readonly number[] = [];

  readonly revisions = signal<PolicyRevision[]>([]);
  readonly selectedId = signal<number | null>(null);
  readonly draft = signal<PolicyDefinition>(emptyPolicy());
  readonly loadedSnapshot = signal<string | null>(null);
  readonly contexts = signal<ManagedContextDraft[]>([blankContextDraft()]);
  readonly comparison = signal<StoredComparison | null>(null);
  readonly loading = signal(false);
  protected readonly historyError = signal<string | null>(null);
  readonly error = signal<string | null>(null);

  readonly selected = computed(() => this.revisions().find((row) => row.id === this.selectedId()) ?? null);
  readonly dirty = computed(() => {
    const snapshot = this.loadedSnapshot();
    return snapshot !== null && JSON.stringify(this.draft()) !== snapshot;
  });
  readonly example = computed(() => describePolicy(this.draft()));
  readonly savedExample = computed(() => {
    const selected = this.selected();
    return selected ? describePolicy(selected.definition) : '';
  });
  readonly definitionIssues = computed(() => definitionBlockers(this.draft()));
  readonly contextIssues = computed(() => compareContextBlockers(this.contexts()));
  readonly fresh = computed(() => this.comparisonFresh());
  readonly visibleComparison = computed(() => {
    const selected = this.selected();
    const stored = this.comparison();
    if (!selected || !stored || stored.revisionId !== selected.id) {
      return null;
    }
    return stored;
  });
  readonly blockerMessages = computed(() => this.collectBlockers());
  readonly unavailableMessages = computed(() => this.collectUnavailable());
  readonly submitState = computed(() => this.stateFor('submit'));
  readonly approveState = computed(() => this.stateFor('approve'));
  readonly publishState = computed(() => this.stateFor('publish'));
  readonly compareState = computed(() => this.stateFor('compare'));
  readonly rollback = computed(() => rollbackState(this.selected()?.status ?? null));
  readonly saveState = computed((): ClassifiedAction => {
    const issues = this.definitionIssues();
    if (issues.length > 0) {
      return { availability: 'blocked', reason: issues[0] ?? DIRTY_REVISION_BLOCKER };
    }
    return { availability: 'ready', reason: null };
  });

  ngOnInit(): void {
    this.reload();
  }

  clearError(): void {
    this.error.set(null);
  }

  selectRevision(rev: PolicyRevision): void {
    this.selectedId.set(rev.id);
    const copy = structuredClone(rev.definition);
    this.draft.set(copy);
    this.loadedSnapshot.set(JSON.stringify(copy));
    this.comparison.set(null);
  }

  applyNamedSeat(): void {
    this.draft.set(namedSeatPolicyTemplate(today()));
  }

  addDecision(): void {
    this.updateDraft((draft) => {
      draft.rules.push(emptyDecision());
    });
  }

  addTier(ruleIndex: number): void {
    this.updateRule(ruleIndex, (rule) => {
      rule.tiers.push({ minimumQuantity: 1, action: 'PERCENT_OFF', value: 0 });
    });
  }

  removeTier(ruleIndex: number, tierIndex: number): void {
    this.updateRule(ruleIndex, (rule) => {
      rule.tiers.splice(tierIndex, 1);
    });
  }

  addContext(): void {
    this.contexts.update((rows) => [...rows, blankContextDraft()]);
  }

  setText(field: 'key' | 'name' | 'effectiveDate', event: Event): void {
    const value = inputText(event);
    this.updateDraft((draft) => {
      draft[field] = value;
    });
  }

  setOptionalText(
    field: 'expirationDate' | 'region' | 'segment' | 'dealType',
    event: Event,
  ): void {
    const value = inputText(event).trim();
    this.updateDraft((draft) => {
      draft[field] = value ? value : null;
    });
  }

  setRuleText(
    ruleIndex: number,
    field: 'key' | 'name' | 'explanationCode' | 'lineItemType',
    event: Event,
  ): void {
    const value = inputText(event);
    this.updateRule(ruleIndex, (rule) => {
      rule[field] = value;
    });
  }

  setRuleNumber(ruleIndex: number, field: 'priority' | 'minimumMonths', event: Event): void {
    const value = inputNumber(event) ?? 0;
    this.updateRule(ruleIndex, (rule) => {
      rule[field] = value;
    });
  }

  setBound(ruleIndex: number, field: 'floor' | 'ceiling', event: Event): void {
    const value = inputNumber(event);
    this.updateRule(ruleIndex, (rule) => {
      rule[field] = value;
    });
  }

  setConflict(ruleIndex: number, policy: ConflictPolicy): void {
    this.updateRule(ruleIndex, (rule) => {
      rule.conflictPolicy = policy;
    });
  }

  setTierAction(ruleIndex: number, tierIndex: number, action: TierAction): void {
    this.updateRule(ruleIndex, (rule) => {
      const tier = rule.tiers[tierIndex];
      if (tier) {
        tier.action = action;
      }
    });
  }

  setTierQuantity(ruleIndex: number, tierIndex: number, event: Event): void {
    const value = inputNumber(event) ?? 0;
    this.updateRule(ruleIndex, (rule) => {
      const tier = rule.tiers[tierIndex];
      if (tier) {
        tier.minimumQuantity = value;
      }
    });
  }

  setTierValue(ruleIndex: number, tierIndex: number, event: Event): void {
    const value = inputNumber(event) ?? 0;
    this.updateRule(ruleIndex, (rule) => {
      const tier = rule.tiers[tierIndex];
      if (tier) {
        tier.value = value;
      }
    });
  }

  addGroup(ruleIndex: number, path: readonly number[], operator: 'ALL' | 'ANY'): void {
    this.updateRule(ruleIndex, (rule) => {
      const created = groupWithChild(operator);
      if (path.length === 0) {
        if (!rule.condition) {
          rule.condition = created;
          return;
        }
        if (rule.condition.operator !== 'EQ') {
          rule.condition.children = [...(rule.condition.children ?? []), created];
        }
        return;
      }
      const parent = conditionAt(rule.condition ?? null, path);
      if (parent && parent.operator !== 'EQ') {
        parent.children = [...(parent.children ?? []), created];
      }
    });
  }

  addComparison(ruleIndex: number, path: readonly number[]): void {
    this.updateRule(ruleIndex, (rule) => {
      const created = eqLeaf('PRODUCT');
      if (path.length === 0) {
        rule.condition = rule.condition ?? created;
        return;
      }
      const parent = conditionAt(rule.condition ?? null, path);
      if (parent && parent.operator !== 'EQ') {
        parent.children = [...(parent.children ?? []), created];
      }
    });
  }

  setConditionField(ruleIndex: number, path: readonly number[], field: ConditionField): void {
    this.updateRule(ruleIndex, (rule) => {
      const node = conditionAt(rule.condition ?? null, path);
      if (node?.operator === 'EQ') {
        node.field = field;
      }
    });
  }

  setConditionValue(ruleIndex: number, path: readonly number[], event: Event): void {
    const value = inputText(event);
    this.updateRule(ruleIndex, (rule) => {
      const node = conditionAt(rule.condition ?? null, path);
      if (node?.operator === 'EQ') {
        node.value = value;
      }
    });
  }

  removeCondition(ruleIndex: number, path: readonly number[]): void {
    this.updateRule(ruleIndex, (rule) => {
      if (path.length === 0) {
        rule.condition = null;
        return;
      }
      const parentPath = path.slice(0, -1);
      const index = path[path.length - 1] ?? 0;
      const parent = parentPath.length === 0 ? rule.condition : conditionAt(rule.condition ?? null, parentPath);
      parent?.children?.splice(index, 1);
    });
  }

  childPath(path: readonly number[], index: number): number[] {
    return [...path, index];
  }

  pathLabel(path: readonly number[]): string {
    return path.join('-');
  }

  groupLegend(operator: ConditionOperator): string {
    switch (operator) {
      case 'ALL':
        return 'All of the following';
      case 'ANY':
        return 'Any of the following';
      case 'EQ':
        return 'Comparison';
      default:
        return unexpectedOperator(operator);
    }
  }

  setContextText(
    contextIndex: number,
    field: 'customerExternalId' | 'quoteExternalId' | 'region' | 'currency' | 'pricingDate' | 'termStartDate' | 'subscriptionType' | 'segment' | 'dealType',
    event: Event,
  ): void {
    const value = inputText(event);
    this.updateContext(contextIndex, (ctx) => {
      ctx[field] = value;
    });
  }

  setContextMonths(contextIndex: number, event: Event): void {
    const value = inputNumber(event);
    this.updateContext(contextIndex, (ctx) => {
      ctx.durationInMonths = value;
    });
  }

  setLineText(
    contextIndex: number,
    lineIndex: number,
    field: 'productExternalId' | 'lineItemType',
    event: Event,
  ): void {
    const value = inputText(event);
    this.updateContext(contextIndex, (ctx) => {
      const line = ctx.lines[lineIndex];
      if (line) {
        line[field] = value;
      }
    });
  }

  setLineQuantity(contextIndex: number, lineIndex: number, event: Event): void {
    const value = inputNumber(event);
    this.updateContext(contextIndex, (ctx) => {
      const line = ctx.lines[lineIndex];
      if (line) {
        line.quantity = value;
      }
    });
  }

  setLinePrice(contextIndex: number, lineIndex: number, event: Event): void {
    const value = inputNumber(event);
    this.updateContext(contextIndex, (ctx) => {
      const line = ctx.lines[lineIndex];
      if (line) {
        line.listPriceOverride = value;
      }
    });
  }

  totalEntries(totals: Record<string, number>): { currency: string; amount: number }[] {
    return Object.entries(totals).map(([currency, amount]) => ({ currency, amount }));
  }

  saveDraft(): void {
    if (this.saveState().availability !== 'ready') {
      return;
    }
    this.service.create(structuredClone(this.draft())).subscribe({
      next: (created) => this.adopt(created, false),
      error: (err: unknown) => this.error.set(errorMessage(err)),
    });
  }

  runAction(action: 'submit' | 'approve' | 'publish'): void {
    const selected = this.selected();
    const state = this.stateFor(action);
    if (!selected || state.availability !== 'ready') {
      return;
    }
    const request =
      action === 'submit'
        ? this.service.submit(selected.id, selected.digest)
        : action === 'approve'
          ? this.service.approve(selected.id, selected.digest)
          : this.service.publish(selected.id, selected.digest);
    request.subscribe({
      next: (created) => this.adopt(created, created.digest === selected.digest),
      error: (err: unknown) => this.error.set(errorMessage(err)),
    });
  }

  prepareRollback(): void {
    const selected = this.selected();
    if (!selected || rollbackState(selected.status).availability !== 'ready') {
      return;
    }
    this.service.create(structuredClone(selected.definition)).subscribe({
      next: (created) => this.adopt(created, false),
      error: (err: unknown) => this.error.set(errorMessage(err)),
    });
  }

  private comparisonRequest = 0;

  compare(): void {
    const selected = this.selected();
    if (!selected || this.compareState().availability !== 'ready') {
      return;
    }
    const contexts = toCompareContexts(this.contexts());
    const request = ++this.comparisonRequest;
    this.comparison.set(null);
    this.error.set(null);
    this.service.compare(selected.id, selected.digest, contexts).subscribe({
      next: (response) => {
        if (request !== this.comparisonRequest || this.selected()?.id !== selected.id) return;
        this.comparison.set({
          revisionId: selected.id,
          digest: selected.digest,
          contextKey: JSON.stringify(contexts),
          response,
        });
      },
      error: (err: unknown) => {
        if (request === this.comparisonRequest && this.selected()?.id === selected.id) {
          this.error.set(errorMessage(err));
        }
      },
    });
  }

  protected reload(): void {
    if (this.loading()) return;
    this.historyError.set(null);
    this.loading.set(true);
    this.service.list().subscribe({
      next: (rows) => {
        this.revisions.set(rows);
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.historyError.set(errorMessage(err));
        this.loading.set(false);
      },
    });
  }

  private adopt(revision: PolicyRevision, keepComparison: boolean): void {
    this.revisions.update((rows) => {
      const index = rows.findIndex((row) => row.id === revision.id);
      if (index < 0) {
        return [revision, ...rows];
      }
      const next = [...rows];
      next[index] = revision;
      return next;
    });
    this.selectedId.set(revision.id);
    const copy = structuredClone(revision.definition);
    this.draft.set(copy);
    this.loadedSnapshot.set(JSON.stringify(copy));
    if (!keepComparison) {
      this.comparison.set(null);
    }
  }

  private stateFor(action: ManagedEndpointAction): ClassifiedAction {
    return classifyAction(action, this.selected()?.actions, this.blockerFor(action));
  }

  private blockerFor(action: ManagedEndpointAction): string | null {
    return endpointBlocker({
      action,
      dirty: this.dirty(),
      fresh: this.fresh(),
      liveEnabled: this.visibleComparison()?.response.liveEnabled ?? null,
      contextIssues: this.contextIssues(),
    });
  }

  private comparisonFresh(): boolean {
    const selected = this.selected();
    const stored = this.comparison();
    if (!selected || !stored || this.dirty()) {
      return false;
    }
    if (stored.revisionId !== selected.id || stored.digest !== selected.digest) {
      return false;
    }
    if (stored.contextKey !== JSON.stringify(toCompareContexts(this.contexts()))) {
      return false;
    }
    return stored.response.results.length === this.contexts().length && comparisonIsFresh(stored.response);
  }

  private collectBlockers(): string[] {
    const actions = this.selected()?.actions ?? [];
    const messages = [...this.definitionIssues()];
    if (actions.includes('compare')) {
      messages.push(...this.contextIssues());
    }
    for (const action of ['submit', 'approve', 'publish'] as const) {
      if (!actions.includes(action)) {
        continue;
      }
      const reason = this.blockerFor(action);
      if (reason) {
        messages.push(reason);
      }
    }
    return [...new Set(messages)];
  }

  private collectUnavailable(): string[] {
    const actions = this.selected()?.actions;
    const messages: string[] = [];
    for (const action of WORKFLOW) {
      const state = classifyAction(action, actions, null);
      if (state.availability === 'disabled' && state.reason) {
        messages.push(state.reason);
      }
    }
    const rollback = this.rollback();
    if (rollback.availability === 'disabled' && rollback.reason) {
      messages.push(rollback.reason);
    }
    return messages;
  }

  private updateDraft(change: (draft: PolicyDefinition) => void): void {
    const next = structuredClone(this.draft());
    change(next);
    this.draft.set(next);
  }

  private updateRule(ruleIndex: number, change: (rule: PolicyDecision) => void): void {
    this.updateDraft((draft) => {
      const rule = draft.rules[ruleIndex];
      if (rule) {
        change(rule);
      }
    });
  }

  private updateContext(contextIndex: number, change: (ctx: ManagedContextDraft) => void): void {
    this.contexts.update((rows) => {
      const next = structuredClone(rows);
      const ctx = next[contextIndex];
      if (ctx) {
        change(ctx);
      }
      return next;
    });
  }
}

function emptyPolicy(): PolicyDefinition {
  return {
    key: '',
    name: '',
    effectiveDate: '',
    expirationDate: null,
    region: null,
    segment: null,
    dealType: null,
    rules: [],
  };
}

function emptyDecision(): PolicyDecision {
  return {
    key: '',
    name: '',
    priority: 100,
    explanationCode: '',
    lineItemType: '',
    minimumMonths: 0,
    tiers: [{ minimumQuantity: 1, action: 'PERCENT_OFF', value: 0 }],
    floor: null,
    ceiling: null,
    conflictPolicy: 'EXCLUSIVE',
    condition: null,
  };
}

function eqLeaf(field: ConditionField): PolicyCondition {
  return { operator: 'EQ', field, value: '', children: null };
}

function groupWithChild(operator: 'ALL' | 'ANY'): PolicyCondition {
  return {
    operator,
    field: null,
    value: null,
    children: [eqLeaf(operator === 'ANY' ? 'REGION' : 'PRODUCT')],
  };
}

function conditionAt(root: PolicyCondition | null, path: readonly number[]): PolicyCondition | null {
  let current = root;
  for (const index of path) {
    current = current?.children?.[index] ?? null;
  }
  return current;
}

function today(): string {
  return new Date().toISOString().slice(0, 10);
}

function inputText(event: Event): string {
  return event.target instanceof HTMLInputElement ? event.target.value : '';
}

function inputNumber(event: Event): number | null {
  if (!(event.target instanceof HTMLInputElement) || event.target.value.trim() === '') {
    return null;
  }
  const value = Number(event.target.value);
  return Number.isFinite(value) ? value : null;
}

function errorMessage(err: unknown): string {
  return err instanceof Error ? err.message : 'Managed policy request failed';
}

function unexpectedOperator(operator: never): string {
  return `Unexpected condition ${String(operator)}.`;
}
