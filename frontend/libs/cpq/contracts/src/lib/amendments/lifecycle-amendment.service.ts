import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { Observable, map } from 'rxjs';
import {
  AmendmentApiError,
  AmendmentListPage,
  AmendmentSummaryDto,
  AmendmentViewDto,
  ApiEnvelope,
  CreateAmendmentRequest,
  CreateLifecycleChangeRequest,
  LifecycleChangeResponseDto,
} from './lifecycle-amendment.models';

interface RawPageShape<T> {
  content?: T[];
  number?: number;
  page?: number;
  size?: number;
  totalElements?: number;
  totalPages?: number;
}

/** Generates a UUID-shaped Idempotency-Key for amendment and lifecycle writes. */
export function generateIdempotencyKey(): string {
  if (typeof globalThis.crypto?.randomUUID === 'function') {
    return globalThis.crypto.randomUUID();
  }
  const hex = () => Math.floor((1 + Math.random()) * 0x10000).toString(16).slice(1);
  return `${hex()}${hex()}-${hex()}-4${hex().slice(1)}-8${hex().slice(1)}-${hex()}${hex()}${hex()}`;
}

/** Extracts structured error code, HTTP status, and user-safe message without inventing fallback data. */
export function extractAmendmentError(
  error: unknown,
  fallback = 'The amendment request could not be completed.',
): AmendmentApiError {
  if (error instanceof HttpErrorResponse) {
    const body =
      error.error && typeof error.error === 'object'
        ? (error.error as { errorCode?: unknown; message?: unknown })
        : null;
    const errorCode =
      typeof body?.errorCode === 'string' && body.errorCode.trim().length > 0
        ? body.errorCode.trim()
        : null;
    const serverMessage =
      typeof body?.message === 'string' && body.message.trim().length > 0
        ? body.message.trim()
        : null;

    let message = serverMessage;
    if (!message) {
      if (errorCode === 'LEGAL_REVIEW_REQUIRED') {
        message = 'Legal review is required before this amendment can be submitted.';
      } else if (errorCode === 'IDEMPOTENCY_CONFLICT') {
        message = 'This request key was already used with different parameters.';
      } else if (errorCode === 'APPROVER_MUST_BE_A_USER') {
        message = 'Approvals must be recorded by an authenticated user.';
      } else if (errorCode === 'VALIDATION_REJECTED') {
        message = 'One or more amendment fields failed server validation.';
      } else if (error.status === 401) {
        message = 'Sign in to view or manage contract amendments.';
      } else if (error.status === 403) {
        message = 'You do not have permission to perform this amendment action.';
      } else if (error.status === 404) {
        message = 'Amendment or contract was not found.';
      } else if (error.status === 503 || error.status === 0) {
        message = 'Contract amendment service is currently unavailable.';
      } else {
        message = fallback;
      }
    }
    return { status: error.status, errorCode, message };
  }
  if (error instanceof Error && error.message.trim().length > 0) {
    return { status: 0, errorCode: null, message: error.message.trim() };
  }
  return { status: 0, errorCode: null, message: fallback };
}

function unwrapEnvelope<T>(payload: ApiEnvelope<T> | T): T {
  if (
    payload &&
    typeof payload === 'object' &&
    'success' in payload &&
    'data' in payload
  ) {
    return (payload as ApiEnvelope<T>).data;
  }
  return payload as T;
}

/**
 * Dedicated client for DRG-537 amend-first CAM amendment documents and quote-service lifecycle
 * changes. Kept separate from QuoteService per OQ-537-5.
 */
@Injectable({ providedIn: 'root' })
export class LifecycleAmendmentService {
  private readonly http = inject(HttpClient);

