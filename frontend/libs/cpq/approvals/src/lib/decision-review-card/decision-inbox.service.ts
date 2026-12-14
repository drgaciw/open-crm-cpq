import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, finalize, map, tap, throwError } from 'rxjs';
import {
  DecisionInboxActionResponse,
  DecisionReviewCardView,
  StaleRevisionConflictView,
  SubmitDecisionInboxActionRequest,
} from './decision-inbox.models';

interface ApiEnvelope<T> {
  success?: boolean;
  errorCode?: string;
  message?: string;
  data?: T;
}

function unwrap<T>(payload: ApiEnvelope<T> | T): T {
  if (
    payload !== null &&
    typeof payload === 'object' &&
    'success' in payload &&
    'data' in payload
  ) {
    return (payload as ApiEnvelope<T>).data as T;
  }
  return payload as T;
}

/**
 * DRG-1074 (N6.1..N6.3) Angular Signals service for the evidence-based decision inbox.
 * Strictly zero NgRx; never auto-invokes commercial actions.
 */
@Injectable({ providedIn: 'root' })
export class DecisionInboxService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/approvals/decision-inbox';

  readonly cards = signal<DecisionReviewCardView[]>([]);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly staleConflict = signal<StaleRevisionConflictView | null>(null);

  readonly openCards = computed(() =>
    this.cards().filter((c) => c.status === 'OPEN'),
  );

  listCards(): void {
    this.error.set(null);
    this.loading.set(true);
    this.http
      .get<ApiEnvelope<DecisionReviewCardView[]> | DecisionReviewCardView[]>(
        this.basePath,
      )
      .pipe(
        map((payload) => {
          const rows = unwrap(payload);
          return Array.isArray(rows) ? rows : [];
        }),
        finalize(() => this.loading.set(false)),
      )
      .subscribe({
        next: (rows) => this.cards.set(rows),
        error: (err) => {
          this.error.set(
            err?.error?.message || err?.message || 'Failed to load decision inbox',
          );
        },
      });
  }

  getCard(cardId: string): Observable<DecisionReviewCardView> {
    return this.http
      .get<ApiEnvelope<DecisionReviewCardView> | DecisionReviewCardView>(
        `${this.basePath}/${encodeURIComponent(cardId)}`,
      )
      .pipe(map((payload) => unwrap(payload)));
  }

  submitAction(
    cardId: string,
    request: SubmitDecisionInboxActionRequest,
  ): Observable<DecisionInboxActionResponse> {
    this.staleConflict.set(null);
    return this.http
      .post<ApiEnvelope<DecisionInboxActionResponse> | DecisionInboxActionResponse>(
        `${this.basePath}/${encodeURIComponent(cardId)}/actions`,
        request,
      )
      .pipe(
        map((payload) => unwrap(payload)),
        tap((response) => {
          const nextStatus =
            response.action === 'DISMISS' ? 'DISMISSED' : 'ACTIONED';
          this.cards.update((rows) =>
            rows.map((card) =>
              card.cardId === cardId ? { ...card, status: nextStatus } : card,
            ),
          );
        }),
        catchError((err: unknown) => {
          if (err instanceof HttpErrorResponse && err.status === 409) {
            const body = err.error as ApiEnvelope<StaleRevisionConflictView> | null;
            if (body?.errorCode === 'STALE_CARD_REVISION' && body.data) {
              const conflict = body.data;
              this.staleConflict.set(conflict);
              this.cards.update((rows) =>
                rows.map((card) =>
                  card.cardId === cardId
                    ? {
                        ...card,
                        status: 'STALE',
                        revisionDiff: conflict.revisionDiff ?? card.revisionDiff,
                      }
                    : card,
                ),
              );
            }
          }
          return throwError(() => err);
        }),
      );
  }
}
