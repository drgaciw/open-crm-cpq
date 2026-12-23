import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { Observable, Subject, of, throwError } from 'rxjs';
import { AssetDto, SubscriptionDto } from '@frontend/shared-models';
import { ContractDetailComponent } from './contract-detail.component';
import { ContractService } from '../contract.service';
import { MOCK_ASSETS, MOCK_CONTRACTS } from '../contracts.mock';

describe('ContractDetailComponent', () => {
  let fixture: ComponentFixture<ContractDetailComponent>;
  let get: ReturnType<typeof vi.fn>;
  let assets: ReturnType<typeof vi.fn>;
  let activate: ReturnType<typeof vi.fn>;
  let suspend: ReturnType<typeof vi.fn>;
  let cancel: ReturnType<typeof vi.fn>;
  let assetHistory: ReturnType<typeof vi.fn>;
  let assetSupersedeChain: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;

  async function render(
    contract: Observable<SubscriptionDto> = of(MOCK_CONTRACTS[0]),
    assetAnswer: Observable<AssetDto[]> = of(MOCK_ASSETS),
    dialogResult: Observable<boolean | undefined> = of(true),
  ) {
    get = vi.fn().mockReturnValue(contract);
    assets = vi.fn().mockReturnValue(assetAnswer);
    activate = vi.fn().mockReturnValue(of({ ...MOCK_CONTRACTS[0], status: 'ACTIVE' }));
    suspend = vi.fn().mockReturnValue(of({ ...MOCK_CONTRACTS[0], status: 'SUSPENDED' }));
    cancel = vi.fn().mockReturnValue(of({ ...MOCK_CONTRACTS[0], status: 'CANCELLED' }));
    assetHistory = vi.fn().mockReturnValue(of([]));
    assetSupersedeChain = vi
      .fn()
      .mockReturnValue(of({ assetId: 'a-31', direction: 'both', predecessors: [], successors: [] }));
    dialogOpen = vi.fn().mockReturnValue({ afterClosed: () => dialogResult });

    await TestBed.configureTestingModule({
      imports: [ContractDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: ContractService,
          useValue: { get, assets, activate, suspend, cancel, assetHistory, assetSupersedeChain },
        },
        { provide: MatDialog, useValue: { open: dialogOpen } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: '7' }) } } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(ContractDetailComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;
  const text = () => el().textContent?.replace(/\s+/g, ' ') ?? '';
  const field = (label: string) =>
    Array.from(el().querySelectorAll('dt'))
      .find((dt) => dt.textContent?.trim() === label)
      ?.nextElementSibling?.textContent?.replace(/\s+/g, ' ')
      .trim();

  it('loads the contract named in the route and its assets', async () => {
    await render();
    expect(get).toHaveBeenCalledWith(7);
    expect(assets).toHaveBeenCalledWith({ subscriptionId: 7 });
  });

  it('heads the page with the contract number and shows its terms by label', async () => {
    await render();
    expect(el().querySelector('h1')?.textContent).toContain('SUB-2026-0007');
    expect(field('Status')).toBe('Pending');
    expect(field('Customer')).toBe('ACME-001');
    expect(field('Plan')).toBe('Analytics Suite');
    expect(field('Source quote')).toBe('Q-20261115-0074');
    expect(field('Start date')).toBe('2026-12-01');
    expect(field('End date')).toBe('2027-11-30');
    expect(field('Renewal date')).toBe('2027-11-30');
    expect(field('MRR')).toContain('1,000');
    expect(field('ARR')).toContain('12,000');
    expect(field('ERP sync')).toBe('Pending');
  });

  it('shows "—" for terms the contract does not have', async () => {
    await render(of(MOCK_CONTRACTS[1]), of([]));
    expect(field('Source quote')).toBe('—');
    expect(field('ARR')).toBe('—');
  });

  it("lists the contract's assets", async () => {
    await render();
    const table = el().querySelector('table[aria-label="Assets on this contract"]');
    expect(table?.textContent).toContain('ANALYTICS-PRO');
    expect(table?.textContent).toContain('25');
    expect(table?.textContent).toContain('Active');
  });

  it('places the populated asset table in a named, keyboard-focusable scroll area', async () => {
    await render();
    const table = el().querySelector('table[aria-label="Assets on this contract"]');
    expect(table?.closest('[role="region"][aria-label="Contract asset columns"][tabindex="0"]')).toBeTruthy();
  });

  it('explains a refused asset read instead of showing an error or an empty list', async () => {
    await render(of(MOCK_CONTRACTS[0]), throwError(() => new HttpErrorResponse({ status: 403 })));
    expect(text()).toContain('Viewing assets requires the InstalledBase.Read role.');
    expect(el().querySelector('table[aria-label="Assets on this contract"]')).toBeNull();
  });

  it('says when the contract has no assets yet', async () => {
    await render(of(MOCK_CONTRACTS[0]), of([]));
    expect(text()).toContain('No assets yet. Assets are created when the contract is activated.');
  });

  it('shows a not-found message for an unknown contract', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 404 })), of([]));
    expect(el().querySelector('[role="alert"]')?.textContent).toContain('Contract not found');
  });

  it('goes back to the contract list', async () => {
    await render();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const back = Array.from(el().querySelectorAll('button')).find((b) =>
      b.textContent?.includes('Back to contracts'),
    ) as HTMLButtonElement;
    back.click();
    expect(navigate).toHaveBeenCalledWith(['/contracts']);
  });

  it('navigates to the contract amendments list using the CAM contractId UUID when linked', async () => {
    const camContractId = '22222222-2222-4222-8222-222222222222';
    await render(of({ ...MOCK_CONTRACTS[0], contractId: camContractId } as SubscriptionDto));
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const amendmentsBtn = el().querySelector('[data-testid="open-contract-amendments"]') as HTMLButtonElement;
    expect(amendmentsBtn).toBeTruthy();
    expect(amendmentsBtn.disabled).toBe(false);
    expect(el().querySelector('[data-testid="amendment-contract-id-missing"]')).toBeNull();
    amendmentsBtn.click();
    expect(navigate).toHaveBeenCalledWith(['/contracts', camContractId, 'amendments'], {
      queryParams: { subscriptionId: MOCK_CONTRACTS[0].id },
    });
  });

  it('disables Amendments and surfaces a notice when the subscription has no CAM contractId UUID', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const amendmentsBtn = el().querySelector('[data-testid="open-contract-amendments"]') as HTMLButtonElement;
    expect(amendmentsBtn).toBeTruthy();
    expect(amendmentsBtn.disabled).toBe(true);
    expect(el().querySelector('[data-testid="amendment-contract-id-missing"]')?.textContent).toContain(
      'CAM contract header UUID',
    );
    fixture.componentInstance.openAmendments();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('refuses to forward a non-UUID contractId (such as numeric subscription id) to amendment routes', async () => {
    await render(of({ ...MOCK_CONTRACTS[0], contractId: '7' } as SubscriptionDto));
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const amendmentsBtn = el().querySelector('[data-testid="open-contract-amendments"]') as HTMLButtonElement;
    expect(amendmentsBtn.disabled).toBe(true);
    expect(el().querySelector('[data-testid="amendment-contract-id-missing"]')).toBeTruthy();
    fixture.componentInstance.openAmendments();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('activates a PENDING contract after confirmation, updates status, and refreshes assets', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    const activateBtn = el().querySelector('[data-testid="contract-action-activate"]') as HTMLButtonElement;
    const suspendBtn = el().querySelector('[data-testid="contract-action-suspend"]') as HTMLButtonElement;
    expect(activateBtn.disabled).toBe(false);
    expect(suspendBtn.disabled).toBe(true);

    activateBtn.click();
    fixture.detectChanges();
    expect(dialogOpen).toHaveBeenCalledTimes(1);
    expect(activate).toHaveBeenCalledWith(7);
    expect(field('Status')).toBe('Active');
    expect(el().querySelector('[data-testid="lifecycle-feedback"]')?.textContent).toContain('activated');
    expect(assets).toHaveBeenCalledTimes(2);
  });

  it('suspends and terminates an ACTIVE contract after confirmation', async () => {
    await render(of({ ...MOCK_CONTRACTS[1], id: 7 }));
    const suspendBtn = el().querySelector('[data-testid="contract-action-suspend"]') as HTMLButtonElement;
    const cancelBtn = el().querySelector('[data-testid="contract-action-cancel"]') as HTMLButtonElement;
    expect(suspendBtn.disabled).toBe(false);
    expect(cancelBtn.disabled).toBe(false);

    suspendBtn.click();
    fixture.detectChanges();
    expect(suspend).toHaveBeenCalledWith(7);
    expect(field('Status')).toBe('Suspended');

    cancelBtn.click();
    fixture.detectChanges();
    expect(cancel).toHaveBeenCalledWith(7);
    expect(field('Status')).toBe('Cancelled');
  });

  it('does not call the API when the confirmation dialog is cancelled', async () => {
    await render(of(MOCK_CONTRACTS[0]), of(MOCK_ASSETS), of(false));
    const activateBtn = el().querySelector('[data-testid="contract-action-activate"]') as HTMLButtonElement;
    activateBtn.click();
    fixture.detectChanges();
    expect(dialogOpen).toHaveBeenCalledTimes(1);
    expect(activate).not.toHaveBeenCalled();
  });

  it('sets aria-busy and disables actions while a lifecycle mutation is in flight', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    const pending$ = new Subject<SubscriptionDto>();
    activate.mockReturnValue(pending$);

    const activateBtn = el().querySelector('[data-testid="contract-action-activate"]') as HTMLButtonElement;
    activateBtn.click();
    fixture.detectChanges();

    expect(el().querySelector('.header-actions')?.getAttribute('aria-busy')).toBe('true');
    expect(activateBtn.disabled).toBe(true);
    expect(activateBtn.textContent).toContain('Activating…');

    pending$.next({ ...MOCK_CONTRACTS[0], status: 'ACTIVE' });
    pending$.complete();
    fixture.detectChanges();
    expect(el().querySelector('.header-actions')?.getAttribute('aria-busy')).toBeNull();
  });

  it('displays clear alert banners on 403 permission denied and 409 state conflict', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    activate.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
    (el().querySelector('[data-testid="contract-action-activate"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="lifecycle-error"]')?.getAttribute('role')).toBe('alert');
    expect(el().querySelector('[data-testid="lifecycle-error"]')?.textContent).toContain('403');

    activate.mockReturnValue(
      throwError(
        () => new HttpErrorResponse({ status: 409, error: { message: 'Can only activate PENDING subscriptions' } }),
      ),
    );
    (el().querySelector('[data-testid="contract-action-activate"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="lifecycle-error"]')?.textContent).toContain('409');
    expect(el().querySelector('[data-testid="lifecycle-error"]')?.textContent).toContain(
      'Can only activate PENDING subscriptions',
    );
  });

  it('opens the read-only Asset History & Supersede-Chain drawer from the contract assets table', async () => {
    await render();
    const historyBtn = el().querySelector('[data-testid="open-asset-history"]') as HTMLButtonElement;
    expect(historyBtn.getAttribute('aria-label')).toContain('ANALYTICS-PRO');
    historyBtn.click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="asset-history-drawer"]')).toBeTruthy();
    expect(assetHistory).toHaveBeenCalledWith('a-31');
    expect(assetSupersedeChain).toHaveBeenCalledWith('a-31', 'both');
  });

  it('keeps retired/held actions (renew, edit, delete) strictly absent', async () => {
    await render();
    const buttons = Array.from(el().querySelectorAll('button')).map((b) => b.textContent?.trim() ?? '');
    expect(buttons.filter((b) => /renew|edit|delete/i.test(b))).toEqual([]);
  });

  const statuses = () => Array.from(el().querySelectorAll('[role="status"]')).map((n) => n.textContent ?? '');
  const retryButton = () =>
    Array.from(el().querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Retry') as HTMLButtonElement;

  it('announces that the contract is loading', async () => {
    await render(new Subject<SubscriptionDto>());
    expect(statuses().join()).toContain('Loading contract');
  });

  it('announces that the assets are loading', async () => {
    await render(of(MOCK_CONTRACTS[0]), new Subject<AssetDto[]>());
    expect(statuses().join()).toContain('Loading assets');
  });

  it('shows a non-404 contract load failure as an alert', async () => {
    await render(throwError(() => new HttpErrorResponse({ status: 500 })), of([]));
    expect(el().querySelector('[role="alert"]')?.textContent).toContain('The contract could not be loaded.');
  });

  it('alerts a failed asset read and retries only the assets, keeping focus in the section', async () => {
    await render(of(MOCK_CONTRACTS[0]), throwError(() => new HttpErrorResponse({ status: 503 })));
    expect(el().querySelector('[role="alert"]')?.textContent).toContain('Assets could not be loaded.');
    assets.mockReturnValue(of(MOCK_ASSETS));
    const retry = retryButton();
    retry.focus();
    retry.click();
    fixture.detectChanges();
    expect(assets).toHaveBeenCalledTimes(2);
    expect(get).toHaveBeenCalledTimes(1);
    expect(el().querySelector('table[aria-label="Assets on this contract"]')).toBeTruthy();
    expect(document.activeElement).toBe(el().querySelector('#assets-heading'));
  });

  it('offers no Retry when the asset read is refused', async () => {
    await render(of(MOCK_CONTRACTS[0]), throwError(() => new HttpErrorResponse({ status: 403 })));
    expect(retryButton()).toBeUndefined();
  });

  it('links the disabled Amendments button to its reason only while unavailable', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    const button = el().querySelector('[data-testid="open-contract-amendments"]') as HTMLButtonElement;
    const id = button.getAttribute('aria-describedby') ?? 'missing';
    expect(el().querySelector('#' + id)?.textContent).toContain('CAM contract header UUID');
    fixture.componentInstance.contract.set({
      ...MOCK_CONTRACTS[0],
      contractId: '22222222-2222-4222-8222-222222222222',
    } as SubscriptionDto);
    fixture.detectChanges();
    expect(button.getAttribute('aria-describedby')).toBeNull();
  });

  it.each([
    ['success', () => of({ ...MOCK_CONTRACTS[0], status: 'ACTIVE' } as SubscriptionDto)],
    ['failure', () => throwError(() => new HttpErrorResponse({ status: 403 }))],
  ])('keeps focus on the contract actions after a lifecycle %s', async (_name, answer) => {
    await render(of(MOCK_CONTRACTS[0]));
    activate.mockReturnValue(answer());
    const button = el().querySelector('[data-testid="contract-action-activate"]') as HTMLButtonElement;
    button.focus();
    button.click();
    fixture.detectChanges();
    expect(document.activeElement).toBe(el().querySelector('.header-actions'));
  });

  const actionButton = (action: string) =>
    el().querySelector(`[data-testid="contract-action-${action}"]`) as HTMLButtonElement;
  const reasonOf = (button: HTMLButtonElement) => {
    const id = button.getAttribute('aria-describedby');
    return id ? (el().querySelector('#' + id)?.textContent?.trim() ?? null) : null;
  };

  it('describes each disabled lifecycle action with the rule that disables it', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    expect(reasonOf(actionButton('suspend'))).toBe('Only ACTIVE subscriptions can be suspended.');
    expect(actionButton('activate').getAttribute('aria-describedby')).toBeNull();
    expect(actionButton('cancel').getAttribute('aria-describedby')).toBeNull();

    fixture.componentInstance.contract.set({ ...MOCK_CONTRACTS[0], status: 'CANCELLED' });
    fixture.detectChanges();
    expect(reasonOf(actionButton('activate'))).toBe('Only PENDING subscriptions can be activated.');
    expect(reasonOf(actionButton('cancel'))).toBe(
      'Only PENDING, ACTIVE or SUSPENDED subscriptions can be terminated.',
    );

    fixture.componentInstance.pendingAction.set('activate');
    fixture.detectChanges();
    for (const action of ['activate', 'suspend', 'cancel']) {
      expect(reasonOf(actionButton(action))).toBe('A subscription change is in progress.');
    }
  });

  it('announces success in a status region that existed beforehand and stays empty on failure', async () => {
    await render(of(MOCK_CONTRACTS[0]));
    const region = el().querySelector('[data-testid="lifecycle-status"]');
    expect(region?.getAttribute('role')).toBe('status');
    expect(region?.textContent?.trim()).toBe('');

    actionButton('activate').click();
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="lifecycle-status"]')).toBe(region);
    expect(region?.textContent).toContain('Subscription activated.');

    suspend.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
    actionButton('suspend').click();
    fixture.detectChanges();
    expect(region?.textContent?.trim()).toBe('');
    expect(el().querySelector('[data-testid="lifecycle-error"]')?.getAttribute('role')).toBe('alert');
  });

  it('keeps the loading status regions mounted and clears them once loaded', async () => {
    const contract = new Subject<SubscriptionDto>();
    const rows = new Subject<AssetDto[]>();
    await render(contract, rows);
    const page = el().querySelector('[data-testid="contract-load-status"]');
    expect(page?.getAttribute('role')).toBe('status');
    expect(page?.textContent).toContain('Loading contract');
    contract.next(MOCK_CONTRACTS[0]);
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="contract-load-status"]')).toBe(page);
    expect(page?.textContent?.trim()).toBe('');
    const assetRegion = el().querySelector('[data-testid="assets-status"]');
    expect(assetRegion?.textContent).toContain('Loading assets');
    rows.next(MOCK_ASSETS);
    fixture.detectChanges();
    expect(el().querySelector('[data-testid="assets-status"]')).toBe(assetRegion);
    expect(assetRegion?.textContent?.trim()).toBe('');
  });

  it.each([['succeeds'], ['fails']])(
    'offers Retry after a contract load error and keeps focus when the retry %s',
    async (outcome) => {
      await render(throwError(() => new HttpErrorResponse({ status: 500 })));
      const answer = new Subject<SubscriptionDto>();
      get.mockReturnValue(answer);
      const retry = Array.from(el().querySelectorAll('button')).find(
        (b) => b.textContent?.trim() === 'Retry',
      ) as HTMLButtonElement;
      expect(retry).toBeTruthy();
      retry.focus();
      retry.click();
      fixture.detectChanges();
      const content = el().querySelector('[role="group"][aria-label="Contract"]');
      expect(content).toBeTruthy();
      expect(document.activeElement).toBe(content);
      expect(el().querySelector('[role="alert"]')).toBeNull();
      expect(get).toHaveBeenCalledTimes(2);
      expect(assets).toHaveBeenCalledTimes(2);

      if (outcome === 'succeeds') {
        answer.next(MOCK_CONTRACTS[0]);
        fixture.detectChanges();
        expect(el().querySelector('h1')?.textContent).toContain('SUB-2026-0007');
      } else {
        answer.error(new HttpErrorResponse({ status: 500 }));
        fixture.detectChanges();
        expect(el().querySelector('[role="alert"]')?.textContent).toContain('could not be loaded');
      }
      expect(document.activeElement).toBe(content);
    },
  );
});
