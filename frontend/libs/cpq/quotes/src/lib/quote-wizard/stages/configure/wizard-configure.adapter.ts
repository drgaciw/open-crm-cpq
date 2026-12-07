import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, concat, finalize, tap, toArray } from 'rxjs';
import { ProductService } from '@frontend/cpq-catalog';
import {
  ProductBundleDto,
  ProductBundleService,
} from '@frontend/cpq-product-bundles';
import type {
  LineItemCreateRequest,
  ProductDto,
  QuoteLineItemDto,
} from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';

/** True when an error represents an HTTP 409 version/stale conflict. */
export function isHttpConflictError(err: unknown): boolean {
  if (err instanceof HttpErrorResponse) {
    return err.status === 409;
  }
  if (typeof err === 'object' && err !== null && 'status' in err) {
    return (err as { status?: unknown }).status === 409;
  }
  return false;
}

/** H1-shaped banner text: `message [CODE]` when errorCode is present. */
export function formatConfigureHttpError(
  err: unknown,
  fallback = 'Unable to complete configuration action',
): string {
  const e = err as {
    status?: number;
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.error?.errorCode || e?.errorCode;
  const rawMessage = e?.error?.message || e?.message;
  if (code) {
    return `${rawMessage || fallback} [${code}]`;
  }
  if (e?.status === 503 || e?.status === 0) {
    return rawMessage || 'Service is temporarily unavailable. Please try again or open the owning workspace.';
  }
  return rawMessage || fallback;
}

/** Builds a server-validated LineItemCreateRequest from a catalog ProductDto (zero client-side line IDs). */
export function buildProductLineRequest(
  product: ProductDto,
  quantity = 1,
): LineItemCreateRequest {
  const normalizedQty = Number.isFinite(quantity) && quantity >= 1 ? Math.floor(quantity) : 1;
  return {
    productExternalId: product.sku,
    productName: product.name,
    productType: product.productType,
    quantity: normalizedQty,
    unitOfMeasure: product.unitOfMeasure,
    listPrice: product.listPrice ?? 0,
    billingFrequency: product.billingFrequency,
  };
}

/**
 * Builds server-validated LineItemCreateRequests for a ProductBundleDto.
 * Uses server bundle items when present (resolving catalog metadata by productId when available)
 * and falls back to the bundle header product when items are not expanded.
 * Zero client-generated line IDs and zero client-side rule validation.
 */
export function buildBundleLineRequests(
  bundle: ProductBundleDto,
  catalogProducts: readonly ProductDto[],
  quantityMultiplier = 1,
): LineItemCreateRequest[] {
  const mult = Number.isFinite(quantityMultiplier) && quantityMultiplier >= 1
    ? Math.floor(quantityMultiplier)
    : 1;
  const byId = new Map<number, ProductDto>(catalogProducts.map((p) => [p.id, p]));
  const items = bundle.items ?? [];

  if (items.length > 0) {
    const ordered = [...items].sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0));
    return ordered.map((item) => {
      const matched = byId.get(item.productId);
      const itemQty = Number.isFinite(item.quantity) && item.quantity >= 1 ? Math.floor(item.quantity) : 1;
      return {
        productExternalId: matched?.sku ?? `PRODUCT-${item.productId}`,
        productName: matched?.name ?? `${bundle.name} (#${item.productId})`,
        productType: matched?.productType,
        quantity: itemQty * mult,
        unitOfMeasure: matched?.unitOfMeasure,
        listPrice: matched?.listPrice ?? 0,
        billingFrequency: matched?.billingFrequency,
        notes: `Bundle: ${bundle.name}`,
      };
    });
  }

  const parent = byId.get(bundle.productId);
  return [
    {
      productExternalId: parent?.sku ?? `BUNDLE-${bundle.id}`,
      productName: bundle.name || parent?.name,
      productType: parent?.productType,
      quantity: mult,
      unitOfMeasure: parent?.unitOfMeasure,
      listPrice: parent?.listPrice ?? 0,
      billingFrequency: parent?.billingFrequency,
      notes: `Bundle: ${bundle.name}`,
    },
  ];
}

/** Builds a LineItemCreateRequest preserving authoritative server line fields while updating quantity. */
export function buildLineUpdateRequest(
  line: QuoteLineItemDto,
  quantity: number,
): LineItemCreateRequest {
  const normalizedQty = Number.isFinite(quantity) && quantity >= 1 ? Math.floor(quantity) : 1;
  return {
    productExternalId: line.productExternalId,
    productName: line.productName,
    productType: line.productType,
    lineItemType: line.lineItemType,
    quantity: normalizedQty,
    unitOfMeasure: line.unitOfMeasure,
    listPrice: line.listPrice ?? 0,
    billingFrequency: line.billingFrequency,
    sortOrder: line.sortOrder,
    notes: line.notes,
    configurationHash: line.configurationHash,
    schedule: line.schedule,
  };
}

