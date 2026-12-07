import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { JevSuggestion } from '@frontend/shared-models';

/**
 * Inline decision prompt shown before a gated action (submit a quote, qualify or convert a lead) when a confident Jev
 * advisory has not been reviewed or disagrees with the action. It never blocks: Proceed runs the action as asked, and
 * Review opens the advisory. It is an inline banner, not a modal (SLDS modals are out of Phase 2 scope).
 */
@Component({
  selector: 'app-advisory-prompt',
  standalone: true,
  imports: [MatButtonModule, MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (suggestion(); as current) {
      <section class="advisory-prompt" role="alert" data-testid="advisory-prompt" [attr.aria-label]="heading()">
        <mat-icon class="advisory-prompt__icon" aria-hidden="true">auto_awesome</mat-icon>
        <div class="advisory-prompt__body">
          <p class="advisory-prompt__heading">{{ heading() }}</p>
          <p class="advisory-prompt__message">
            {{ message() }} Jev suggests <strong>{{ displayValue() }}</strong> ({{ confidencePercent() }}% confidence).
            <span class="advisory-prompt__label">Advisory, not a decision.</span>
          </p>
        </div>
        <div class="advisory-prompt__actions">
          <button mat-stroked-button type="button" (click)="revise.emit()">Review advisory</button>
          <button mat-flat-button type="button" (click)="proceed.emit()">{{ proceedLabel() }}</button>
        </div>
      </section>
    }
  `,
  styles: [`
    :host { display: block; }
    .advisory-prompt {
      display: flex;
      align-items: flex-start;
      flex-wrap: wrap;
      gap: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
      margin: 0 0 var(--crm-space-md, 12px);
      padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
      border: 1px solid color-mix(in srgb, var(--crm-color-brand, #066afe) 40%, transparent);
      border-left: 4px solid var(--crm-color-brand, #066afe);
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-brand-container, #eef4ff);
      color: var(--crm-color-ink, #181818);
    }
    .advisory-prompt__icon { color: var(--crm-color-brand, #066afe); flex: none; }
    .advisory-prompt__body { flex: 1 1 320px; min-width: 0; }
    .advisory-prompt__heading {
      margin: 0 0 var(--crm-space-xxs, 2px);
      font-size: var(--crm-font-size-md, 0.875rem);
      font-weight: var(--crm-font-weight-bold, 700);
    }
    .advisory-prompt__message { margin: 0; font-size: var(--crm-font-size-sm, 0.8125rem); }
    .advisory-prompt__label { color: var(--crm-color-muted, #5c5c5c); }
    .advisory-prompt__actions {
      display: flex;
      gap: var(--crm-space-sm, 8px);
      margin-left: auto;
      align-self: center;
    }
  `],
})
export class AdvisoryPromptComponent {
  suggestion = input<JevSuggestion | null | undefined>(null);
  labels = input<Record<string, string>>({});
  heading = input('Review the advisory before you continue');
  /** One sentence on why the prompt shows, ending with a full stop. */
  message = input('');
  proceedLabel = input('Proceed');

  proceed = output<void>();
  revise = output<void>();

  readonly displayValue = computed(() => {
    const current = this.suggestion();
    return current ? (this.labels()[current.value] ?? current.value) : '';
  });

  readonly confidencePercent = computed(() => Math.round((this.suggestion()?.confidence ?? 0) * 100));
}
