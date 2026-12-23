import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, of, Subject, throwError } from 'rxjs';
import { AmendmentListComponent } from './amendment-list.component';
import { LifecycleAmendmentService } from '../lifecycle-amendment.service';
import { AmendmentListPage } from '../lifecycle-amendment.models';

const CONTRACT_ID = '22222222-2222-4222-8222-222222222222';

const SAMPLE_PAGE: AmendmentListPage = {
  content: [
    {
      id: '11111111-1111-4111-8111-111111111111',
      contractId: CONTRACT_ID,
      provisionalNumber: 'P-2026-001',
      amendmentNumber: null,
      documentKind: 'AMENDMENT',
      status: 'DRAFT',
      signaturePolicy: 'CLICK_THROUGH',
      actionDate: '2026-12-08',
      contractEffectiveDate: '2026-12-15',
    },
    {
      id: '33333333-3333-4333-8333-333333333333',
      contractId: CONTRACT_ID,
      provisionalNumber: 'P-2026-000',
      amendmentNumber: 'C-A001',
      documentKind: 'AMENDMENT',
      status: 'EXECUTED',
      signaturePolicy: 'NOT_REQUIRED',
      actionDate: '2026-11-01',
      contractEffectiveDate: '2026-11-01',
    },
  ],
  page: 0,
  size: 20,
  totalElements: 2,
  totalPages: 1,
};

