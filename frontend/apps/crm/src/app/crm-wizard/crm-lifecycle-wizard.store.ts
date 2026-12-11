import { Injectable, computed, signal } from '@angular/core';
import {
  CrmWizardContext,
  CrmWizardDerivedState,
  deriveCrmLifecycleState,
} from './crm-lifecycle-wizard.model';

/**
 * Signal-backed store for the guided CRM Lifecycle Wizard (`DRG-684` / `[UI-CRM-01]`).
 * Strictly Angular signals (zero NgRx); supports URL query-param resume.
 */
@Injectable({ providedIn: 'root' })
export class CrmLifecycleWizardStore {
  private readonly _context = signal<CrmWizardContext>({});

  readonly context = this._context.asReadonly();
  readonly state = computed<CrmWizardDerivedState>(() =>
    deriveCrmLifecycleState(this._context()),
  );

  patchContext(patch: Partial<CrmWizardContext>): void {
    this._context.update((current) => ({ ...current, ...patch }));
  }

  reset(): void {
    this._context.set({});
  }

  loadFromQueryParams(
    params: Record<string, string | null | undefined>,
  ): void {
    const next: CrmWizardContext = {};
    if (params['organizationId']) {
      next.organizationId = params['organizationId'];
    }
    if (params['organizationName']) {
      next.organizationName = params['organizationName'];
    }
    if (params['contactId']) {
      next.contactId = params['contactId'];
    }
    if (params['contactEmail']) {
      next.contactEmail = params['contactEmail'];
    }
    if (params['leadId']) {
      next.leadId = params['leadId'];
    }
    if (params['leadStatus']) {
      next.leadStatus = params['leadStatus'];
    }
    if (params['dealId']) {
      next.dealId = params['dealId'];
    }
    if (params['dealStage']) {
      next.dealStage = params['dealStage'];
    }
    if (params['consentVerified'] === 'true') {
      next.consentVerified = true;
    } else if (params['consentVerified'] === 'false') {
      next.consentVerified = false;
    }
    if (params['suppressed'] === 'true') {
      next.suppressed = true;
    } else if (params['suppressed'] === 'false') {
      next.suppressed = false;
    }
    this._context.set(next);
  }
}