/**
 * DRG-707 ([UI-CPQ-01.3]) stage adapter wrapping existing {@link ProductService},
 * {@link ProductBundleService}, and {@link QuoteService} line-item APIs.
 *
 * Per DRG-705 Accepted Q3 and DEC-011 Gate 1: uses quote line-item endpoints only,
 * introduces zero configuration-session clients, zero browser storage authority,
 * zero client-generated line IDs, and zero duplicate validation rules.
 */
@Injectable()
export class WizardConfigureAdapter {
  private readonly productService = inject(ProductService);
  private readonly bundleService = inject(ProductBundleService);
  private readonly quoteService = inject(QuoteService);

  private readonly mutatingState = signal(false);
  private readonly mutationErrorState = signal<string | null>(null);
  private readonly conflictErrorState = signal<unknown>(null);

  readonly products = computed(() => this.productService.products());
  readonly catalogLoading = computed(() => this.productService.loading());
  readonly catalogError = computed(() => this.productService.error());

  readonly bundles = computed(() => this.bundleService.bundles());
  readonly bundlesLoading = computed(() => this.bundleService.loading());
  readonly bundlesError = computed(() => this.bundleService.error());

  readonly mutating = this.mutatingState.asReadonly();
  readonly mutationError = this.mutationErrorState.asReadonly();
  readonly conflictError = this.conflictErrorState.asReadonly();

  loadCatalog(query?: string): void {
    const trimmed = query?.trim() ?? '';
    if (trimmed.length > 0) {
      this.productService.search(trimmed, 0, 20, 'name,asc', { status: 'ACTIVE' });
    } else {
      this.productService.list(0, 20, 'name,asc', { status: 'ACTIVE' });
    }
  }

  loadBundles(): void {
    this.bundleService.list(0, 20, 'name,asc');
  }

  addProductLine(
    quoteId: number,
    product: ProductDto,
    quantity = 1,
  ): Observable<QuoteLineItemDto> {
    this.beginMutation();
    const request = buildProductLineRequest(product, quantity);
    return this.quoteService.addLineItem(quoteId, request).pipe(
      tap({
        error: (err: unknown) => this.recordMutationFailure(err),
      }),
      finalize(() => this.mutatingState.set(false)),
    );
  }

  addBundleLines(
    quoteId: number,
    bundle: ProductBundleDto,
    quantityMultiplier = 1,
  ): Observable<QuoteLineItemDto[]> {
    this.beginMutation();
    const requests = buildBundleLineRequests(bundle, this.products(), quantityMultiplier);
    return concat(
      ...requests.map((req) => this.quoteService.addLineItem(quoteId, req)),
    ).pipe(
      toArray(),
      tap({
        error: (err: unknown) => this.recordMutationFailure(err),
      }),
      finalize(() => this.mutatingState.set(false)),
    );
  }

  updateLineQuantity(
    quoteId: number,
    line: QuoteLineItemDto,
    quantity: number,
  ): Observable<QuoteLineItemDto> {
    this.beginMutation();
    const request = buildLineUpdateRequest(line, quantity);
    return this.quoteService.updateLineItem(quoteId, line.id, request).pipe(
      tap({
        error: (err: unknown) => this.recordMutationFailure(err),
      }),
      finalize(() => this.mutatingState.set(false)),
    );
  }

  removeLine(quoteId: number, lineId: number): Observable<void> {
    this.beginMutation();
    return this.quoteService.removeLineItem(quoteId, lineId).pipe(
      tap({
        error: (err: unknown) => this.recordMutationFailure(err),
      }),
      finalize(() => this.mutatingState.set(false)),
    );
  }

  clearErrors(): void {
    this.mutationErrorState.set(null);
    this.conflictErrorState.set(null);
  }

  private beginMutation(): void {
    this.mutatingState.set(true);
    this.mutationErrorState.set(null);
    this.conflictErrorState.set(null);
  }

  private recordMutationFailure(err: unknown): void {
    if (isHttpConflictError(err)) {
      this.conflictErrorState.set(err);
      this.mutationErrorState.set(null);
    } else {
      this.conflictErrorState.set(null);
      this.mutationErrorState.set(formatConfigureHttpError(err));
    }
  }
}
