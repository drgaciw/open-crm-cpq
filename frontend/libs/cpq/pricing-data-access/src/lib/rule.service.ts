import { Injectable, inject, signal, computed } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, Subject, finalize, takeUntil } from 'rxjs';
import {
  RuleDto,
  RuleCreateRequest,
  RuleUpdateRequest,
  RuleImpactDto,
  RuleLibraryEntryDto,
  RuleLibraryPage,
  RuleReadiness,
  RuleStatus,
  RuleType,
  PaginationMeta,
  SpringPageResponse,
} from '@frontend/shared-models';

/** Prefer message; append errorCode when present (H1 shape). */
function httpErrorMessage(err: unknown, fallback: string): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || fallback;
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

/**
 * Pricing DRL rule HTTP service.
 * Signal-state pattern matches DealService (not BaseCrudService).
 * Base path: `/api/v1/rules` (no bare list — use {@link listByRuleSet}).
 */
@Injectable({ providedIn: 'root' })
export class RuleService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/rules';
  private readonly listSuperseded = new Subject<void>();
  private readonly librarySuperseded = new Subject<void>();
  private listRuleSetId: number | null = null;

  readonly rules = signal<RuleDto[]>([]);
  readonly confirmedRuleSetId = signal<number | null>(null);
  readonly selectedRule = signal<RuleDto | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly pagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  });

  readonly isEmpty = computed(() => this.rules().length === 0 && !this.loading());

  readonly libraryEntries = signal<RuleLibraryEntryDto[]>([]);
  readonly libraryLoading = signal(false);
  readonly libraryError = signal<string | null>(null);
  readonly libraryPagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  });
  readonly libraryDistinctRuleSets = signal(0);

  /** Cross-set library. Does not replace {@link listByRuleSet}. */
  searchLibrary(query: RuleLibraryQuery = {}): void {
    this.librarySuperseded.next();
    this.libraryError.set(null);
    this.libraryLoading.set(true);
    const page = query.page ?? 0;
    const size = query.size ?? 20;
    let params = new HttpParams().set('page', page).set('size', size);
    const text = query.q?.trim();
    if (text) {
      params = params.set('q', text);
    }
    if (query.status) {
      params = params.set('status', query.status);
    }
    if (query.ruleType) {
      params = params.set('ruleType', query.ruleType);
    }
    if (query.ruleSetId != null) {
      params = params.set('ruleSetId', query.ruleSetId);
    }
    if (query.readiness) {
      params = params.set('readiness', query.readiness);
    }
    for (const key of ['applicability', 'effectiveDate', 'owner'] as const) {
      const value = query[key]?.trim();
      if (value) params = params.set(key, value);
    }
    this.http
      .get<RuleLibraryPage>(`${this.basePath}/library`, { params })
      .pipe(
        takeUntil(this.librarySuperseded),
        finalize(() => this.libraryLoading.set(false)),
      )
      .subscribe({
        next: (result) => {
          this.libraryEntries.set(result.content ?? []);
          this.libraryDistinctRuleSets.set(result.distinctRuleSetCount ?? 0);
          this.libraryPagination.set({
            page: result.number ?? page,
            size: result.size ?? size,
            totalElements: result.totalElements ?? 0,
            totalPages: result.totalPages ?? 0,
          });
        },
        error: (err) => {
          this.libraryError.set(httpErrorMessage(err, 'An error occurred'));
        },
      });
  }

  listByRuleSet(ruleSetId: number, page = 0, size = 20): void {
    this.listSuperseded.next();
    if (this.listRuleSetId !== ruleSetId) {
      this.listRuleSetId = ruleSetId;
      this.rules.set([]);
      this.confirmedRuleSetId.set(null);
      this.pagination.set({ page, size, totalElements: 0, totalPages: 0 });
    }
    this.error.set(null);
    this.loading.set(true);
    const params = new HttpParams().set('page', page).set('size', size);
    this.http
      .get<SpringPageResponse<RuleDto>>(`${this.basePath}/by-rule-set/${ruleSetId}`, {
        params,
      })
      .pipe(takeUntil(this.listSuperseded), finalize(() => this.loading.set(false)))
      .subscribe({
        next: (p) => {
          this.rules.set(p.content ?? (p as unknown as RuleDto[]));
          this.confirmedRuleSetId.set(ruleSetId);
          if (p.totalElements !== undefined) {
            this.pagination.set({
              page: p.number ?? 0,
              size: p.size ?? size,
              totalElements: p.totalElements ?? 0,
              totalPages: p.totalPages ?? 0,
            });
          }
        },
        error: (err) => {
          this.error.set(httpErrorMessage(err, 'An error occurred'));
        },
      });
  }

  getById(id: number): void {
    this.error.set(null);
    this.loading.set(true);
    this.http
      .get<RuleDto>(`${this.basePath}/${id}`)
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: (rule) => this.selectedRule.set(rule),
        error: (err) => {
          this.error.set(httpErrorMessage(err, 'An error occurred'));
        },
      });
  }

  create(request: RuleCreateRequest): Observable<RuleDto> {
    return this.http.post<RuleDto>(this.basePath, request);
  }

  update(id: number, request: RuleUpdateRequest): Observable<RuleDto> {
    return this.http.put<RuleDto>(`${this.basePath}/${id}`, request);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.basePath}/${id}`);
  }

  /** Validate DRL syntax without executing. */
  validateSyntax(id: number): Observable<void> {
    return this.http.post<void>(`${this.basePath}/${id}/validate`, {});
  }

  analyzeImpact(id: number): Observable<RuleImpactDto> {
    return this.http.get<RuleImpactDto>(`${this.basePath}/${id}/impact`);
  }
}

export interface RuleLibraryQuery {
  applicability?: string;
  effectiveDate?: string;
  owner?: string;
  q?: string;
  status?: RuleStatus | '';
  ruleType?: RuleType | '';
  ruleSetId?: number | null;
  readiness?: RuleReadiness | '';
  page?: number;
  size?: number;
}
