import { Routes } from '@angular/router';
import { CatalogListComponent } from './catalog-list/catalog-list.component';
import { CatalogDetailComponent } from './catalog-detail/catalog-detail.component';
import { CatalogVersionsComponent } from './catalog-versions/catalog-versions.component';

export const CATALOG_ROUTES: Routes = [
  { path: '', component: CatalogListComponent },
  { path: 'versions', component: CatalogVersionsComponent },
  { path: ':id', component: CatalogDetailComponent },
];
