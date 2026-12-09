import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, map } from 'rxjs';
import {
  SagaDashboardResponse,
  SagaDetailDto,
  SagaManualActionRequest,
  SagaState,
} from './saga-observability.models';

interface RawApiEnvelope<T> {
  success?: boolean;
  data?: T;
}

function unwrapEnvelope<T>(payload: RawApiEnvelope<T> | T): T {
  if (
    payload !== null &&
    typeof payload === 'object' &&
    'success' in payload &&
    'data' in payload
  ) {
    return (payload as RawApiEnvelope<T>).data as T;
  }
  return payload as T;
}

/**
 * HTTP client for the feature-gated DRG-507 (`SAGA-03`) saga observability API (`/api/v1/sagas/**`).
 */
@Injectable({ providedIn: 'root' })
export class SagaObservabilityService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/sagas';

  listSagas(options?: {
    state?: SagaState | null;
    stuckOnly?: boolean;
  }): Observable<SagaDashboardResponse> {
    let params = new HttpParams();
    if (options?.state) {
      params = params.set('state', options.state);
    }
    if (options?.stuckOnly) {
      params = params.set('stuckOnly', 'true');
    }
    return this.http
      .get<RawApiEnvelope<SagaDashboardResponse> | SagaDashboardResponse>(
        this.basePath,
        { params },
      )
      .pipe(map((payload) => unwrapEnvelope(payload)));
  }

  getSagaDetail(sagaId: string): Observable<SagaDetailDto> {
    return this.http
      .get<RawApiEnvelope<SagaDetailDto> | SagaDetailDto>(
        `${this.basePath}/${encodeURIComponent(sagaId)}`,
      )
      .pipe(map((payload) => unwrapEnvelope(payload)));
  }

  manualResume(sagaId: string, reason: string): Observable<SagaDetailDto> {
    const body: SagaManualActionRequest = { reason };
    return this.http
      .post<RawApiEnvelope<SagaDetailDto> | SagaDetailDto>(
        `${this.basePath}/${encodeURIComponent(sagaId)}/resume`,
        body,
      )
      .pipe(map((payload) => unwrapEnvelope(payload)));
  }

  manualCompensate(sagaId: string, reason: string): Observable<SagaDetailDto> {
    const body: SagaManualActionRequest = { reason };
    return this.http
      .post<RawApiEnvelope<SagaDetailDto> | SagaDetailDto>(
        `${this.basePath}/${encodeURIComponent(sagaId)}/compensate`,
        body,
      )
      .pipe(map((payload) => unwrapEnvelope(payload)));
  }
}
