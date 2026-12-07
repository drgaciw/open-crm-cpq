import type { ParamMap } from '@angular/router';

/** Validated entry origin for `/quotes/wizard` (DRG-706). */
export type WizardEntrySource = 'lead' | 'opportunity' | 'quote';

export interface WizardEntryContext {
  readonly valid: boolean;
  readonly hasParams: boolean;
  readonly source: WizardEntrySource | null;
  readonly leadId: number | null;
  readonly dealId: number | null;
  readonly dealUuid: string | null;
  readonly organizationId: number | null;
  readonly customerName: string | null;
  readonly reason: string | null;
}

const POSITIVE_INT = /^[1-9]\d*$/;
const VALID_SOURCES: ReadonlySet<string> = new Set<WizardEntrySource>(['lead', 'opportunity', 'quote']);

/** Parses a strictly positive integer route/query identifier; returns null for missing, <= 0, or malformed values. */
export function parseQuoteIdParam(raw: string | null | undefined): number | null {
  if (typeof raw !== 'string') {
    return null;
  }
  const trimmed = raw.trim();
  if (!POSITIVE_INT.test(trimmed)) {
    return null;
  }
  const parsed = Number(trimmed);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : null;
}

function readParam(
  params: ParamMap | Record<string, string | null | undefined>,
  key: string,
): string | null {
  if ('get' in params && typeof params.get === 'function') {
    return (params as ParamMap).get(key);
  }
  const raw = (params as Record<string, string | null | undefined>)[key];
  return typeof raw === 'string' ? raw : null;
}

function nonEmpty(raw: string | null): string | null {
  if (raw === null) {
    return null;
  }
  const trimmed = raw.trim();
  return trimmed.length > 0 ? trimmed : null;
}

function invalid(reason: string, partial: Partial<WizardEntryContext> = {}): WizardEntryContext {
  return {
    valid: false,
    hasParams: true,
    source: null,
    leadId: null,
    dealId: null,
    dealUuid: null,
    organizationId: null,
    customerName: null,
    reason,
    ...partial,
  };
}

/**
 * Validates query parameters supplied to `/quotes/wizard` (fail-closed).
 * Missing parameters yield an empty S1 context (`hasParams: false, valid: false`).
 * Incomplete or malformed parameters yield `INVALID_CONTEXT` (`hasParams: true, valid: false, reason`).
 */
export function parseEntryContext(
  params: ParamMap | Record<string, string | null | undefined>,
): WizardEntryContext {
  const rawSource = nonEmpty(readParam(params, 'source'));
  const rawLeadId = nonEmpty(readParam(params, 'leadId'));
  const rawDealId = nonEmpty(readParam(params, 'dealId'));
  const dealUuid = nonEmpty(readParam(params, 'dealUuid'));
  const rawOrgId = nonEmpty(readParam(params, 'organizationId'));
  const customerName = nonEmpty(readParam(params, 'customerName'));

  const hasParams =
    rawSource !== null ||
    rawLeadId !== null ||
    rawDealId !== null ||
    dealUuid !== null ||
    rawOrgId !== null ||
    customerName !== null;

  if (!hasParams) {
    return {
      valid: false,
      hasParams: false,
      source: null,
      leadId: null,
      dealId: null,
      dealUuid: null,
      organizationId: null,
      customerName: null,
      reason: null,
    };
  }

  if (rawSource === null || !VALID_SOURCES.has(rawSource)) {
    return invalid('Wizard entry requires a valid source (lead, opportunity, or quote).');
  }

  const organizationId = rawOrgId === null ? null : parseQuoteIdParam(rawOrgId);
  if (rawOrgId !== null && organizationId === null) {
    return invalid('Organization reference must be a positive numeric ID.');
  }

  const source = rawSource as WizardEntrySource;

  if (source === 'lead') {
    const leadId = parseQuoteIdParam(rawLeadId);
    if (leadId === null) {
      return invalid('Lead entry requires a valid numeric leadId.', { source });
    }
    return {
      valid: true,
      hasParams: true,
      source,
      leadId,
      dealId: null,
      dealUuid: null,
      organizationId,
      customerName,
      reason: null,
    };
  }

  if (source === 'opportunity') {
    const dealId = parseQuoteIdParam(rawDealId);
    if (dealId === null) {
      return invalid('Opportunity entry requires a valid numeric dealId.', { source });
    }
    return {
      valid: true,
      hasParams: true,
      source,
      leadId: null,
      dealId,
      dealUuid,
      organizationId,
      customerName,
      reason: null,
    };
  }

  // source === 'quote'
  if (rawLeadId !== null || rawDealId !== null) {
    return invalid('Quote entry cannot mix leadId or dealId parameters.', { source });
  }
  return {
    valid: true,
    hasParams: true,
    source,
    leadId: null,
    dealId: null,
    dealUuid: null,
    organizationId,
    customerName,
    reason: null,
  };
}
