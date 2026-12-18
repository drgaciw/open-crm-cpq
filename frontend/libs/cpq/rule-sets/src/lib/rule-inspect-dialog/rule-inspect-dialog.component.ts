import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import {
  RULE_READINESS_LABELS,
  RULE_STATUS_LABELS,
  RuleLibraryEntryDto,
} from '@frontend/shared-models';

export interface RuleInspectDialogData {
  entry: RuleLibraryEntryDto;
}

/**
 * Read-only inspection of one library row. Does not edit, activate, or delete.
 */
@Component({
  selector: 'cpq-rule-inspect-dialog',
  standalone: true,
  imports: [MatDialogModule, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Inspect {{ data.entry.name }}</h2>
    <mat-dialog-content>
      <p class="inspect-note">
        Readiness describes whether pricing can run this rule. A quote must
        also meet its conditions. Check the quote waterfall for actual matches.
      </p>
      <dl class="inspect-grid" data-testid="rule-inspect-fields">
        <div>
          <dt>Stored status</dt>
          <dd>{{ statusLabel }}</dd>
        </div>
        <div>
          <dt>Readiness</dt>
          <dd>{{ readinessLabel }}</dd>
        </div>
        <div>
          <dt>Readiness detail</dt>
          <dd>{{ data.entry.readinessReason || '—' }}</dd>
        </div>
        <div>
          <dt>Owner</dt>
          <dd>{{ data.entry.owner || 'Unassigned' }}</dd>
        </div>
        <div>
          <dt>Execution stage</dt>
          <dd>{{ data.entry.stage || 'Unreviewed' }}</dd>
        </div>
        <div>
          <dt>Applicability</dt>
          <dd>{{ data.entry.applicability?.join(', ') || 'Unspecified' }}</dd>
        </div>
        <div>
          <dt>Eligible quote types</dt>
          <dd>{{ data.entry.eligibleQuoteTypes?.join(', ') || 'Unspecified' }}</dd>
        </div>
        <div>
          <dt>Effective date</dt>
          <dd>{{ data.entry.effectiveDate || 'No start date' }}</dd>
        </div>
        <div>
          <dt>Expiration date</dt>
          <dd>{{ data.entry.expirationDate || 'No end date' }}</dd>
        </div>
        <div>
          <dt>Rule set</dt>
          <dd>
            {{ data.entry.ruleSetName || '—' }}
            ({{ data.entry.rulesInSet }} rules, {{ data.entry.activeRulesInSet }}
            active, {{ data.entry.readyRulesInSet }} ready)
          </dd>
        </div>
        <div>
          <dt>Conditions</dt>
          <dd>
            @if (data.entry.conditions?.length) {
              <ul>
                @for (condition of data.entry.conditions; track condition) {
                  <li>{{ condition }}</li>
                }
              </ul>
            } @else {
              {{ data.entry.conditionNote || 'No stored condition group.' }}
            }
          </dd>
        </div>
        <div>
          <dt>Reviewed summary</dt>
          <dd>
            @if (data.entry.summaryReviewed) {
              {{ data.entry.reviewedSummary }}
            } @else {
              {{ data.entry.customDrlNote }}
            }
          </dd>
        </div>
        <div>
          <dt>Tier effects</dt>
          <dd>
            @if (data.entry.tierEffects?.length) {
              <ul>
                @for (effect of data.entry.tierEffects; track effect) {
                  <li>{{ effect }}</li>
                }
              </ul>
            } @else if (data.entry.summaryReviewed) {
              This reviewed template has no tier table.
            } @else {
              Custom DRL is not interpreted, so no tier effects are shown.
            }
          </dd>
        </div>
      </dl>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" (click)="close()">Close</button>
    </mat-dialog-actions>
  `,
  styles: [
    `
      .inspect-note,
      .inspect-grid {
        margin: 0 0 12px;
      }

      .inspect-grid div {
        margin-bottom: 10px;
      }

      dt {
        font-size: 0.75rem;
        color: #616161;
      }

      dd {
        margin: 2px 0 0;
        overflow-wrap: anywhere;
      }
    `,
  ],
})
export class RuleInspectDialogComponent {
  readonly data = inject<RuleInspectDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<RuleInspectDialogComponent>);

  readonly statusLabel =
    RULE_STATUS_LABELS[this.data.entry.status] ?? this.data.entry.status;
  readonly readinessLabel =
    RULE_READINESS_LABELS[this.data.entry.readiness] ?? this.data.entry.readiness;

  close(): void {
    this.dialogRef.close();
  }
}
