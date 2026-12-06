import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { ProductBundleService } from '@frontend/cpq-product-bundles';
import { errorInterceptor, NotificationService } from '@frontend/shared-data-access';
import { of } from 'rxjs';
import { ConfigurationRuleService } from '../configuration-rule.service';
import { ProductAttributeService } from '../product-attribute.service';
import { ProductOptionService } from '../product-option.service';
import { ProductService } from '../product.service';
import { CatalogDetailComponent } from './catalog-detail.component';

describe('CatalogDetailComponent Bundles tab with a 404 lookup', () => {
  it('shows no bundles, with no error, toast or earlier rows', async () => {
    const notify = vi.fn();
    await TestBed.configureTestingModule({
      imports: [CatalogDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        provideHttpClient(withInterceptors([errorInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: { error: notify } },
        {
          provide: ProductService,
          useValue: {
            selectedProduct: signal({ id: 1, sku: 'SKU-1', name: 'Seat', status: 'ACTIVE' }),
            loading: signal(false),
            error: signal<string | null>(null),
            detailReadStatus: signal<number | null>(null),
            products: signal([]),
            getById: vi.fn(),
          },
        },
        { provide: ProductOptionService, useValue: { listGroupsByProduct: () => of([]) } },
        {
          provide: ProductAttributeService,
          useValue: { listValues: () => of([]), listDefinitions: () => of({ content: [] }) },
        },
        { provide: ConfigurationRuleService, useValue: { listByProduct: () => of([]) } },
        { provide: MatDialog, useValue: { open: vi.fn() } },
      ],
    }).compileComponents();
    const bundles = TestBed.inject(ProductBundleService);
    bundles.bundles.set([{ id: 7, productId: 2, name: 'Earlier bundle' } as never]);
    const httpMock = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(CatalogDetailComponent);
    fixture.componentRef.setInput('id', '1');
    fixture.detectChanges();

    httpMock
      .expectOne('/api/v1/product-bundles/product/1')
      .flush({ message: 'Product not found' }, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    const tab = Array.from(host.querySelectorAll<HTMLElement>('.mat-mdc-tab')).find((el) =>
      el.textContent?.includes('Bundles'),
    );
    tab?.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(tab?.textContent).toContain('Bundles (0)');
    expect(host.textContent).toContain('This product has no bundles yet.');
    expect(host.textContent).not.toContain('Earlier bundle');
    expect(host.textContent).not.toContain('Product not found');
    expect(notify).not.toHaveBeenCalled();
    httpMock.verify();
  });
});
