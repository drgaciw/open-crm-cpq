import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, map, throwError } from 'rxjs';
import {
  MANAGED_POLICIES_PATH,
  type ManagedCompareResponse,
  type ManagedPricingContext,
  type PolicyDefinition,
  type PolicyRevision,
} from './managed-policy.models';

/**
 * Client for /api/v1/rule-sets/managed.
 * Controllers return ApiResponse<T>. The CRM interceptor may already unwrap it,
 * including rebuilding a page when pagination is present, so both shapes are accepted.
 * Author and approver are never sent; the server takes them from the authenticated user.
 */
@Injectable({ providedIn: 'root' })
export class ManagedPolicyService {
  private readonly http = inject(HttpClient);
  readonly basePath = MANAGED_POLICIES_PATH;

  list(): Observable<PolicyRevision[]> {
    return this.http.get<unknown>(this.basePath).pipe(
      map((body) => revisionsFrom(body)),
      catchError((err: unknown) => throwError(() => asManagedError(err, 'Managed policy history failed'))),
    );
  }

  create(definition: PolicyDefinition): Observable<PolicyRevision> {
    return this.postRevision(this.basePath, definition);
  }

  submit(id: number, digest: string): Observable<PolicyRevision> {
    return this.postRevision(`${this.basePath}/${id}/submit`, { digest });
  }

  approve(id: number, digest: string): Observable<PolicyRevision> {
    return this.postRevision(`${this.basePath}/${id}/approve`, { digest });
  }

  publish(id: number, digest: string): Observable<PolicyRevision> {
    return this.postRevision(`${this.basePath}/${id}/publish`, { digest });
  }

  compare(
    id: number,
    digest: string,
    contexts: readonly ManagedPricingContext[],
  ): Observable<ManagedCompareResponse> {
    return this.http
      .post<unknown>(`${this.basePath}/${id}/compare`, { digest, contexts })
      .pipe(
        map((body) => unwrap<ManagedCompareResponse>(body)),
        catchError((err: unknown) => throwError(() => asManagedError(err, 'Managed policy comparison failed'))),
      );
  }

  private postRevision(url: string, body: unknown): Observable<PolicyRevision> {
    return this.http.post<unknown>(url, body).pipe(
      map((response) => unwrap<PolicyRevision>(response)),
      catchError((err: unknown) => throwError(() => asManagedError(err, 'Managed policy request failed'))),
    );
  }
}

function revisionsFrom(body: unknown): PolicyRevision[] {
  const data = unwrap<unknown>(body);
  if (Array.isArray(data)) {
    return data as PolicyRevision[];
  }
  if (isPage(data)) {
    return data.content;
  }
  throw new Error('Managed policy history was not a revision list.');
}

function unwrap<T>(body: unknown): T {
  if (isFailure(body)) {
    throw new Error(formatBody(body, 'Managed policy request failed'));
  }
  if (isEnvelope(body)) {
    return body.data as T;
  }
  if (isPage(body)) {
    return body.content as T;
  }
  return body as T;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isFailure(body: unknown): body is Record<string, unknown> {
  return isRecord(body) && body['success'] === false && ('message' in body || 'errorCode' in body);
}

function isEnvelope(body: unknown): body is { data: unknown } {
  return isRecord(body) && body['success'] === true && 'data' in body && ('timestamp' in body || 'message' in body);
}

function isPage(body: unknown): body is { content: PolicyRevision[] } {
  return isRecord(body) && Array.isArray(body['content']) && !('success' in body);
}

function asManagedError(err: unknown, fallback: string): Error {
  if (err instanceof HttpErrorResponse) {
    return new Error(formatBody(err.error, fallback));
  }
  if (err instanceof Error) {
    return err;
  }
  return new Error(fallback);
}

function formatBody(body: unknown, fallback: string): string {
  if (!isRecord(body)) {
    return fallback;
  }
  const message = typeof body['message'] === 'string' ? body['message'] : fallback;
  const code = typeof body['errorCode'] === 'string' ? body['errorCode'] : undefined;
  const errors = Array.isArray(body['errors'])
    ? body['errors'].filter((item): item is string => typeof item === 'string')
    : [];
  const base = code ? `${message} [${code}]` : message;
  return errors.length > 0 ? `${base} ${errors.join(' ')}` : base;
}
