import { ASSETS_ROUTES, CONTRACTS_ROUTES } from './contracts.routes';
import { ContractListComponent } from './contract-list/contract-list.component';
import { ContractDetailComponent } from './contract-detail/contract-detail.component';
import { AssetListComponent } from './asset-list/asset-list.component';
import { AmendmentListComponent } from './amendments/amendment-list/amendment-list.component';
import { StartAmendmentComponent } from './amendments/start-amendment/start-amendment.component';
import { AmendmentDetailComponent } from './amendments/amendment-detail/amendment-detail.component';

describe('contracts routes', () => {
  it('maps contract list, detail, amend-first amendment routes (:new before :amendmentId), and asset list', () => {
    expect(CONTRACTS_ROUTES.map((r) => [r.path, r.component])).toEqual([
      ['', ContractListComponent],
      [':id', ContractDetailComponent],
      [':id/amendments', AmendmentListComponent],
      [':id/amendments/new', StartAmendmentComponent],
      [':id/amendments/:amendmentId', AmendmentDetailComponent],
    ]);
    const newIdx = CONTRACTS_ROUTES.findIndex((r) => r.path === ':id/amendments/new');
    const detailIdx = CONTRACTS_ROUTES.findIndex((r) => r.path === ':id/amendments/:amendmentId');
    expect(newIdx).toBeGreaterThan(-1);
    expect(newIdx).toBeLessThan(detailIdx);
    expect(ASSETS_ROUTES.map((r) => [r.path, r.component])).toEqual([['', AssetListComponent]]);
  });
});
