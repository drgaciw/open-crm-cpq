import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, Subject, of, throwError } from 'rxjs';
import { AssetHistoryEntryDto, SupersedeChainDto } from '@frontend/shared-models';
import { AssetHistoryDrawerComponent } from './asset-history-drawer.component';
import { ContractService } from '../contract.service';
import { MOCK_ASSETS } from '../contracts.mock';

describe('AssetHistoryDrawerComponent', () => {
  let fixture: ComponentFixture<AssetHistoryDrawerComponent>;
  let assetHistory: ReturnType<typeof vi.fn>;
  let assetSupersedeChain: ReturnType<typeof vi.fn>;

  async function render(
    historyAnswer: Observable<AssetHistoryEntryDto[]> = of([
      {
        assetId: 'a-31',
        accountId: 'ACME-001',
        eventType: 'CREATED',
        effectiveDate: '2026-12-01',
        effectiveEnd: '2027-11-30',
        quantity: 25,
        sourceAmendmentId: 'amd-001',
      },
    ]),
    chainAnswer: Observable<SupersedeChainDto> = of({
      assetId: 'a-31',
      direction: 'both',
      predecessors: [{ assetId: 'a-30', effectiveDate: '2025-12-01', distance: 1 }],
      successors: [{ assetId: 'a-32', effectiveDate: '2027-12-01', distance: 1 }],
    }),
  ) {
    assetHistory = vi.fn().mockReturnValue(historyAnswer);
    assetSupersedeChain = vi.fn().mockReturnValue(chainAnswer);
    await TestBed.configureTestingModule({
      imports: [AssetHistoryDrawerComponent],
      providers: [
        provideNoopAnimations(),
        { provide: ContractService, useValue: { assetHistory, assetSupersedeChain } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(AssetHistoryDrawerComponent);
    fixture.componentRef.setInput('asset', MOCK_ASSETS[0]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;

  it('loads and displays asset history entries and supersede chain hops', async () => {
    await render();
    expect(assetHistory).toHaveBeenCalledWith('a-31');
    expect(assetSupersedeChain).toHaveBeenCalledWith('a-31', 'both');
    const drawer = el().querySelector('[data-testid="asset-history-drawer"]');
    expect(drawer?.getAttribute('role')).toBe('dialog');
    expect(drawer?.getAttribute('aria-modal')).toBe('true');
    expect(el().querySelector('[data-testid="supersede-chain-content"]')?.textContent).toContain('a-30');
    expect(el().querySelector('[data-testid="supersede-chain-content"]')?.textContent).toContain('a-32');
    expect(el().querySelector('[data-testid="asset-history-list"]')?.textContent).toContain('CREATED');
    expect(el().querySelector('[data-testid="asset-history-list"]')?.textContent).toContain('amd-001');
  });

  it('shows loading state while requests are in flight', async () => {
    const history$ = new Subject<AssetHistoryEntryDto[]>();
    const chain$ = new Subject<SupersedeChainDto>();
    await render(history$, chain$);
    expect(el().querySelector('[data-testid="asset-history-loading"]')?.getAttribute('aria-busy')).toBe('true');
    history$.next([]);
    history$.complete();
    chain$.next({ assetId: 'a-31', direction: 'both', predecessors: [], successors: [] });
    chain$.complete();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-history-empty"]')).toBeTruthy();
    expect(el().querySelector('[data-testid="supersede-chain-empty"]')).toBeTruthy();
  });

  it('shows 403 access denied notice when InstalledBase.Read is missing', async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 403 })),
      throwError(() => new HttpErrorResponse({ status: 403 })),
    );
    expect(el().querySelector('[data-testid="asset-history-denied"]')?.textContent).toContain(
      'InstalledBase.Read',
    );
  });

  it('shows error banner and retries on failure', async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 503 })),
      of({ assetId: 'a-31', direction: 'both', predecessors: [], successors: [] }),
    );
    const errBanner = el().querySelector('[data-testid="asset-history-error"]');
    expect(errBanner?.getAttribute('role')).toBe('alert');
    const retryBtn = errBanner?.querySelector('button') as HTMLButtonElement;
    assetHistory.mockReturnValue(of([]));
    retryBtn.click();
    fixture.detectChanges();
    expect(assetHistory).toHaveBeenCalledTimes(2);
    expect(el().querySelector('[data-testid="asset-history-empty"]')).toBeTruthy();
  });

  it('emits closed on Close button click and Escape key', async () => {
    await render();
    const closedSpy = vi.fn();
    fixture.componentInstance.closed.subscribe(closedSpy);

    const closeBtn = el().querySelector('[data-testid="close-asset-history-drawer"]') as HTMLButtonElement;
    expect(closeBtn.getAttribute('aria-label')).toBe('Close asset history drawer');
    closeBtn.click();
    expect(closedSpy).toHaveBeenCalledTimes(1);

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(closedSpy).toHaveBeenCalledTimes(2);
  });
});
