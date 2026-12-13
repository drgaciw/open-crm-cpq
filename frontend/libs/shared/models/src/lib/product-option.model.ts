import type { Present } from './wire';
import {
  productOptionGroupDtoSelectionTypeValues,
  productOptionDtoAdjustmentTypeValues,
  type components as ProductWireComponents,
} from './generated/product-service';

type ProductWire = ProductWireComponents['schemas'];
/**
 * Product option group / option models.
 * Aligned to product-service (`com.opencrm.product.option.*`).
 */

/** Mirrors: com.opencrm.product.option.SelectionType */
export const SELECTION_TYPES = productOptionGroupDtoSelectionTypeValues;

export type SelectionType = (typeof SELECTION_TYPES)[number];

export const SELECTION_TYPE_LABELS: Record<SelectionType, string> = {
  SINGLE: 'Single',
  MULTIPLE: 'Multiple',
  REQUIRED_SINGLE: 'Required single',
};

export function isSelectionType(value: unknown): value is SelectionType {
  return (
    typeof value === 'string' &&
    (SELECTION_TYPES as readonly string[]).includes(value)
  );
}

/** Mirrors: com.opencrm.product.option.AdjustmentType */
export const ADJUSTMENT_TYPES = productOptionDtoAdjustmentTypeValues;

export type AdjustmentType = (typeof ADJUSTMENT_TYPES)[number];

export const ADJUSTMENT_TYPE_LABELS: Record<AdjustmentType, string> = {
  ABSOLUTE: 'Absolute',
  PERCENTAGE: 'Percentage',
};

export function isAdjustmentType(value: unknown): value is AdjustmentType {
  return (
    typeof value === 'string' &&
    (ADJUSTMENT_TYPES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.product.option.ProductOptionDto
 */
export type ProductOptionDto = Present<
  ProductWire['ProductOptionDto'],
  'id' | 'uuid' | 'productId' | 'name' | 'defaultOption' | 'sortOrder'
>;

/**
 * Mirrors: com.opencrm.product.option.ProductOptionGroupDto
 * Returned by GET /api/v1/product-options/groups/product/{productId}
 */
export type ProductOptionGroupDto = Omit<
  Present<
    ProductWire['ProductOptionGroupDto'],
    | 'id'
    | 'uuid'
    | 'productId'
    | 'name'
    | 'selectionType'
    | 'minSelections'
    | 'sortOrder'
  >,
  'options' | 'maxSelections'
> & {
  options?: ProductOptionDto[];
  maxSelections?: number | null;
};

/**
 * Mirrors: com.opencrm.product.option.OptionGroupCreateRequest
 * Sent to POST /api/v1/product-options/groups
 */
export type OptionGroupCreateRequest = ProductWire['OptionGroupCreateRequest'];

/**
 * Mirrors: com.opencrm.product.option.OptionCreateRequest
 * Sent to POST /api/v1/product-options/groups/{groupId}/options
 */
export type OptionCreateRequest = ProductWire['OptionCreateRequest'];
