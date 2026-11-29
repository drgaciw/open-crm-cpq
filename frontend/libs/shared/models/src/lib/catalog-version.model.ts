import type { BillingFrequency, CatalogProductType, ProductCategory, ProductStatus } from './product.model';

export interface CatalogVersionDto {
  versionId: string;
  versionNumber: number;
  tenantId: string;
  publishedAt: string;
  publishedBy: string;
  productCount: number;
}

export interface CatalogPinDto {
  versionId: string;
  versionNumber: number;
  publishedAt: string;
  productCount: number;
  resolvable: boolean;
}

export interface PublishedProductDto {
  catalogVersionId: string;
  productId: number;
  productUuid: string;
  sku: string;
  name: string;
  description?: string;
  productType: CatalogProductType;
  category: ProductCategory;
  status: ProductStatus;
  listPrice?: number;
  currency?: string;
  billingFrequency?: BillingFrequency;
  unitOfMeasure?: string;
  effectiveFrom?: string;
  effectiveTo?: string;
  configurable: boolean;
  bundle: boolean;
}
