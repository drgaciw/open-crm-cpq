import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import {
  AssetDto,
  AssetHistoryEntryDto,
  SpringPageResponse,
  SubscriptionDto,
  SupersedeChainDto,
} from '@frontend/shared-models';

export type SubscriptionLifecycleAction = 'activate' | 'suspend' | 'cancel';
export type SupersedeChainDirection = 'both' | 'predecessors' | 'successors';

/** True when the API refused the call (403), e.g. missing role or held write. */
export function isAccessDenied(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 403;
}

/** True when the API rejected the lifecycle transition due to state conflict (409). */
export function isConflictError(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 409;
}

/** Extracts a user-facing error message for subscription lifecycle mutations (403, 409, or fallback). */
export function extractLifecycleError(error: unknown, actionLabel: string): string {
  const apiMessage =
    error instanceof HttpErrorResponse &&
    error.error &&
    typeof error.error === 'object' &&
    typeof (error.error as { message?: unknown }).message === 'string'
      ? (error.error as { message: string }).message.trim()
      : '';

  if (isAccessDenied(error)) {
    return apiMessage
      ? `Access denied (403): ${apiMessage}`
      : `You do not have permission to ${actionLabel} this subscription (403).`;
  }
  if (isConflictError(error)) {
    return apiMessage
      ? `State conflict (409): ${apiMessage}`
      : `Cannot ${actionLabel} this subscription in its current state (409).`;
  }
  return apiMessage || `Could not ${actionLabel} the subscription. Please try again.`;
}

/**
 * Access to contracts (subscriptions), installed-base assets, read-only asset history/supersede-chain,
 * and subscription lifecycle actions (`activate`, `suspend`, `cancel` — DRG-904).
 *
 * Retired/held writes (e.g. date-only `/renew`, per-asset DRG-903 suspend) remain strictly excluded.
 */
@Injectable({ providedIn: 'root' })
export class ContractService {
  private readonly http = inject(HttpClient);

  /** One page of contracts; newest first unless a column sort (`field,dir`) is given. */
  list(page = 0, size = 20, sort?: string): Observable<SpringPageResponse<SubscriptionDto>> {
    const params = new HttpParams().set('page', page).set('size', size).set('sort', sort ?? 'createdAt,desc');
    return this.http.get<SpringPageResponse<SubscriptionDto>>('/api/v1/subscriptions', { params });
  }

  get(id: number): Observable<SubscriptionDto> {
    return this.http.get<SubscriptionDto>(`/api/v1/subscriptions/${id}`);
  }

  /** Activate a PENDING subscription (`POST /api/v1/subscriptions/{id}/activate`). */
  activate(id: number): Observable<SubscriptionDto> {
    return this.http.post<SubscriptionDto>(`/api/v1/subscriptions/${id}/activate`, {});
  }

  /** Suspend an ACTIVE subscription (`POST /api/v1/subscriptions/{id}/suspend`). */
  suspend(id: number): Observable<SubscriptionDto> {
    return this.http.post<SubscriptionDto>(`/api/v1/subscriptions/${id}/suspend`, {});
  }

  /** Cancel / terminate a PENDING, ACTIVE, or SUSPENDED subscription (`POST /api/v1/subscriptions/{id}/cancel`). */
  cancel(id: number): Observable<SubscriptionDto> {
    return this.http.post<SubscriptionDto>(`/api/v1/subscriptions/${id}/cancel`, {});
  }

  /** The installed base, or one contract's assets. Requires `InstalledBase.Read`; 403 otherwise. */
  assets(filter?: { subscriptionId?: number }): Observable<AssetDto[]> {
    let params = new HttpParams();
    if (filter?.subscriptionId !== undefined) {
      params = params.set('subscriptionId', filter.subscriptionId);
    }
    return this.http.get<AssetDto[]>('/api/v1/assets', { params });
  }

  /** Read-only full history of an asset (`GET /api/v1/assets/{assetId}/history`). */
  assetHistory(assetId: string): Observable<AssetHistoryEntryDto[]> {
    return this.http.get<AssetHistoryEntryDto[]>(`/api/v1/assets/${encodeURIComponent(assetId)}/history`);
  }

  /** Read-only supersede chain of an asset (`GET /api/v1/assets/{assetId}/supersede-chain`). */
  assetSupersedeChain(
    assetId: string,
    direction: SupersedeChainDirection = 'both',
  ): Observable<SupersedeChainDto> {
    const params = new HttpParams().set('direction', direction);
    return this.http.get<SupersedeChainDto>(
      `/api/v1/assets/${encodeURIComponent(assetId)}/supersede-chain`,
      { params },
    );
  }
}
