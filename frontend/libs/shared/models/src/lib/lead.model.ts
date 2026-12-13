import type { Present } from './wire';
import { type components as CrmWireComponents } from './generated/crm-service';
import { JevSuggestion } from './jev-suggestion.model';

type CrmWire = CrmWireComponents['schemas'];

/**
 * Mirrors: com.opencrm.crm.lead.LeadStatus
 */
export type LeadStatus = NonNullable<CrmWire['LeadDto']['status']>;

/**
 * Mirrors: com.opencrm.crm.lead.LeadPriority
 */
export type LeadPriority = NonNullable<CrmWire['LeadDto']['priority']>;

/** Display labels for lead priority (the enum value is the API contract; users read these). */
export const LEAD_PRIORITY_LABELS: Record<LeadPriority, string> = {
  LOW: 'Low',
  MEDIUM: 'Medium',
  HIGH: 'High',
  URGENT: 'Urgent',
};

/**
 * Mirrors: com.opencrm.crm.lead.LeadDto
 * Returned by GET /api/v1/leads, GET /api/v1/leads/:id
 *
 * NOTE: Backend returns flat contactId/contactName and organizationId/organizationName,
 * NOT nested ContactDto/OrganizationDto objects.
 */
export type LeadDto = Omit<
  Present<
    CrmWire['LeadDto'],
    'id' | 'uuid' | 'title' | 'status' | 'createdAt' | 'updatedAt'
  >,
  'scoreSuggestion'
> & {
  scoreSuggestion?: JevSuggestion;
};

/**
 * Mirrors: com.opencrm.crm.lead.LeadCreateRequest
 * Sent to POST /api/v1/leads
 */
export type LeadCreateRequest = CrmWire['LeadCreateRequest'];

/**
 * Mirrors: com.opencrm.crm.lead.LeadUpdateRequest
 * Sent to PUT /api/v1/leads/:id
 */
export type LeadUpdateRequest = CrmWire['LeadUpdateRequest'];

/**
 * Mirrors: com.opencrm.crm.lead.LeadLoseRequest
 * Sent to POST /api/v1/leads/:id/lose
 */
export type LeadLoseRequest = CrmWire['LeadLoseRequest'];
