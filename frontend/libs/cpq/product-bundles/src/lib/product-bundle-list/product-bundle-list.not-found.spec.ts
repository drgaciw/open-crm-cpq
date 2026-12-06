import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { errorInterceptor, NotificationService } from '@frontend/shared-data-access';
import { MOCK_PRODUCT_BUNDLES } from '../product-bundles.mock';
import { ProductBundleListComponent } from './product-bundle-list.component';

describe('ProductBundleListComponent product-ID filter with a 404 lookup', () => {
  it('shows the filtered empty state, with no error, toast or earlier rows', async () => {
    const notify = vi.fn();
    await TestBed.configureTestingModule({
      imports: [ProductBundleListComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        provideHttpClient(withInterceptors([errorInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: { error: notify } },
        { provide: MatDialog, useValue: { open: vi.fn() } },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(ProductBundleListComponent);
    const httpMock = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    httpMock
      .expectOne((req) => req.url === '/api/v1/product-bundles')
      .flush({ content: [MOCK_PRODUCT_BUNDLES[0]], number: 0, size: 20, totalElements: 1, totalPages: 1 });

    fixture.componentInstance.productIdFilter.set('99');
    fixture.componentInstance.applyProductIdFilter();
    httpMock
      .expectOne('/api/v1/product-bundles/product/99')
      .flush({ message: 'Product not found' }, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(fixture.componentInstance.tableRows()).toEqual([]);
    expect(host.querySelector('[role="alert"]')).toBeNull();
    expect(host.textContent).toContain('No matching bundles');
    expect(notify).not.toHaveBeenCalled();
    httpMock.verify();
  });
});
