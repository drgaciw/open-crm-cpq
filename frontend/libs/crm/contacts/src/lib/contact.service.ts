import { Injectable, inject, signal, computed } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable, Subject, finalize, takeUntil } from 'rxjs';
import {
  ContactDto,
  ContactCreateRequest,
  ContactUpdateRequest,
  PaginationMeta,
  SpringPageResponse,
} from '@frontend/shared-models';

/** H1-shaped banner text: `message [CODE]` when errorCode is present. */
function httpErrorMessage(err: unknown): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || 'An error occurred';
  if (code) return `${message} [${code}]`;
  return message;
}

@Injectable({ providedIn: 'root' })
export class ContactService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/contacts';
  private readonly listSuperseded = new Subject<void>();
  private readonly detailSuperseded = new Subject<void>();
  private detailRequestSeq = 0;

  readonly contacts = signal<ContactDto[]>([]);
  readonly selectedContact = signal<ContactDto | null>(null);
  readonly hasConfirmedPage = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly pagination = signal<PaginationMeta>({
    page: 0, size: 20, totalElements: 0, totalPages: 0,
  });

  readonly isEmpty = computed(() => this.contacts().length === 0 && !this.loading());

  list(page = 0, size = 20, sort = 'lastName,asc'): void {
    const params = new HttpParams()
      .set('page', page).set('size', size).set('sort', sort);
    this.loadPage(this.basePath, params, size);
  }

  getById(id: number): void {
    // Finalize any superseded detail read and clear the previous record before loading the next one.
    const seq = ++this.detailRequestSeq;
    this.detailSuperseded.next();
    this.selectedContact.set(null);
    this.error.set(null);
    if (!Number.isFinite(id)) {
      this.loading.set(false);
      this.error.set('Invalid contact identifier');
      return;
    }
    this.loading.set(true);
    this.http.get<ContactDto>(`${this.basePath}/${id}`)
      .pipe(
        takeUntil(this.detailSuperseded),
        finalize(() => {
          if (this.detailRequestSeq === seq) {
            this.loading.set(false);
          }
        }),
      )
      .subscribe({
        next: (c) => {
          if (this.detailRequestSeq === seq) {
            this.selectedContact.set(c);
          }
        },
        error: (err) => {
          if (this.detailRequestSeq === seq) {
            this.selectedContact.set(null);
            this.error.set(httpErrorMessage(err));
          }
        }
      });
  }

  create(request: ContactCreateRequest): Observable<ContactDto> {
    return this.http.post<ContactDto>(this.basePath, request);
  }

  update(id: number, request: ContactUpdateRequest): Observable<ContactDto> {
    return this.http.put<ContactDto>(`${this.basePath}/${id}`, request);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.basePath}/${id}`);
  }

  search(query: string): void {
    this.loadPage(`${this.basePath}/search`, new HttpParams().set('q', query), 20);
  }

  private loadPage(path: string, params: HttpParams, size: number): void {
    // Finalize the superseded page read before marking the current request as loading.
    this.listSuperseded.next();
    this.hasConfirmedPage.set(false);
    this.error.set(null);
    this.loading.set(true);
    // Interceptor rebuilds List+PageInfo into SpringPageResponse
    this.http.get<SpringPageResponse<ContactDto>>(path, { params })
      .pipe(takeUntil(this.listSuperseded), finalize(() => this.loading.set(false)))
      .subscribe({
        next: (p) => {
          this.contacts.set(p.content ?? p);
          this.hasConfirmedPage.set(true);
          if (p.totalElements !== undefined) {
            this.pagination.set({
              page: p.number ?? 0, size: p.size ?? size,
              totalElements: p.totalElements ?? 0, totalPages: p.totalPages ?? 0,
            });
          }
        },
        error: (err) => {
          this.error.set(httpErrorMessage(err));
        }
      });
  }
}
