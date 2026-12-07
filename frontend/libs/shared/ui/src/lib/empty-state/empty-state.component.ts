import { Component, ChangeDetectionStrategy, input, output } from '@angular/core';
import { CommonModule } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { MatButtonModule } from '@angular/material/button';

/**
 * Empty state component to display when lists or tables have no data
 *
 * @example
 * <app-empty-state
 *   [icon]="'inbox'"
 *   [title]="'No leads found'"
 *   [message]="'Get started by creating your first lead.'"
 *   [actionLabel]="'Create Lead'"
 *   (action)="onCreateLead()"
 * />
 */
@Component({
  selector: 'app-empty-state',
  standalone: true,
  imports: [CommonModule, MatIconModule, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="empty-state" role="status" aria-live="polite">
      @if (icon()) {
        <mat-icon class="empty-state-icon">{{ icon() }}</mat-icon>
      }

      @if (title()) {
        <h3 class="empty-state-title">{{ title() }}</h3>
      }

      @if (message()) {
        <p class="empty-state-message">{{ message() }}</p>
      }

      @if (actionLabel()) {
        <button
          type="button"
          mat-flat-button
          color="primary"
          (click)="onAction()"
          class="empty-state-action"
        >
          {{ actionLabel() }}
        </button>
      }
    </div>
  `,
  styles: [`
    /* SLDS 2-style, illustration-free empty state: muted glyph, ink title, muted body, centered. */
    .empty-state {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: var(--crm-space-sm, 8px);
      padding: var(--crm-space-xxl, 32px) var(--crm-space-xl, 24px);
      text-align: center;
      min-height: 240px;
      font-family: var(--crm-font-family, inherit);
    }

    .empty-state-icon {
      width: 48px;
      height: 48px;
      font-size: 48px;
      line-height: 48px;
      color: var(--crm-color-weak, #747474);
      margin-bottom: var(--crm-space-xs, 4px);
    }

    .empty-state-title {
      margin: 0;
      font-size: var(--crm-font-size-md, 14px);
      font-weight: var(--crm-font-weight-semibold, 600);
      line-height: 1.4;
      color: var(--crm-color-ink, #181818);
    }

    .empty-state-message {
      margin: 0;
      font-size: var(--crm-font-size-sm, 13px);
      color: var(--crm-color-muted, #5c5c5c);
      max-width: 400px;
      line-height: 1.5;
    }

    .empty-state-action {
      margin-top: var(--crm-space-md, 12px);
      min-width: 120px;
    }

    @media (max-width: 600px) {
      .empty-state {
        padding: var(--crm-space-xl, 24px) var(--crm-space-lg, 16px);
        min-height: 200px;
      }

      .empty-state-icon {
        width: 40px;
        height: 40px;
        font-size: 40px;
        line-height: 40px;
      }
    }
  `],
})
export class EmptyStateComponent {
  // Inputs using signal-based API
  icon = input<string>('inbox');
  title = input<string>('');
  message = input<string>('');
  actionLabel = input<string>('');

  // Outputs using signal-based API
  action = output<void>();

  onAction(): void {
    this.action.emit();
  }
}
