import { Route } from '@angular/router';
import { ShellComponent } from './layout/shell.component';

export const appRoutes: Route[] = [
  {
    path: '',
    component: ShellComponent,
    children: [
      { path: '', redirectTo: 'dashboard', pathMatch: 'full' },
      {
        path: 'dashboard',
        loadChildren: () =>
          import('@frontend/crm-dashboard').then((m) => m.DASHBOARD_ROUTES),
      },
      {
        path: 'organizations',
        loadChildren: () =>
          import('@frontend/crm-organizations').then((m) => m.ORGANIZATION_ROUTES),
      },
      {
        path: 'contacts',
        loadChildren: () =>
          import('@frontend/crm-contacts').then((m) => m.CONTACT_ROUTES),
      },
      {
        path: 'leads',
        loadChildren: () =>
          import('@frontend/crm-leads').then((m) => m.LEAD_ROUTES),
      },
      {
        path: 'deals',
        loadChildren: () =>
          import('@frontend/crm-deals').then((m) => m.DEAL_ROUTES),
      },
      {
        path: 'crm-wizard',
        loadComponent: () =>
          import('./crm-wizard/crm-lifecycle-wizard.component').then(
            (m) => m.CrmLifecycleWizardComponent,
          ),
      },
      {
        path: 'catalog',
        loadChildren: () =>
          import('@frontend/cpq-catalog').then((m) => m.CATALOG_ROUTES),
      },
      {
        path: 'quotes',
        loadChildren: () =>
          import('@frontend/cpq-quotes').then((m) => m.QUOTES_ROUTES),
      },
      {
        path: 'cpq-wizard',
        loadComponent: () =>
          import('@frontend/cpq-quotes').then((m) => m.QuoteWizardShellComponent),
      },
      { path: 'quote-wizard', redirectTo: 'quotes/wizard', pathMatch: 'full' },
      {
        path: 'approvals',
        loadChildren: () =>
          import('@frontend/cpq-approvals').then((m) => m.APPROVALS_ROUTES),
      },
      {
        path: 'contracts',
        loadChildren: () =>
          import('@frontend/cpq-contracts').then((m) => m.CONTRACTS_ROUTES),
      },
      {
        path: 'assets',
        loadChildren: () =>
          import('@frontend/cpq-contracts').then((m) => m.ASSETS_ROUTES),
      },
      {
        path: 'price-books',
        loadChildren: () =>
          import('@frontend/cpq-price-books').then((m) => m.PRICE_BOOKS_ROUTES),
      },
      {
        path: 'pricing-customers',
        loadChildren: () =>
          import('@frontend/cpq-pricing-customers').then(
            (m) => m.PRICING_CUSTOMERS_ROUTES,
          ),
      },
      {
        path: 'rule-sets',
        loadChildren: () =>
          import('@frontend/cpq-rule-sets').then((m) => m.RULE_SETS_ROUTES),
      },
      {
        path: 'product-bundles',
        loadChildren: () =>
          import('@frontend/cpq-product-bundles').then(
            (m) => m.PRODUCT_BUNDLES_ROUTES,
          ),
      },
      {
        path: 'pricing/simulator',
        loadChildren: () =>
          import('@frontend/cpq-pricing-simulator').then(
            (m) => m.SIMULATOR_ROUTES,
          ),
      },
      {
        path: 'sagas',
        loadComponent: () =>
          import('./sagas/saga-observability.component').then(
            (m) => m.SagaObservabilityComponent,
          ),
      },
      {
        path: '**',
        loadComponent: () =>
          import('./not-found/not-found.component').then(
            (m) => m.NotFoundComponent,
          ),
      },
    ],
  },
];
