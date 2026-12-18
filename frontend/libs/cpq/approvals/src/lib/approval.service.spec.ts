import { TestBed } from '@angular/core/testing';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { errorInterceptor, NotificationService } from '@frontend/shared-data-access';
import { firstValueFrom } from 'rxjs';
import { ApprovalService } from './approval.service';
import {
  ApprovalHistoryEntryDto,
  ApprovalRequestDto,
} from '@frontend/shared-models';
import { MOCK_PENDING_APPROVALS } from './approvals.mock';

function approval(
  partial: Partial<ApprovalRequestDto> &
    Pick<ApprovalRequestDto, 'id' | 'quoteId' | 'tier'>,
): ApprovalRequestDto {
  return {
    status: 'PENDING',
    ...partial,
  };
}

describe('ApprovalService', () => {
  let service: ApprovalService;
  let httpMock: HttpTestingController;
  const notify = vi.fn();

  beforeEach(() => {
    notify.mockClear();
    TestBed.configureTestingModule({
      providers: [
        ApprovalService,
        provideHttpClient(withInterceptors([errorInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: { error: notify } },
      ],
    });
    service = TestBed.inject(ApprovalService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('listInbox GETs role-scoped quote BFF /api/v1/quotes/approvals/inbox (DRG-1005)', () => {
    service.listInbox();
    const req = httpMock.expectOne('/api/v1/quotes/approvals/inbox');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_PENDING_APPROVALS);
    expect(service.pending()).toEqual(MOCK_PENDING_APPROVALS);
    expect(service.loading()).toBe(false);
  });

  it('normalizes RoutingApprovalDto wire fields including SLA deadline and escalation metadata', () => {
    service.listInbox();
    const req = httpMock.expectOne('/api/v1/quotes/approvals/inbox');
    req.flush({
      success: true,
      data: [
        {
          id: 42,
          uuid: 'apr-42',
          quoteId: '107',
          approvalTier: 'SALES_VP',
          status: 'PENDING',
          requesterId: 'rep-alice',
          submittedAt: '2026-12-08T10:00:00Z',
          reason: '25% discount requested',
          slaDeadline: '2026-12-09T10:00:00Z',
          escalatedFromTier: 'DEAL_DESK',
          escalatedAt: '2026-12-08T18:00:00Z',
          escalationPath: 'DEAL_DESK->SALES_VP',
        },
      ],
    });

    expect(service.pending()).toEqual([
      {
        id: 42,
        uuid: 'apr-42',
        quoteId: 107,
        tier: 'SALES_VP',
        status: 'PENDING',
        requestedBy: 'rep-alice',
        requestedAt: '2026-12-08T10:00:00Z',
        comments: '25% discount requested',
        slaDeadline: '2026-12-09T10:00:00Z',
        escalatedFromTier: 'DEAL_DESK',
        escalatedAt: '2026-12-08T18:00:00Z',
        escalationPath: 'DEAL_DESK->SALES_VP',
      },
    ]);
  });

  it('does not call /api/v1/quotes/approvals/pending or approval-routing /api/v1/approvals paths', () => {
    service.listPending();
    const req = httpMock.expectOne('/api/v1/quotes/approvals/inbox');
    expect(req.request.url).not.toContain('/api/v1/approvals/');
    expect(req.request.url).not.toContain('/pending');
    expect(req.request.url).toBe('/api/v1/quotes/approvals/inbox');
    req.flush([]);
  });

  it('approve POSTs /api/v1/quotes/approvals/{id}/approve and drops from pending', async () => {
    service.pending.set([...MOCK_PENDING_APPROVALS]);
    const result = firstValueFrom(
      service.approve(10, { comments: 'Looks good' }),
    );
    const req = httpMock.expectOne('/api/v1/quotes/approvals/10/approve');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ comments: 'Looks good' });
    const body = approval({
      id: 10,
      quoteId: 7,
      tier: 'DEAL_DESK',
      status: 'APPROVED',
    });
    req.flush(body);
    await expect(result).resolves.toMatchObject({ status: 'APPROVED' });
    expect(service.pending().map((a) => a.id)).toEqual([11]);
  });

  it('reject POSTs /api/v1/quotes/approvals/{id}/reject and drops from pending', async () => {
    service.pending.set([...MOCK_PENDING_APPROVALS]);
    const result = firstValueFrom(
      service.reject(11, { comments: 'Discount too high' }),
    );
    const req = httpMock.expectOne('/api/v1/quotes/approvals/11/reject');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ comments: 'Discount too high' });
    req.flush(
      approval({
        id: 11,
        quoteId: 8,
        tier: 'CFO',
        status: 'REJECTED',
      }),
    );
    await expect(result).resolves.toMatchObject({ status: 'REJECTED' });
    expect(service.pending().map((a) => a.id)).toEqual([10]);
  });

  it('getHistory GETs quote BFF /api/v1/quotes/{quoteId}/approvals/history', async () => {
    const historyPromise = firstValueFrom(service.getHistory(7));
    const req = httpMock.expectOne('/api/v1/quotes/7/approvals/history');
    expect(req.request.method).toBe('GET');
    expect(req.request.url).not.toContain('/api/v1/approvals/');
    const entries: ApprovalHistoryEntryDto[] = [
      {
        id: 101,
        approvalId: 10,
        quoteId: '7',
        kind: 'ESCALATION',
        eventName: 'SLA_ESCALATED',
        occurredAt: '2026-12-08T18:00:00Z',
        fromTier: 'DEAL_DESK',
        toTier: 'SALES_VP',
        body: 'Escalated after SLA deadline elapsed',
      },
    ];
    req.flush({ success: true, data: entries });
    await expect(historyPromise).resolves.toEqual(entries);
  });

  it('addComment POSTs quote BFF /api/v1/quotes/{quoteId}/approvals/{approvalId}/comments', async () => {
    const commentPromise = firstValueFrom(
      service.addComment(7, 10, 'Margin approved with multi-year lock-in'),
    );
    const req = httpMock.expectOne('/api/v1/quotes/7/approvals/10/comments');
    expect(req.request.method).toBe('POST');
    expect(req.request.url).not.toContain('/api/v1/approvals/');
    expect(req.request.body).toEqual({
      body: 'Margin approved with multi-year lock-in',
    });
    const created: ApprovalHistoryEntryDto = {
      id: 202,
      approvalId: 10,
      quoteId: '7',
      commentId: 202,
      kind: 'COMMENT',
      eventName: 'COMMENT_ADDED',
      occurredAt: '2026-12-09T12:00:00Z',
      actorId: 'vp-jane',
      body: 'Margin approved with multi-year lock-in',
    };
    req.flush({ success: true, data: created });
    await expect(commentPromise).resolves.toEqual(created);
  });

  it('reports routing outages inline without exposing transport details and recovers on retry', () => {
    const url = '/api/v1/quotes/approvals/inbox';
    service.listInbox();
    httpMock.expectOne(url).flush(
      {
        errorCode: 'APPROVAL_ROUTING_UNAVAILABLE',
        message: 'Failed to call approval-routing inbox: http://localhost:8085 Connection refused: getsockopt',
        traceId: 'test-trace',
      },
      { status: 502, statusText: 'Bad Gateway' },
    );
    expect(service.error()).toContain('Approvals are temporarily unavailable');
    expect(service.error()).not.toMatch(/localhost|getsockopt|approval-routing/);
    expect(service.error()).toContain('test-trace');
    expect(notify).not.toHaveBeenCalled();
    expect(service.isEmpty()).toBe(false);

    service.listInbox();
    httpMock.expectOne(url).flush(MOCK_PENDING_APPROVALS);
    expect(service.error()).toBeNull();
    expect(service.pending()).toEqual(MOCK_PENDING_APPROVALS);
  });

  it('listInbox records HTTP error message', () => {
    service.listInbox();
    const req = httpMock.expectOne('/api/v1/quotes/approvals/inbox');
    req.flush(
      { message: 'BFF unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    expect(service.error()).toBeTruthy();
    expect(service.loading()).toBe(false);
  });

  it('reports an empty inbox only after a successful inbox read', () => {
    const url = '/api/v1/quotes/approvals/inbox';
    expect(service.isEmpty()).toBe(false);

    service.listInbox();
    httpMock.expectOne(url).flush([]);
    expect(service.isEmpty()).toBe(true);

    service.listInbox();
    httpMock.expectOne(url).flush(
      { message: 'BFF unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    expect(service.isEmpty()).toBe(false);
    service.error.set(null);
    expect(service.isEmpty()).toBe(false);

    service.listInbox();
    httpMock.expectOne(url).flush([]);
    expect(service.isEmpty()).toBe(true);
  });
});
