import type { Present } from './wire';
import { type components as CrmWireComponents } from './generated/crm-service';

type CrmWire = CrmWireComponents['schemas'];
/**
 * Mirrors: com.opencrm.crm.contact.ContactStatus
 */
export type ContactStatus = NonNullable<CrmWire['ContactDto']['status']>;

/**
 * Mirrors: com.opencrm.crm.contact.ContactDto
 * Returned by GET /api/v1/contacts, GET /api/v1/contacts/:id
 *
 * NOTE: Backend returns flat organizationId + organizationName,
 * NOT a nested OrganizationDto object.
 */
export type ContactDto = Present<
  CrmWire['ContactDto'],
  'id' | 'uuid' | 'firstName' | 'lastName' | 'createdAt' | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.crm.contact.ContactCreateRequest
 * Sent to POST /api/v1/contacts
 */
export type ContactCreateRequest = CrmWire['ContactCreateRequest'];

/**
 * Mirrors: com.opencrm.crm.contact.ContactUpdateRequest
 * Sent to PUT /api/v1/contacts/:id
 */
export type ContactUpdateRequest = CrmWire['ContactUpdateRequest'];
