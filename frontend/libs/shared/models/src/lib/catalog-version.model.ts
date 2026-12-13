import type { components } from './generated/catalog';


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

type PublishedProductResponse = components['schemas']['PublishedProductDto'];
export type PublishedProductDto = PublishedProductResponse & Required<Pick<PublishedProductResponse,
  | 'catalogVersionId' | 'productId' | 'productUuid' | 'sku' | 'name'
  | 'productType' | 'category' | 'status' | 'configurable' | 'bundle'
>>;
