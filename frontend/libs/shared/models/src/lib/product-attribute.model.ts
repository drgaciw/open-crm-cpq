import type { Present } from './wire';
import {
  productAttributeDtoDataTypeValues,
  type components as ProductWireComponents,
} from './generated/product-service';

type ProductWire = ProductWireComponents['schemas'];
/**
 * Product attribute definition / value models.
 * Aligned to product-service (`com.opencrm.product.attribute.*`).
 */

/** Mirrors: com.opencrm.product.attribute.AttributeDataType */
export const ATTRIBUTE_DATA_TYPES = productAttributeDtoDataTypeValues;

export type AttributeDataType = (typeof ATTRIBUTE_DATA_TYPES)[number];

export const ATTRIBUTE_DATA_TYPE_LABELS: Record<AttributeDataType, string> = {
  STRING: 'String',
  NUMBER: 'Number',
  BOOLEAN: 'Boolean',
  DATE: 'Date',
  ENUM: 'Enum',
  MONEY: 'Money',
};

export function isAttributeDataType(
  value: unknown,
): value is AttributeDataType {
  return (
    typeof value === 'string' &&
    (ATTRIBUTE_DATA_TYPES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.product.attribute.ProductAttributeDto
 * Returned by GET /api/v1/product-attributes (paged)
 */
export type ProductAttributeDto = Present<
  ProductWire['ProductAttributeDto'],
  'id' | 'uuid' | 'name' | 'dataType' | 'required' | 'sortOrder'
>;

/**
 * Mirrors: com.opencrm.product.attribute.AttributeValueDto
 * Returned by GET /api/v1/product-attributes/products/{productId}/values
 */
export type AttributeValueDto = Present<
  ProductWire['AttributeValueDto'],
  'id' | 'uuid' | 'productId' | 'attributeId'
>;

/**
 * Mirrors: com.opencrm.product.attribute.AttributeValueSetRequest
 * Sent to POST /api/v1/product-attributes/products/{productId}/values
 */
export type AttributeValueSetRequest = ProductWire['AttributeValueSetRequest'];
