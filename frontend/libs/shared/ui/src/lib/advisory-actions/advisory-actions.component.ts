import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { AdvisoryDecision, AdvisoryOutcome } from '@frontend/shared-models';

const RECORDED_LABELS: Record<AdvisoryOutcome, string> = {
  ACCEPTED: 'You accepted this advisory',
  DISMISSED: 'You dismissed this advisory',
  OVERRIDDEN: 'You overrode this advisory',
};

/**
 * Accept, Dismiss or Override for one Jev advisory (decisioning UX). Override asks for a reason inline; there is no
 * modal. The component only emits the person's decision: the caller records it and nothing is applied (ADR-015).
 */
@Component({
  selector: 'app-advisory-actions',
  standalone: true,
  imports: [MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (recorded(); as outcome) {
      <p class="advisory-actions__recorded" role="status" data-testid="advisory-recorded">
        <mat-icon aria-hidden="true">task_alt</mat-icon>
        <span>{{ recordedLabel(outcome) }}@if (recordedReason(); as reason) {: “{{ reason }}”}.</span>
      </p>
    } @else if (overriding()) {
      <form class="advisory-actions__override" (submit)="$event.preventDefault(); confirmOverride()">
        <mat-form-field appearance="outline" subscriptSizing="dynamic" class="advisory-actions__reason">
          <mat-label>Reason for override</mat-label>
          <input
            matInput
            name="reason"
            required
            maxlength="500"
            [value]="reason()"
            (input)="onReasonInput($event)"
            data-testid="advisory-override-reason"
          />
        </mat-form-field>
        <div class="advisory-actions__buttons">
          <button mat-button type="button" (click)="cancelOverride()">Cancel</button>
          <button mat-flat-button type="submit" [disabled]="!canConfirm()">Record override</button>
        </div>
      </form>
    } @else {
      <div class="advisory-actions__buttons" role="group" [attr.aria-label]="'Decide on ' + subject()">
        <button mat-button type="button" (click)="emit('DISMISSED')">Dismiss</button>
        <button mat-stroked-button type="button" (click)="overriding.set(true)">Override</button>
        <button mat-flat-button type="button" (click)="emit('ACCEPTED')">Accept</button>
      </div>
    }
  `,
  styles: [`
    :host {
      display: block;
      margin-top: var(--crm-space-md, 12px);
      padding-top: var(--crm-space-sm, 8px);
      border-top: 1px solid var(--crm-color-line, #e5e5e5);
    }
    .advisory-actions__buttons {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--crm-space-sm, 8px);
    }
    .advisory-actions__override {
      display: grid;
      gap: var(--crm-space-sm, 8px);
    }
    .advisory-actions__reason { width: 100%; }
    .advisory-actions__recorded {
      display: flex;
      align-items: center;
      gap: var(--crm-space-xs, 4px);
      margin: 0;
      color: var(--crm-color-muted, #5c5c5c);
      font-size: var(--crm-font-size-sm, 0.8125rem);
    }
    .advisory-actions__recorded mat-icon {
      width: 16px;
      height: 16px;
      font-size: 16px;
      color: var(--crm-color-success, #2e844a);
    }
  `],
})
export class AdvisoryActionsComponent {
  /** What the advisory is about, for the button group's label. */
  subject = input('this advisory');
  /** The decision already recorded for this advisory, if any. */
  recorded = input<AdvisoryOutcome | null | undefined>(null);
  recordedReason = input<string | null | undefined>(null);

  decided = output<AdvisoryDecision>();

  protected readonly overriding = signal(false);
  protected readonly reason = signal('');
  protected readonly canConfirm = computed(() => this.reason().trim().length > 0);

  protected emit(outcome: 'ACCEPTED' | 'DISMISSED'): void {
    this.decided.emit({ outcome });
  }

  protected onReasonInput(event: Event): void {
    this.reason.set((event.target as HTMLInputElement).value);
  }

  protected confirmOverride(): void {
    const reason = this.reason().trim();
    if (!reason) {
      return;
    }
    this.decided.emit({ outcome: 'OVERRIDDEN', reason });
    this.overriding.set(false);
    this.reason.set('');
  }

  protected cancelOverride(): void {
    this.overriding.set(false);
    this.reason.set('');
  }

  protected recordedLabel(outcome: AdvisoryOutcome): string {
    return RECORDED_LABELS[outcome];
  }
}
