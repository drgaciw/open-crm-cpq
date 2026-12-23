import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { Observable, Subject, of, throwError } from 'rxjs';
import { AssetDto, SubscriptionDto } from '@frontend/shared-models';
import { AssetListComponent } from './asset-list.component';
import { ContractService } from '../contract.service';
import { MOCK_ASSETS, MOCK_CONTRACTS } from '../contracts.mock';

describe('AssetListComponent', () => {
  let fixture: ComponentFixture<AssetListComponent>;
  let assets: ReturnType<typeof vi.fn>;
  let get: ReturnType<typeof vi.fn>;
  let activate: ReturnType<typeof vi.fn>;
  let suspend: ReturnType<typeof vi.fn>;
  let cancel: ReturnType<typeof vi.fn>;
  let assetHistory: ReturnType<typeof vi.fn>;
  let assetSupersedeChain: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;

  async function render(
    answer: Observable<AssetDto[]> = of(MOCK_ASSETS),
    options?: {
      subscription?: SubscriptionDto;
      dialogConfirmed?: boolean;
    },
  ) {
    const linkedSub: SubscriptionDto = options?.subscription ?? {
      ...MOCK_CONTRACTS[0],
      contractId: '22222222-2222-4222-8222-222222222222',
    };
    assets = vi.fn().mockReturnValue(answer);
    get = vi.fn().mockReturnValue(of(linkedSub));
    activate = vi.fn().mockReturnValue(of({ ...linkedSub, status: 'ACTIVE' }));
    suspend = vi.fn().mockReturnValue(of({ ...linkedSub, status: 'SUSPENDED' }));
    cancel = vi.fn().mockReturnValue(of({ ...linkedSub, status: 'CANCELLED' }));
    assetHistory = vi.fn().mockReturnValue(
      of([
        {
          assetId: 'a-31',
          accountId: 'ACME-001',
          eventType: 'CREATED',
          effectiveDate: '2026-12-01',
          quantity: 25,
        },
      ]),
    );
    assetSupersedeChain = vi.fn().mockReturnValue(
      of({
        assetId: 'a-31',
        direction: 'both',
        predecessors: [{ assetId: 'a-30', effectiveDate: '2025-12-01', distance: 1 }],
        successors: [],
      }),
    );
    dialogOpen = vi
      .fn()
      .mockReturnValue({ afterClosed: () => of(options?.dialogConfirmed ?? true) });

    await TestBed.configureTestingModule({
      imports: [AssetListComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: ContractService,
          useValue: { assets, get, activate, suspend, cancel, assetHistory, assetSupersedeChain },
        },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(AssetListComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;
  const text = () => el().textContent?.replace(/\s+/g, ' ') ?? '';

  it('loads the installed base', async () => {
    await render();
    expect(assets).toHaveBeenCalledWith();
  });

  it('lists assets by product, account, quantity, status label and term', async () => {
    await render();
    const row = el().querySelector('tbody tr')?.textContent?.replace(/\s+/g, ' ') ?? '';
    expect(row).toContain('ANALYTICS-PRO');
    expect(row).toContain('ACME-001');
    expect(row).toContain('25');
    expect(row).toContain('Active');
    expect(row).not.toContain('ACTIVE');
    expect(row).toContain('2026-12-01');
  });

  it('places the populated table in a named, keyboard-focusable scroll area', async () => {
    await render();
    const table = el().querySelector('table[aria-label="Assets"]');
    expect(table?.closest('[role="region"][aria-label="Asset columns"][tabindex="0"]')).toBeTruthy();
  });

  it('links an asset to its contract', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const link = el().querySelector('button[aria-label="Open contract 7"]') as HTMLButtonElement;
    link.click();
    expect(navigate).toHaveBeenCalledWith(['/contracts', 7]);
  });

  it('links directly to contract amendments when the linked subscription has a valid CAM contractId UUID', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const btn = el().querySelector('[data-testid="asset-amendments-btn"]') as HTMLButtonElement;
    expect(btn.disabled).toBe(false);
    expect(btn.getAttribute('aria-label')).toContain('ANALYTICS-PRO');
    btn.click();
    expect(navigate).toHaveBeenCalledWith(
      ['/contracts', '22222222-2222-4222-8222-222222222222', 'amendments'],
      { queryParams: { subscriptionId: 7 } },
    );
  });

  it('disables Amendments when the linked subscription has no CAM contractId UUID', async () => {
    await render(of(MOCK_ASSETS), { subscription: { ...MOCK_CONTRACTS[0], contractId: null } });
    const btn = el().querySelector('[data-testid="asset-amendments-btn"]') as HTMLButtonElement;
    expect(btn.disabled).toBe(true);
    expect(btn.title).toContain('UUID');
  });

  it('activates a PENDING linked subscription after confirmation and surfaces feedback', async () => {
    await render(of(MOCK_ASSETS), { subscription: { ...MOCK_CONTRACTS[0], status: 'PENDING' } });
    const activateBtn = el().querySelector('[data-testid="asset-action-activate"]') as HTMLButtonElement;
    const suspendBtn = el().querySelector('[data-testid="asset-action-suspend"]') as HTMLButtonElement;
    expect(activateBtn.disabled).toBe(false);
    expect(suspendBtn.disabled).toBe(true);

    activateBtn.click();
    fixture.detectChanges();
    expect(dialogOpen).toHaveBeenCalledTimes(1);
    expect(activate).toHaveBeenCalledWith(7);
    expect(el().querySelector('[data-testid="asset-lifecycle-feedback"]')?.textContent).toContain('activated');
  });

  it('suspends and terminates an ACTIVE linked subscription after confirmation', async () => {
    await render(of(MOCK_ASSETS), { subscription: { ...MOCK_CONTRACTS[0], status: 'ACTIVE' } });
    const suspendBtn = el().querySelector('[data-testid="asset-action-suspend"]') as HTMLButtonElement;
    const cancelBtn = el().querySelector('[data-testid="asset-action-cancel"]') as HTMLButtonElement;
    expect(suspendBtn.disabled).toBe(false);
    expect(suspendBtn.title).toContain('DRG-903');
    expect(cancelBtn.disabled).toBe(false);

    suspendBtn.click();
    fixture.detectChanges();
    expect(suspend).toHaveBeenCalledWith(7);
    expect(el().querySelector('[data-testid="asset-lifecycle-feedback"]')?.textContent).toContain('suspended');

    cancelBtn.click();
    fixture.detectChanges();
    expect(cancel).toHaveBeenCalledWith(7);
    expect(el().querySelector('[data-testid="asset-lifecycle-feedback"]')?.textContent).toContain('terminated');
  });

  it('skips lifecycle mutation when confirmation dialog is cancelled', async () => {
    await render(of(MOCK_ASSETS), {
      subscription: { ...MOCK_CONTRACTS[0], status: 'PENDING' },
      dialogConfirmed: false,
    });
    const activateBtn = el().querySelector('[data-testid="asset-action-activate"]') as HTMLButtonElement;
    activateBtn.click();
    fixture.detectChanges();
    expect(dialogOpen).toHaveBeenCalledTimes(1);
    expect(activate).not.toHaveBeenCalled();
  });

  it('surfaces 403 and 409 lifecycle errors in an accessible alert banner', async () => {
    await render(of(MOCK_ASSETS), { subscription: { ...MOCK_CONTRACTS[0], status: 'PENDING' } });
    activate.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
    (el().querySelector('[data-testid="asset-action-activate"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-lifecycle-error"]')?.getAttribute('role')).toBe('alert');
    expect(el().querySelector('[data-testid="asset-lifecycle-error"]')?.textContent).toContain('403');

    activate.mockReturnValue(
      throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Already active' } })),
    );
    (el().querySelector('[data-testid="asset-action-activate"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-lifecycle-error"]')?.textContent).toContain('409');
    expect(el().querySelector('[data-testid="asset-lifecycle-error"]')?.textContent).toContain('Already active');
  });

  it('disables lifecycle actions with DRG-903 note when an asset has no linked subscription', async () => {
    await render(of([{ ...MOCK_ASSETS[0], subscriptionId: undefined }]));
    const suspendBtn = el().querySelector('[data-testid="asset-action-suspend"]') as HTMLButtonElement;
    expect(suspendBtn.disabled).toBe(true);
    expect(suspendBtn.title).toContain('DRG-903');
  });

  it('opens and closes the read-only Asset History & Supersede-Chain drawer', async () => {
    await render();
    const historyBtn = el().querySelector('[data-testid="asset-history-btn"]') as HTMLButtonElement;
    historyBtn.click();
    fixture.detectChanges();

    expect(el().querySelector('[data-testid="asset-history-drawer"]')).toBeTruthy();
    expect(assetHistory).toHaveBeenCalledWith('a-31');
    expect(assetSupersedeChain).toHaveBeenCalledWith('a-31', 'both');
    expect(el().querySelector('[data-testid="supersede-chain-content"]')?.textContent).toContain('a-30');

    (el().querySelector('[data-testid="close-asset-history-drawer"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-history-drawer"]')).toBeNull();
  });

  it('explains the access requirement when the API refuses the read', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 403 })));
    const notice = el().querySelector('.notice[role="status"]');
    expect(notice?.textContent).toContain('Viewing assets requires the InstalledBase.Read role.');
    expect(notice?.textContent).toContain('Ask an administrator to assign it.');
    expect(el().querySelector('table')).toBeNull();
    expect(el().querySelector('[role="alert"]')).toBeNull();
  });

  it('says when there are no assets', async () => {
    await render(of([]));
    expect(text()).toContain('No assets yet');
    expect(text()).toContain('Assets are created when a contract is activated.');
  });

  it('shows any other failure as an error', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 503, statusText: 'Service Unavailable' })));
    expect(el().querySelector('[role="alert"]')?.textContent).toContain('Assets could not be loaded.');
  });

  it('renders inside the SLDS list view with a warning icon tile and the shared data table', async () => {
    await render();
    const card = el().querySelector('[data-testid="list-view"]') as HTMLElement;
    expect(card).toBeTruthy();
    expect(card.querySelector('.list-view-icon')?.classList).toContain('list-view-icon--tone-warning');
    expect(card.querySelector('.list-view-heading h1')?.textContent).toContain('Assets');
    expect(card.querySelector('.list-view-body [data-testid="data-table"] table[aria-label="Assets"]')).toBeTruthy();
    expect(card.querySelector('[data-testid="list-view-meta"]')?.textContent?.trim()).toBe(
      `${MOCK_ASSETS.length} ${MOCK_ASSETS.length === 1 ? 'item' : 'items'}`,
    );
  });

  it('keeps the asset rows non-clickable: only action buttons navigate', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    (el().querySelector('tbody tr') as HTMLElement).click();
    expect(navigate).not.toHaveBeenCalled();
    expect(el().querySelector('tbody tr[tabindex]')).toBeNull();
  });

  it('leaves the meta line empty when the read is refused', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 403 })));
    expect(el().querySelector('[data-testid="list-view-meta"]')?.textContent?.trim()).toBe('');
  });

  const meta = () => el().querySelector('[data-testid="list-view-meta"]')?.textContent?.trim();
  const content = () => el().querySelector('[role="group"][aria-label="Asset list"]');
  const clickRetry = () => {
    const retry = Array.from(el().querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Retry',
    ) as HTMLButtonElement;
    retry.focus();
    retry.click();
    fixture.detectChanges();
  };
  const failure = () => throwError(() => new HttpErrorResponse({ status: 503 }));

  it('announces loading and shows no count meanwhile', async () => {
    await render(new Subject<AssetDto[]>());
    expect(el().querySelector('[data-testid="asset-load-status"]')?.textContent).toContain('Loading assets');
    expect(meta()).toBe('');
  });

  it('shows no count when the read fails', async () => {
    await render(failure());
    expect(meta()).toBe('');
  });

  it('retries a failed read and keeps focus on the list', async () => {
    await render(failure());
    assets.mockReturnValue(of(MOCK_ASSETS));
    clickRetry();
    expect(assets).toHaveBeenCalledTimes(2);
    expect(el().querySelector('table[aria-label="Assets"]')).toBeTruthy();
    expect(content()).toBeTruthy();
    expect(document.activeElement).toBe(content());
  });

  it('keeps focus on the list when Retry fails again', async () => {
    await render(failure());
    clickRetry();
    expect(el().querySelector('[role="alert"]')).toBeTruthy();
    expect(content()).toBeTruthy();
    expect(document.activeElement).toBe(content());
  });

  it('keeps focus on the list after a lifecycle action', async () => {
    await render(of(MOCK_ASSETS), { subscription: { ...MOCK_CONTRACTS[0], status: 'PENDING' } });
    const button = el().querySelector('[data-testid="asset-action-activate"]') as HTMLButtonElement;
    button.focus();
    button.click();
    fixture.detectChanges();
    expect(content()).toBeTruthy();
    expect(document.activeElement).toBe(content());
  });

  it('links disabled Amendments buttons to a visible reason', async () => {
    await render(of(MOCK_ASSETS), { subscription: MOCK_CONTRACTS[0] });
    const button = el().querySelector('[data-testid="asset-amendments-btn"]') as HTMLButtonElement;
    expect(button.disabled).toBe(true);
    const id = button.getAttribute('aria-describedby') ?? 'missing';
    expect(el().querySelector('#' + id)?.textContent).toContain('CAM contract header UUID');
  });

  it('shows no Amendments reason when every row is linked', async () => {
    await render();
    const button = el().querySelector('[data-testid="asset-amendments-btn"]') as HTMLButtonElement;
    expect(button.getAttribute('aria-describedby')).toBeNull();
    expect(el().querySelector('#asset-amendments-reason')).toBeNull();
  });

  const rowButton = (action: string) =>
    el().querySelector(`[data-testid="asset-action-${action}"]`) as HTMLButtonElement;
  const reasonOf = (button: HTMLButtonElement) => {
    const id = button.getAttribute('aria-describedby');
    return id ? (el().querySelector('#' + id)?.textContent?.trim() ?? null) : null;
  };
  const cancelled: SubscriptionDto = { ...MOCK_CONTRACTS[0], status: 'CANCELLED' };

  it('describes each disabled row action with visible text matching its rule', async () => {
    await render(of(MOCK_ASSETS), { subscription: cancelled });
    expect(reasonOf(rowButton('activate'))).toBe('Only PENDING subscriptions can be activated.');
    expect(reasonOf(rowButton('suspend'))).toContain('Only ACTIVE subscriptions can be suspended');
    expect(reasonOf(rowButton('cancel'))).toBe(
      'Only PENDING, ACTIVE or SUSPENDED subscriptions can be terminated.',
    );
  });

  it('leaves enabled row actions undescribed and explains the in-progress lock', async () => {
    await render();
    expect(rowButton('activate').getAttribute('aria-describedby')).toBeNull();
    fixture.componentInstance.pendingRowAction.set({ subscriptionId: 7, action: 'activate' });
    fixture.detectChanges();
    for (const action of ['activate', 'suspend', 'cancel']) {
      expect(reasonOf(rowButton(action))).toBe('A subscription change is in progress.');
      expect(rowButton(action).title).toBe('A subscription change is in progress.');
    }
  });

  it('explains row actions when there is no linked subscription or its status is unknown', async () => {
    await render(of([{ ...MOCK_ASSETS[0], subscriptionId: undefined }]));
    expect(reasonOf(rowButton('activate'))).toContain('No linked subscription');
    fixture.componentInstance.assets.set(MOCK_ASSETS);
    fixture.componentInstance.subscriptionsById.set({});
    fixture.detectChanges();
    expect(reasonOf(rowButton('activate'))).toBe('Linked subscription status is unavailable.');
  });

  it('announces success in a status region that existed beforehand and stays empty on failure', async () => {
    await render();
    const region = el().querySelector('[data-testid="asset-lifecycle-status"]');
    expect(region?.getAttribute('role')).toBe('status');
    expect(region?.textContent?.trim()).toBe('');

    rowButton('activate').click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-lifecycle-status"]')).toBe(region);
    expect(region?.textContent).toContain('activated');

    suspend.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
    rowButton('suspend').click();
    fixture.detectChanges();
    expect(region?.textContent?.trim()).toBe('');
    expect(el().querySelector('[data-testid="asset-lifecycle-error"]')?.getAttribute('role')).toBe('alert');
  });

  it('keeps the loading status region mounted and clears it once loaded', async () => {
    const answer = new Subject<AssetDto[]>();
    await render(answer);
    const region = el().querySelector('[data-testid="asset-load-status"]');
    expect(region?.getAttribute('role')).toBe('status');
    expect(region?.textContent).toContain('Loading assets');
    answer.next(MOCK_ASSETS);
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-load-status"]')).toBe(region);
    expect(region?.textContent?.trim()).toBe('');
  });
});