  listByContract(contractId: string, page = 0, size = 20): Observable<AmendmentListPage> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http
      .get<
        | ApiEnvelope<RawPageShape<AmendmentSummaryDto> | AmendmentSummaryDto[] | null>
        | RawPageShape<AmendmentSummaryDto>
        | AmendmentSummaryDto[]
        | null
      >(`/api/v1/contracts/${encodeURIComponent(contractId)}/amendments`, { params })
      .pipe(
        map((raw) => {
          const envelopePageInfo =
            raw && typeof raw === 'object'
              ? ('pagination' in raw && raw.pagination
                  ? raw.pagination
                  : 'pageInfo' in raw
                    ? raw.pageInfo
                    : null)
              : null;
          const data = raw == null ? null : unwrapEnvelope(raw);
          if (data == null) {
            return {
              content: [],
              page: envelopePageInfo?.page ?? page,
              size: envelopePageInfo?.size ?? size,
              totalElements: envelopePageInfo?.totalElements ?? 0,
              totalPages: envelopePageInfo?.totalPages ?? 0,
            };
          }
          if (Array.isArray(data)) {
            return {
              content: data,
              page: envelopePageInfo?.page ?? page,
              size: envelopePageInfo?.size ?? size,
              totalElements: envelopePageInfo?.totalElements ?? data.length,
              totalPages: envelopePageInfo?.totalPages ?? (data.length > 0 ? 1 : 0),
            };
          }
          const content = Array.isArray(data?.content) ? data.content : [];
          return {
            content,
            page: data?.number ?? data?.page ?? envelopePageInfo?.page ?? page,
            size: data?.size ?? envelopePageInfo?.size ?? size,
            totalElements: data?.totalElements ?? envelopePageInfo?.totalElements ?? content.length,
            totalPages: data?.totalPages ?? envelopePageInfo?.totalPages ?? (content.length > 0 ? 1 : 0),
          };
        }),
      );
  }

  createAmendment(
    contractId: string,
    body: CreateAmendmentRequest,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/contracts/${encodeURIComponent(contractId)}/amendments`,
        body,
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  getAmendment(amendmentId: string): Observable<AmendmentViewDto> {
    return this.http
      .get<ApiEnvelope<AmendmentViewDto>>(`/api/v1/amendments/${encodeURIComponent(amendmentId)}`)
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  submitAmendment(
    amendmentId: string,
    version: number,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/amendments/${encodeURIComponent(amendmentId)}:submit`,
        { version },
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  recordApproval(
    amendmentId: string,
    version: number,
    approvalRef: string,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/amendments/${encodeURIComponent(amendmentId)}:record-approval`,
        { version, approvalRef },
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  acceptAmendment(
    amendmentId: string,
    version: number,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/amendments/${encodeURIComponent(amendmentId)}:accept`,
        { version },
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  sendForSignature(
    amendmentId: string,
    version: number,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/amendments/${encodeURIComponent(amendmentId)}:send-for-signature`,
        { version },
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  executeAmendment(
    amendmentId: string,
    version: number,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/amendments/${encodeURIComponent(amendmentId)}:execute`,
        { version },
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  withdrawAmendment(
    amendmentId: string,
    version: number,
    idempotencyKey: string,
  ): Observable<AmendmentViewDto> {
    return this.http
      .post<ApiEnvelope<AmendmentViewDto>>(
        `/api/v1/amendments/${encodeURIComponent(amendmentId)}:withdraw`,
        { version },
        { headers: this.idempotencyHeaders(idempotencyKey) },
      )
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  createLifecycleChange(
    body: CreateLifecycleChangeRequest,
    idempotencyKey: string,
  ): Observable<LifecycleChangeResponseDto> {
    return this.http
      .post<ApiEnvelope<LifecycleChangeResponseDto>>('/api/v1/lifecycle-changes', body, {
        headers: this.idempotencyHeaders(idempotencyKey),
      })
      .pipe(map((res) => unwrapEnvelope(res)));
  }

  private idempotencyHeaders(idempotencyKey: string): HttpHeaders {
    return new HttpHeaders({ 'Idempotency-Key': idempotencyKey });
  }
}