describe('AmendmentListComponent', () => {
  let fixture: ComponentFixture<AmendmentListComponent>;
  let listByContract: ReturnType<typeof vi.fn>;

  async function render(
    response: Observable<AmendmentListPage> = of(SAMPLE_PAGE),
    query: Record<string, string> = {},
  ) {
    listByContract = vi.fn().mockReturnValue(response);
    await TestBed.configureTestingModule({
      imports: [AmendmentListComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: LifecycleAmendmentService, useValue: { listByContract } },
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: convertToParamMap({ id: CONTRACT_ID }),
              queryParamMap: convertToParamMap(query),
            },
          },
        },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(AmendmentListComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;

  it('renders loaded amendment rows inside shared DataTableComponent with dash for unexecuted amendmentNumber', async () => {
    await render();
    expect(listByContract).toHaveBeenCalledWith(CONTRACT_ID, 0, 20);
    const table = el().querySelector('[data-testid="data-table"]');
    expect(table).toBeTruthy();
    expect(table?.textContent).toContain('P-2026-001');
    expect(table?.textContent).toContain('C-A001');
    expect(table?.textContent).toContain('Click-through');
    expect(table?.textContent).toContain('—');
  });

  it('navigates to amendment detail on row click and to start amendment on Start amendment click', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);

    const startBtn = el().querySelector('[data-testid="start-amendment-btn"]') as HTMLButtonElement;
    startBtn.click();
    expect(navigate).toHaveBeenCalledWith(
      ['/contracts', CONTRACT_ID, 'amendments', 'new'],
      { queryParamsHandling: 'preserve' },
    );

    fixture.componentInstance.openAmendment({
      id: '11111111-1111-4111-8111-111111111111',
      provisionalNumber: 'P-2026-001',
      amendmentNumber: '—',
      documentKind: 'AMENDMENT',
      status: 'DRAFT',
      signaturePolicy: 'Click-through',
      actionDate: '2026-12-08',
      contractEffectiveDate: '2026-12-15',
    });
    expect(navigate).toHaveBeenCalledWith(
      ['/contracts', CONTRACT_ID, 'amendments', '11111111-1111-4111-8111-111111111111'],
      { queryParamsHandling: 'preserve' },
    );
  });

  async function clickBack(query: Record<string, string>) {
    await render(of(SAMPLE_PAGE), query);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    Array.from(el().querySelectorAll('button'))
      .find((b) => b.textContent?.includes('Back to contract'))
      ?.click();
    return navigate;
  }

  it('goes back to the originating subscription contract detail', async () => {
    const navigate = await clickBack({ subscriptionId: '7' });
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/contracts', 7]);
  });

  it('goes back to the contracts list on a deep link without a subscription id', async () => {
    const navigate = await clickBack({});
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/contracts']);
  });

  it.each([
    '',
    'abc',
    'NaN',
    '0',
    '-7',
    '7.5',
    '1e3',
    '0x7',
    ' 7 ',
    '9007199254740993',
    CONTRACT_ID,
  ])('goes back to the contracts list for the junk subscription id %j', async (value) => {
    const navigate = await clickBack({ subscriptionId: value });
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/contracts']);
  });

  it('shows honest empty state when the contract has no amendments', async () => {
    await render(of({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }));
    expect(el().textContent).toContain('No amendment documents');
    expect(el().textContent).toContain(
      'This contract has no original and no amendments in the document list.',
    );
    expect(el().querySelector('[data-testid="data-table"]')).toBeNull();
  });

  it('shows fail-closed role=alert banner on 404 or 503 without inventing rows', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 503 })));
    const alert = el().querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('unavailable');
    expect(el().querySelector('[data-testid="data-table"]')).toBeNull();
  });

  it('blocks Start during loading and after a failed lookup, then enables it on successful retry', async () => {
    const pending = new Subject<AmendmentListPage>();
    await render(pending);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const start = el().querySelector<HTMLButtonElement>('[data-testid="start-amendment-btn"]')!;
    expect(start.disabled).toBe(true);
    pending.error(new HttpErrorResponse({ status: 404 }));
    fixture.detectChanges();
    expect(start.disabled).toBe(true);
    start.click();
    fixture.componentInstance.startAmendment();
    expect(navigate).not.toHaveBeenCalled();
    listByContract.mockReturnValue(of(SAMPLE_PAGE));
    el().querySelector<HTMLButtonElement>('[role="alert"] button')!.click();
    fixture.detectChanges();
    expect(start.disabled).toBe(false);
    start.click();
    expect(navigate).toHaveBeenCalledWith(
      ['/contracts', CONTRACT_ID, 'amendments', 'new'],
      { queryParamsHandling: 'preserve' },
    );
  });

  it('shows fail-closed role=alert banner on 404', async () => {
    await render(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 404,
            error: { errorCode: 'NOT_FOUND', message: 'Contract not found' },
          }),
      ),
    );
    const alert = el().querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('NOT_FOUND');
    expect(alert?.textContent).toContain('Contract not found');
  });

  const meta = () => el().querySelector('[data-testid="list-view-meta"]')!.textContent!.trim();
  const live = () => el().querySelector('[data-testid="amendment-list-status"]')!;

  it('announces loading, shows no count and links the disabled Start reason', async () => {
    await render(new Subject<AmendmentListPage>());
    expect(meta()).toBe('');
    expect(live().getAttribute('role')).toBe('status');
    expect(live().textContent).toContain('Loading amendment documents');
    const start = el().querySelector('[data-testid="start-amendment-btn"]')!;
    expect(start.getAttribute('aria-describedby')).toBe(live().id);
  });

  it('shows no count after a failed load and links the disabled Start reason to the error', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 503 })));
    expect(meta()).toBe('');
    const start = el().querySelector('[data-testid="start-amendment-btn"]')!;
    const reason = el().querySelector(`#${start.getAttribute('aria-describedby')}`);
    expect(reason?.textContent).toContain('unavailable');
  });

  it('keeps focus inside the list on Retry', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 503 })));
    listByContract.mockReturnValue(new Subject<AmendmentListPage>());
    const retry = el().querySelector<HTMLButtonElement>('[role="alert"] button')!;
    document.body.appendChild(el());
    retry.focus();
    retry.click();
    fixture.detectChanges();
    expect(document.activeElement?.getAttribute('aria-label')).toBe('Amendment documents');
    expect(listByContract).toHaveBeenCalledTimes(2);
    el().remove();
  });

  it('announces a page change and links the disabled Start reason while keeping the table', async () => {
    await render();
    listByContract.mockReturnValue(new Subject<AmendmentListPage>());
    fixture.componentInstance.onPage({ pageIndex: 1, pageSize: 20, length: 2 });
    fixture.detectChanges();
    expect(live().textContent).toContain('Loading amendment documents');
    const start = el().querySelector('[data-testid="start-amendment-btn"]')!;
    expect(start.getAttribute('aria-describedby')).toBe(live().id);
    expect(el().querySelector('[data-testid="data-table"]')).toBeTruthy();
  });
});
