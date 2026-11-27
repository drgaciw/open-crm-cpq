import { describe, it, expect } from 'vitest';
import type { ProductDto, ProductCreateRequest, ProductUpdateRequest } from './product.model';

describe('Product model parity', () => {
  it('ProductDto includes effective date fields', () => {
    const dto: ProductDto = {
      id: 1, uuid: 'u', sku: 'SKU', name: 'N', productType: 'CUSTOM',
      category: 'SUBSCRIPTION', status: 'DRAFT', configurable: false, bundle: false,
      createdAt: '', updatedAt: '',
      effectiveFrom: '2026-01-01', effectiveTo: '2026-12-31',
    };
    expect(dto.effectiveFrom).toBe('2026-01-01');
    expect(dto.effectiveTo).toBe('2026-12-31');
  });

  it('ProductCreateRequest includes effective date fields', () => {
    const req: ProductCreateRequest = {
      sku: 'SKU', name: 'N', productType: 'CUSTOM', category: 'SUBSCRIPTION',
      effectiveFrom: '2026-01-01', effectiveTo: '2026-12-31',
    };
    expect(req.effectiveFrom).toBe('2026-01-01');
  });

  it('ProductUpdateRequest includes effective date fields', () => {
    const req: ProductUpdateRequest = {
      effectiveFrom: '2026-01-01', effectiveTo: '2026-12-31',
    };
    expect(req.effectiveFrom).toBe('2026-01-01');
  });
});
