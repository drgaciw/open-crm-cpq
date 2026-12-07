import { Routes } from '@angular/router';
import { QuotesListComponent } from './quotes-list/quotes-list.component';
import { QuotesCreateComponent } from './quotes-create/quotes-create.component';
import { QuotesDetailComponent } from './quotes-detail/quotes-detail.component';
import { QuoteWizardShellComponent } from './quote-wizard/quote-wizard-shell.component';
import { provideQuotesListWebMcpTools } from './quotes-list/quotes-list-webmcp';

export const QUOTES_ROUTES: Routes = [
  {
    path: '',
    component: QuotesListComponent,
    providers: [provideQuotesListWebMcpTools()],
  },
  { path: 'new', component: QuotesCreateComponent },
  { path: 'wizard', component: QuoteWizardShellComponent },
  { path: ':id/wizard', component: QuoteWizardShellComponent },
  { path: ':id', component: QuotesDetailComponent },
];
