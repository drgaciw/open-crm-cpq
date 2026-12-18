import { HttpClient, HttpContext } from '@angular/common/http';
import { EMPTY, catchError, forkJoin, switchMap, of } from 'rxjs';
import { SHOW_ERROR_INLINE } from '@frontend/shared-data-access';
import { PriceBookDto, PricingCustomerDto, SpringPageResponse } from '@frontend/shared-models';

/** The demo seed creates a different account UUID in each database. Never pick an arbitrary customer. */
export function loadSimulatorExample(http: HttpClient) {
  const region = 'DEMO-NA';
  const currency = 'USD';
  const sku = 'DEMO-SKU-002';
  const context = new HttpContext().set(SHOW_ERROR_INLINE, true);

  return http.get<SpringPageResponse<PriceBookDto>>('/api/v1/price-books', {
    params: { region, size: 1 }, context,
  }).pipe(
    switchMap(books => {
      const book = books?.content?.find(b => b.region === region && b.currency === currency);
      if (!book) return EMPTY;

      return forkJoin({
        customers: http.get<SpringPageResponse<PricingCustomerDto>>('/api/v1/pricing-customers', {
          params: { segment: 'STARTUP', sort: 'name,asc', size: 20 }, context,
        }),
        price: http.get<{ matched: boolean }>(`/api/v1/price-books/${book.id}/list-price`, {
          params: { sku, currency }, context,
        }),
      });
    }),
    switchMap(({ customers, price }) => {
      const customer = customers?.content?.find(c => c.name === 'DEMO-Account-001' && c.region === 'NA');
      if (!customer?.externalId || !price?.matched) return EMPTY;
      return of({ customerExternalId: customer.externalId, productExternalId: sku, region, currency });
    }),
    // The example is optional. Manual input remains available even without catalog read access.
    catchError(() => EMPTY),
  );
}
