import { Routes } from '@angular/router';
import { ContractListComponent } from './contract-list/contract-list.component';
import { ContractDetailComponent } from './contract-detail/contract-detail.component';
import { AssetListComponent } from './asset-list/asset-list.component';
import { AmendmentListComponent } from './amendments/amendment-list/amendment-list.component';
import { StartAmendmentComponent } from './amendments/start-amendment/start-amendment.component';
import { AmendmentDetailComponent } from './amendments/amendment-detail/amendment-detail.component';

/** `/contracts` (DRG-761 read-only contracts + DRG-537 amend-first amendment workflow). */
export const CONTRACTS_ROUTES: Routes = [
  { path: '', component: ContractListComponent },
  { path: ':id', component: ContractDetailComponent },
  { path: ':id/amendments', component: AmendmentListComponent },
  { path: ':id/amendments/new', component: StartAmendmentComponent },
  { path: ':id/amendments/:amendmentId', component: AmendmentDetailComponent },
];

/** `/assets` (read-only; needs InstalledBase.Read). */
export const ASSETS_ROUTES: Routes = [{ path: '', component: AssetListComponent }];
