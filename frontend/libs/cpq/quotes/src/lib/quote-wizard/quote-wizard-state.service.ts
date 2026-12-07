import { Service, computed, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import type { Subscription } from 'rxjs';
import type { QuoteDto } from '@frontend/shared-models';
import {
  WizardRefusal,
  WizardStage,
  WizardState,
  deriveWizardState,
  pickRefusal,
  refusalForConflict,
} from './wizard-state';

/**
 * Holds the last-read server quote for the quote wizard and exposes the derived stage,
 * canAdvance and refusal as computed signals (DRG-705). Resume reads the quote by id from the
 * server; no browser storage is consulted.
 */
@Service()
export class QuoteWizardStateService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/quotes';
  private pendingRead?: Subscription;

  private readonly current = signal<QuoteDto | null>(null);
  /** Version the user last saw the stage for; a different server version refuses with VERSION_CHANGED. */
  private readonly baselineVersion = signal<number | null>(null);
  /** Refusal from a 409, held until acknowledged or replaced by the wizard's own action result. */
  private readonly conflict = signal<WizardRefusal | null>(null);

  /** True after the last server read failed; the last-good quote is kept but advance is refused. */
  private readonly lastReadFailed = signal(false);
  /** True while a server quote read is in flight. */
  private readonly pending = signal(false);
  /** HTTP status code of the last failed quote read (0 for network failure), or null when healthy. */
  private readonly errorStatus = signal<number | null>(null);

  readonly quote = this.current.asReadonly();
  readonly readFailed = this.lastReadFailed.asReadonly();
  readonly loading = this.pending.asReadonly();
  readonly lastErrorStatus = this.errorStatus.asReadonly();

  readonly state = computed<WizardState>(() => {
    const derived = deriveWizardState(this.current());
    const refusal = pickRefusal(
      derived.refusal,
      derived.refusal !== 'INVALID_CONTEXT' && derived.version !== this.baselineVersion()
        ? 'VERSION_CHANGED'
        : null,
      this.conflict(),
    );
    const canAdvance = derived.canAdvance && refusal === null && !this.lastReadFailed();
    return { ...derived, refusal, canAdvance };
  });

  readonly stage = computed<WizardStage>(() => this.state().stage);
  readonly canAdvance = computed<boolean>(() => this.state().canAdvance);
  readonly refusal = computed<WizardRefusal | null>(() => this.state().refusal);

  /** Starts or resumes the wizard for a quote id (for example after a page reload). */
  resume(id: number): void {
    this.read(id, true);
  }

  /** Clears the current quote back to S1 (used when navigating to a fresh /quotes/wizard entry). */
  reset(): void {
    this.pendingRead?.unsubscribe();
    this.pending.set(false);
    this.setBaseline(null);
  }

  /** Takes the server's response to a wizard action as the new baseline. */
  apply(quote: QuoteDto): void {
    this.pendingRead?.unsubscribe();
    this.pending.set(false);
    this.setBaseline(quote);
  }

  /** Re-reads the current quote; a changed server version refuses with VERSION_CHANGED. */
  refresh(): void {
    const id = this.state().quoteId;
    if (id !== null) {
      this.read(id, false);
    }
  }

  /** Handles a 409 from a wizard action: refuses with the mapped code and re-derives from the server. */
  handleConflict(error: unknown): void {
    if (this.state().quoteId === null) {
      return;
    }
    this.conflict.set(refusalForConflict(error));
    this.refresh();
  }

  /** Accepts the re-derived state after VERSION_CHANGED or a conflict refusal. */
  acknowledge(): void {
    this.baselineVersion.set(deriveWizardState(this.current()).version);
    this.conflict.set(null);
  }

  private read(id: number, asBaseline: boolean): void {
    this.pendingRead?.unsubscribe();
    this.pending.set(true);
    this.pendingRead = this.http.get<QuoteDto>(`${this.basePath}/${id}`).subscribe({
      next: (quote) => {
        this.pending.set(false);
        this.errorStatus.set(null);
        if (asBaseline) {
          this.setBaseline(quote);
        } else {
          this.lastReadFailed.set(false);
          this.current.set(quote);
        }
      },
      error: (err: unknown) => {
        this.pending.set(false);
        // Keep the last-good quote for this id; a failed first read has none and falls back to S1.
        if (this.state().quoteId !== id) {
          this.setBaseline(null);
        }
        this.errorStatus.set(readHttpStatus(err));
        this.lastReadFailed.set(true);
      },
    });
  }

  private setBaseline(quote: QuoteDto | null): void {
    this.lastReadFailed.set(false);
    this.errorStatus.set(null);
    this.current.set(quote);
    this.baselineVersion.set(deriveWizardState(quote).version);
    this.conflict.set(null);
  }
}

function readHttpStatus(error: unknown): number {
  if (typeof error === 'object' && error !== null && 'status' in error) {
    const status = (error as { status: unknown }).status;
    if (typeof status === 'number' && Number.isFinite(status)) {
      return status;
    }
  }
  return 0;
}
