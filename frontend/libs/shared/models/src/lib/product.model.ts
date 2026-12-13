import { catalogProductTypeValues, type components } from './generated/catalog';
import { CRM_STATUS_TONES } from './status-tokens';

/**
 * Catalog product domain models.
 * Aligned to product-service (`com.opencrm.product.catalog.*`).
 *
 * NOTE: Catalog ProductType values differ from pricing-service ProductType.
 * Use {@link CatalogProductType} here; use {@link PricingProductType} from
 * `pricing.model.ts` for pricing DTOs. Do not merge the two enums.
 */

/** Mirrors: com.opencrm.product.catalog.ProductType */
export const CATALOG_PRODUCT_TYPES = catalogProductTypeValues;
export type CatalogProductType = components['schemas']['CatalogProductType'];

export const CATALOG_PRODUCT_TYPE_LABELS: Record<CatalogProductType, string> = {
  SAAS_SEAT_NAMED: 'SaaS Named Seat',
  SAAS_SEAT_CONCURRENT: 'SaaS Concurrent Seat',
  SAAS_USAGE_METERED: 'SaaS Usage Metered',
  SAAS_FLAT_RATE: 'SaaS Flat Rate',
  ONPREM_PERPETUAL: 'On-Prem Perpetual',
  ONPREM_CORE: 'On-Prem Core',
  ONPREM_SUBSCRIPTION: 'On-Prem Subscription',
  ONPREM_SUPPORT: 'On-Prem Support',
  HYBRID_PORTABLE: 'Hybrid Portable',
  HYBRID_MIGRATION_RAMP: 'Hybrid Migration Ramp',
  SUPPORT_BASIC: 'Support Basic',
  SUPPORT_PREMIUM: 'Support Premium',
  SUPPORT_ENTERPRISE: 'Support Enterprise',
  PROFESSIONAL_SERVICES: 'Professional Services',
  TRAINING: 'Training',
  ADD_ON_API: 'Add-on API',
  ADD_ON_STORAGE: 'Add-on Storage',
  ADD_ON_ANALYTICS: 'Add-on Analytics',
  ADD_ON_SECURITY: 'Add-on Security',
  ADD_ON_INTEGRATION: 'Add-on Integration',
  HARDWARE: 'Hardware',
  CUSTOM: 'Custom',
};

export function isCatalogProductType(value: unknown): value is CatalogProductType {
  return typeof value === 'string' && (CATALOG_PRODUCT_TYPES as readonly string[]).includes(value);
}

/**
 * Mirrors: com.opencrm.product.catalog.ProductCategory
 * Values currently match pricing-service ProductCategory; kept on catalog model
 * as the catalog DTO source of truth.
 */
export type ProductCategory = ProductCreateRequest['category'];

export const PRODUCT_CATEGORY_LABELS: Record<ProductCategory, string> = {
  SUBSCRIPTION: 'Subscription',
  LICENSE: 'License',
  SUPPORT: 'Support',
  SERVICES: 'Services',
  ADD_ON: 'Add-on',
};

/**
 * Mirrors: product-service ConfigRuleType. The type itself lives in the catalog lib
 * (CONFIG_RULE_TYPES), which has a test that keeps these keys in step.
 */
export const CONFIG_RULE_TYPE_LABELS: Record<
  'REQUIRES' | 'EXCLUDES' | 'RECOMMENDS' | 'DEFAULT' | 'VALIDATES',
  string
> = {
  REQUIRES: 'Requires',
  EXCLUDES: 'Excludes',
  RECOMMENDS: 'Recommends',
  DEFAULT: 'Default',
  VALIDATES: 'Validates',
};

/** Mirrors: com.opencrm.product.catalog.ProductStatus */
export type ProductStatus = ProductDto['status'];

export const PRODUCT_STATUS_LABELS: Record<ProductStatus, string> = {
  DRAFT: 'Draft',
  ACTIVE: 'Active',
  DEPRECATED: 'Deprecated',
  RETIRED: 'Retired',
};

export const PRODUCT_STATUS_COLORS: Record<ProductStatus, string> = {
  DRAFT: CRM_STATUS_TONES.muted.ink,
  ACTIVE: CRM_STATUS_TONES.success.ink,
  DEPRECATED: CRM_STATUS_TONES.warning.ink,
  RETIRED: CRM_STATUS_TONES.muted.ink,
};

/** Mirrors: com.opencrm.product.catalog.BillingFrequency */
export type BillingFrequency = NonNullable<ProductDto['billingFrequency']>;

export const BILLING_FREQUENCY_LABELS: Record<BillingFrequency, string> = {
  MONTHLY: 'Monthly',
  QUARTERLY: 'Quarterly',
  ANNUAL: 'Annual',
  ONE_TIME: 'One-time',
};

/**
 * Mirrors: com.opencrm.product.catalog.ProductDto
 * Returned by GET /api/v1/products, GET /api/v1/products/:id
 */
type ProductResponse = components['schemas']['ProductDto'];
// Swagger infers validation constraints on requests but does not infer persisted response fields.
export type ProductDto = ProductResponse & Required<Pick<ProductResponse,
  | 'id' | 'uuid' | 'sku' | 'name' | 'productType' | 'category' | 'status'
  | 'configurable' | 'bundle' | 'createdAt' | 'updatedAt'
>>;

export type ProductCreateRequest = components['schemas']['ProductCreateRequest'];
export type ProductUpdateRequest = components['schemas']['ProductUpdateRequest'];
