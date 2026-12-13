import type { Present } from './wire';
import { type components as CrmWireComponents } from './generated/crm-service';

type CrmWire = CrmWireComponents['schemas'];
/**
 * Mirrors: com.opencrm.crm.organization.OrganizationType
 */
export type OrganizationType = NonNullable<CrmWire['OrganizationDto']['type']>;

/**
 * Mirrors: com.opencrm.crm.organization.OrganizationDto
 * Returned by GET /api/v1/organizations, GET /api/v1/organizations/:id
 */
export type OrganizationDto = Present<
  CrmWire['OrganizationDto'],
  'id' | 'uuid' | 'name' | 'createdAt' | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.crm.organization.OrganizationCreateRequest
 * Sent to POST /api/v1/organizations
 */
export type OrganizationCreateRequest = CrmWire['OrganizationCreateRequest'];

/**
 * Mirrors: com.opencrm.crm.organization.OrganizationUpdateRequest
 * Sent to PUT /api/v1/organizations/:id
 */
export type OrganizationUpdateRequest = CrmWire['OrganizationUpdateRequest'];
