import { HttpErrorResponse } from '@angular/common/http';
import { CATALOG_PRODUCT_TYPE_LABELS, PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS } from '@frontend/shared-models';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { By } from '@angular/platform-browser';
import { CdkTextareaAutosize } from '@angular/cdk/text-field';
import { MatDialog } from '@angular/material/dialog';
import { MatSelect } from '@angular/material/select';
import { signal } from '@angular/core';
import { type Observable, of, Subject, throwError } from 'rxjs';
import { CatalogDetailComponent } from './catalog-detail.component';
import { ProductService } from '../product.service';
import { ProductOptionService } from '../product-option.service';
import { ProductAttributeService } from '../product-attribute.service';
import { ConfigurationRuleService } from '../configuration-rule.service';
import { ProductBundleService } from '@frontend/cpq-product-bundles';
import { MOCK_CATALOG_PRODUCTS } from '../catalog.mock';
import {
  AttributeValueDto,
  ProductAttributeDto,
  ProductDto,
  ProductOptionGroupDto,
  ProductUpdateRequest,
  SpringPageResponse,
} from '@frontend/shared-models';
import { ConfirmDialogComponent, CopyButtonComponent } from '@frontend/shared-ui';
import { OptionGroupCreateDialogComponent } from '../option-group-create-dialog/option-group-create-dialog.component';
import { OptionCreateDialogComponent } from '../option-create-dialog/option-create-dialog.component';
import { RetireProductDialogComponent } from '../retire-product-dialog/retire-product-dialog.component';

function toProductDto(
  mock: (typeof MOCK_CATALOG_PRODUCTS)[number],
): ProductDto {
  return {
    id: mock.id,
    uuid: mock.uuid,
    sku: mock.sku,
    name: mock.name,
    description: mock.description,
    productType: mock.productType as ProductDto['productType'],
    category: mock.category,
    status: mock.status,
    listPrice: mock.listPrice,
    currency: mock.currency,
    configurable: false,
    bundle: false,
    createdAt: '',
    updatedAt: '',
  };
}

const SAMPLE_GROUP: ProductOptionGroupDto = {
  id: 50,
  uuid: 'g-50',
  productId: 1,
  name: 'Tier features',
  selectionType: 'MULTIPLE',
  minSelections: 0,
  maxSelections: 3,
  sortOrder: 0,
  options: [
    {
      id: 501,
      uuid: 'o-501',
      productId: 1,
      name: 'SSO',
      defaultOption: false,
      sortOrder: 0,
      priceAdjustment: 10,
      adjustmentType: 'ABSOLUTE',
    },
  ],
};

const SAMPLE_VALUE: AttributeValueDto = {
  id: 70,
  uuid: 'v-70',
  productId: 1,
  attributeId: 9,
  attributeName: 'region',
  value: 'US',
};

const SAMPLE_DEF: ProductAttributeDto = {
  id: 9,
  uuid: 'a-9',
  name: 'region',
  displayName: 'Region',
  dataType: 'STRING',
  required: false,
  sortOrder: 0,
};

describe('CatalogDetailComponent', () => {
  let fixture: ComponentFixture<CatalogDetailComponent>;
  let component: CatalogDetailComponent;
  let router: Router;
  let getByIdSpy: ReturnType<typeof vi.fn<(id: number) => void>>;
  let updateSpy: ReturnType<typeof vi.fn>;
  let deleteSpy: ReturnType<typeof vi.fn>;
  let activateSpy: ReturnType<typeof vi.fn>;
  let deprecateSpy: ReturnType<typeof vi.fn>;
  let retireSpy: ReturnType<typeof vi.fn>;
  let listGroupsSpy: ReturnType<typeof vi.fn>;
  let deleteGroupSpy: ReturnType<typeof vi.fn>;
  let listValuesSpy: ReturnType<typeof vi.fn>;
  let listDefinitionsSpy: ReturnType<typeof vi.fn>;
  let setValueSpy: ReturnType<typeof vi.fn>;
  let listConfigRulesSpy: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;
  let navigateSpy: ReturnType<typeof vi.fn>;
  let listByProductIdSpy: ReturnType<typeof vi.fn>;

  const selectedProduct = signal<ProductDto | null>(null);
  const loading = signal(false);
  const error = signal<string | null>(null);
  const detailReadStatus = signal<number | null>(null);

  beforeEach(async () => {
    detailReadStatus.set(null);
    getByIdSpy = vi.fn((id: number) => {
      const found = MOCK_CATALOG_PRODUCTS.find((p) => p.id === id);
      selectedProduct.set(found ? toProductDto(found) : null);
      if (!found) {
        error.set('Product not found');
      }
      loading.set(false);
    });
    updateSpy = vi.fn();
    deleteSpy = vi.fn(() => of(undefined));
    const withStatus = (status: ProductDto['status']) => () => of({ ...(selectedProduct() as ProductDto), status });
    activateSpy = vi.fn(withStatus('ACTIVE'));
    deprecateSpy = vi.fn(withStatus('DEPRECATED'));
    retireSpy = vi.fn(withStatus('RETIRED'));
    listGroupsSpy = vi.fn(() => of([SAMPLE_GROUP]));
    deleteGroupSpy = vi.fn(() => of(undefined));
    listValuesSpy = vi.fn(() => of([SAMPLE_VALUE]));
    listDefinitionsSpy = vi.fn(() =>
      of({
        content: [SAMPLE_DEF],
        number: 0,
        size: 50,
        totalElements: 1,
        totalPages: 1,
      } satisfies SpringPageResponse<ProductAttributeDto>),
    );
    setValueSpy = vi.fn();
    listConfigRulesSpy = vi.fn(() => of([]));
    listByProductIdSpy = vi.fn();
    dialogOpen = vi.fn(() => ({
      afterClosed: () => of(true),
    }));

    const serviceMock = {
      selectedProduct,
      loading,
      error,
      detailReadStatus,
      products: signal<ProductDto[]>([]),
      getById: getByIdSpy,
      update: updateSpy,
      delete: deleteSpy,
      activate: activateSpy,
      deprecate: deprecateSpy,
      retire: retireSpy,
    };

    const optionServiceMock = {
      listGroupsByProduct: listGroupsSpy,
      deleteGroup: deleteGroupSpy,
      createGroup: vi.fn(),
      addOption: vi.fn(),
    };

    const attributeServiceMock = {
      listValues: listValuesSpy,
      listDefinitions: listDefinitionsSpy,
      setValue: setValueSpy,
    };

    const configRuleServiceMock = {
      listByProduct: listConfigRulesSpy,
      create: vi.fn(),
      delete: vi.fn(() => of(undefined)),
    };

    const bundleServiceMock = {
      bundles: signal<unknown[]>([]),
      loading: signal(false),
      error: signal<string | null>(null),
      listByProductId: listByProductIdSpy,
    };

    await TestBed.configureTestingModule({
      imports: [CatalogDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: ProductService, useValue: serviceMock },
        { provide: ProductOptionService, useValue: optionServiceMock },
        { provide: ProductAttributeService, useValue: attributeServiceMock },
        { provide: ConfigurationRuleService, useValue: configRuleServiceMock },
        { provide: ProductBundleService, useValue: bundleServiceMock },
        { provide: MatDialog, useValue: { open: dialogOpen } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(CatalogDetailComponent);
    component = fixture.componentInstance;
    router = TestBed.inject(Router);
    navigateSpy = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture.componentRef.setInput('id', '1');
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    selectedProduct.set(null);
    loading.set(false);
    error.set(null);
  });

  it('loads product via ProductService.getById', () => {
    expect(getByIdSpy).toHaveBeenCalledWith(1);
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('CRM Named Seat');
    expect(compiled.textContent).toContain('CRM-SEAT-NAMED');
    expect(compiled.textContent).not.toContain('mock data');
  });

  it('loads option groups and attribute values for the product', async () => {
    expect(listGroupsSpy).toHaveBeenCalledWith(1);
    expect(listValuesSpy).toHaveBeenCalledWith(1);
    expect(listDefinitionsSpy).toHaveBeenCalled();
    const compiled = fixture.nativeElement as HTMLElement;
    // Click the Options tab to see option groups content
    const tabs = Array.from(compiled.querySelectorAll('.mat-mdc-tab'));
    const optionsTab = tabs.find((el) => el.textContent?.includes('Options'));
    (optionsTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(compiled.textContent).toContain('Option groups');
    expect(compiled.textContent).toContain('Tier features');
    expect(compiled.textContent).toContain('SSO');
    // Click the Attributes tab to see attribute values content
    const attrsTab = tabs.find((el) => el.textContent?.includes('Attributes'));
    (attrsTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(compiled.textContent).toContain('Attribute values');
    expect(compiled.textContent).toContain('region');
    expect(compiled.textContent).toContain('US');
  });

  it('hosts extracted config-rules panel for the product', async () => {
    expect(listConfigRulesSpy).toHaveBeenCalledWith(1);
    const compiled = fixture.nativeElement as HTMLElement;
    // Click the Configuration tab
    const tabs = Array.from(compiled.querySelectorAll('.mat-mdc-tab'));
    const configTab = tabs.find((el) => el.textContent?.includes('Configuration'));
    (configTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(compiled.querySelector('cpq-config-rules-panel')).toBeTruthy();
    expect(compiled.textContent).toContain('Configuration rules');
    expect(compiled.textContent?.toLowerCase()).not.toContain('validate configuration');
  });

  it('shows a transient detail failure and retains Back after HTTP 503', () => {
    selectedProduct.set(null);
    loading.set(false);
    error.set('Controlled detail unavailable');
    detailReadStatus.set(503);
    fixture.detectChanges();

    const card = (fixture.nativeElement as HTMLElement).querySelector('app-empty-state');
    expect(card?.querySelector('.empty-state-title')?.textContent).toContain('Unable to load product');
    expect(card?.textContent).toContain('Controlled detail unavailable');
    expect(card?.textContent).not.toContain('Product not found');
    expect(card?.querySelector('button')?.textContent).toContain('Back to catalog');
  });

  it('shows the missing-product state after HTTP 404', () => {
    detailReadStatus.set(404);
    fixture.componentRef.setInput('id', '999');
    getByIdSpy(999);
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Product not found');
    expect(compiled.textContent).not.toContain('mock data set');
  });

  it('navigates back to catalog', () => {
    component.goBack();
    expect(router.navigate).toHaveBeenCalledWith(['/catalog']);
  });

  it('enters edit mode with ProductUpdateRequest fields populated', () => {
    component.startEdit();
    fixture.detectChanges();

    expect(component.editing()).toBe(true);
    expect(component.form.value).toMatchObject({
      name: 'CRM Named Seat',
      description: 'Per-user named seat subscription for the CRM portal.',
      productType: 'SAAS_SEAT_NAMED',
      category: 'SUBSCRIPTION',
      status: 'ACTIVE',
      listPrice: 49,
      currency: 'USD',
    });
    expect(component.form.contains('sku')).toBe(false);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Edit product');
    expect(compiled.textContent).toContain('Save');
  });

  // Found by the Jev + Playwright MCP UAT (2026-11-15): the edit form showed SAAS_SEAT_NAMED,
  // SUBSCRIPTION and ACTIVE although the page header and list use labels.
  it('edit form shows product type, category and status by their labels', async () => {
    component.startEdit();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const shown = (label: string) => (fixture.nativeElement as HTMLElement)
      .querySelector(`mat-select[aria-label="${label}"] .mat-mdc-select-value-text`)?.textContent?.trim();
    expect(shown('Product type')).toBe(CATALOG_PRODUCT_TYPE_LABELS.SAAS_SEAT_NAMED);
    expect(shown('Category')).toBe(PRODUCT_CATEGORY_LABELS.SUBSCRIPTION);
    expect(shown('Status')).toBe(PRODUCT_STATUS_LABELS.ACTIVE);
  });

  // DRG-418: the API refuses status=RETIRED through update, so the form must not offer it.
  it.each([
    ['DRAFT', ['DRAFT', 'ACTIVE', 'DEPRECATED']],
    ['ACTIVE', ['DRAFT', 'ACTIVE', 'DEPRECATED']],
    ['DEPRECATED', ['DRAFT', 'ACTIVE', 'DEPRECATED']],
    ['RETIRED', ['RETIRED']],
  ] as const)('edit form status options for a %s product are %j', async (status, expected) => {
    selectedProduct.set({ ...(selectedProduct() as ProductDto), status });
    component.startEdit();
    fixture.detectChanges();
    await fixture.whenStable();
    const select = fixture.debugElement.query(By.css('mat-select[aria-label="Status"]'))
      .componentInstance as MatSelect;
    expect(select.options.map((o) => o.value)).toEqual(expected);
    expect(component.form.controls.status.value).toBe(status);
  });

  it('saves via ProductService.update, stays on detail, and exits edit mode', () => {
    const updated: ProductDto = {
      ...toProductDto(MOCK_CATALOG_PRODUCTS[0]),
      name: 'CRM Named Seat Pro',
      listPrice: 59,
      status: 'DEPRECATED',
    };
    updateSpy.mockReturnValue(of(updated));

    component.startEdit();
    component.form.patchValue({
      name: '  CRM Named Seat Pro  ',
      description: 'Updated description',
      productType: 'SAAS_SEAT_NAMED',
      category: 'SUBSCRIPTION',
      status: 'DEPRECATED',
      listPrice: 59,
      currency: 'usd',
    });

    component.onSave();
    fixture.detectChanges();

    expect(updateSpy).toHaveBeenCalledWith(1, {
      name: 'CRM Named Seat Pro',
      description: 'Updated description',
      productType: 'SAAS_SEAT_NAMED',
      category: 'SUBSCRIPTION',
      status: 'DEPRECATED',
      listPrice: 59,
      currency: 'USD',
      configurable: false,
      bundle: false,
    } satisfies ProductUpdateRequest);
    expect(selectedProduct()?.name).toBe('CRM Named Seat Pro');
    expect(component.editing()).toBe(false);
    expect(component.saving()).toBe(false);
    expect(component.saveError()).toBeNull();
    expect(navigateSpy).not.toHaveBeenCalled();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('CRM Named Seat Pro');
    expect(compiled.textContent).toContain('Product details');
  });

  it('omits empty description and currency from update payload', () => {
    updateSpy.mockReturnValue(
      of({
        ...toProductDto(MOCK_CATALOG_PRODUCTS[0]),
        name: 'Minimal Update',
        description: undefined,
        currency: undefined,
      }),
    );

    component.startEdit();
    component.form.patchValue({
      name: 'Minimal Update',
      description: '   ',
      listPrice: null,
      currency: '',
    });

    component.onSave();

    expect(updateSpy).toHaveBeenCalledWith(
      1,
      expect.objectContaining({
        name: 'Minimal Update',
        productType: 'SAAS_SEAT_NAMED',
        category: 'SUBSCRIPTION',
        status: 'ACTIVE',
      }),
    );
    const payload = updateSpy.mock.calls[0][1] as ProductUpdateRequest;
    expect(payload.description).toBeUndefined();
    expect(payload.currency).toBeUndefined();
    expect(payload.listPrice).toBeUndefined();
  });

  it('shows error banner on save failure and stays in edit mode', () => {
    updateSpy.mockReturnValue(
      throwError(() => ({
        error: {
          message: 'Name already taken',
          errorCode: 'PRODUCT_NAME_CONFLICT',
        },
      })),
    );

    component.startEdit();
    component.form.patchValue({ name: 'Dup Name' });
    component.onSave();
    fixture.detectChanges();

    expect(component.editing()).toBe(true);
    expect(component.saving()).toBe(false);
    expect(component.saveError()).toBe(
      'Name already taken [PRODUCT_NAME_CONFLICT]',
    );
    expect(navigateSpy).not.toHaveBeenCalled();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain(
      'Name already taken [PRODUCT_NAME_CONFLICT]',
    );
  });

  it('does not save when form is invalid', () => {
    component.startEdit();
    component.form.patchValue({ name: '' });
    component.onSave();
    expect(updateSpy).not.toHaveBeenCalled();
  });

  it('names the initial progress indicator while the product detail loads', () => {
    selectedProduct.set(null);
    loading.set(true);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelector('.loading [role="progressbar"]')?.getAttribute('aria-label')).toBe('Loading product');
  });

  it('rejects a whitespace-only edited name before sending the update', () => {
    component.startEdit();
    component.form.controls.name.setValue('   ');
    component.onSave();

    expect(component.form.controls.name.hasError('required')).toBe(true);
    expect(updateSpy).not.toHaveBeenCalled();
  });

  it('keeps Save named and locks the product draft until a pending write fails', () => {
    const response = new Subject<ProductDto>();
    updateSpy.mockReturnValue(response);
    component.startEdit();
    component.form.controls.name.setValue('Scoped product draft');

    component.onSave();
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    const submit = host.querySelector<HTMLButtonElement>('.header-actions button[aria-label="Save"]');
    expect(submit?.disabled).toBe(true);
    expect(submit?.querySelector('[role="progressbar"]')?.getAttribute('aria-label')).toBe('Saving product');
    expect(component.form.disabled).toBe(true);

    response.error({ error: { message: 'Save failed' } });
    fixture.detectChanges();
    expect(component.form.enabled).toBe(true);
    expect(component.form.controls.name.value).toBe('Scoped product draft');
    expect(component.editing()).toBe(true);
  });

  it('cancelEdit exits edit mode without calling update', () => {
    component.startEdit();
    component.form.patchValue({ name: 'Changed' });
    component.cancelEdit();
    fixture.detectChanges();

    expect(component.editing()).toBe(false);
    expect(updateSpy).not.toHaveBeenCalled();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Product details',
    );
  });

  describe('lifecycle actions (DRG-755, H-CPQ-P-009)', () => {
    const headerButtons = () =>
      Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.header-actions button'))
        .map((b) => b.textContent?.replace(/\s+/g, ' ').trim() ?? '');
    const has = (label: string) => headerButtons().some((t) => t.endsWith(label));
    const setStatus = (status: ProductDto['status']) => {
      selectedProduct.set({ ...(selectedProduct() as ProductDto), status });
      fixture.detectChanges();
    };
    const click = (label: string) => {
      const btn = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.header-actions button'))
        .find((b) => b.textContent?.replace(/\s+/g, ' ').trim().endsWith(label)) as HTMLButtonElement;
      btn.click();
      fixture.detectChanges();
    };

    it('offers only the transitions the API allows for each status', () => {
      setStatus('DRAFT');
      expect([has('Activate'), has('Deprecate'), has('Retire')]).toEqual([true, false, false]);
      setStatus('ACTIVE');
      expect([has('Activate'), has('Deprecate'), has('Retire')]).toEqual([false, true, true]);
      setStatus('DEPRECATED');
      expect([has('Activate'), has('Deprecate'), has('Retire')]).toEqual([false, false, true]);
      setStatus('RETIRED');
      expect([has('Activate'), has('Deprecate'), has('Retire')]).toEqual([false, false, false]);
    });

    it('Activate calls the activate endpoint and shows the new status', () => {
      setStatus('DRAFT');
      click('Activate');
      expect(activateSpy).toHaveBeenCalledWith(1);
      expect(selectedProduct()?.status).toBe('ACTIVE');
    });

    it('Deprecate calls the deprecate endpoint and shows the new status', () => {
      setStatus('ACTIVE');
      click('Deprecate');
      expect(deprecateSpy).toHaveBeenCalledWith(1);
      expect(selectedProduct()?.status).toBe('DEPRECATED');
    });

    // Retire opens the reason dialog before anything changes; screen readers announce that only when
    // the button declares aria-haspopup="dialog" (WAI-ARIA 1.2). Activate and Deprecate act at once.
    it('declares that Retire opens a dialog', () => {
      const popup = (label: string) => (Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.header-actions button'))
        .find((b) => b.textContent?.replace(/\s+/g, ' ').trim().endsWith(label)) as HTMLButtonElement).getAttribute('aria-haspopup');
      setStatus('DRAFT');
      expect(popup('Activate')).toBeNull();
      setStatus('ACTIVE');
      expect([popup('Deprecate'), popup('Retire')]).toEqual([null, 'dialog']);
    });

    it('Retire asks for a reason and sends it', () => {
      setStatus('ACTIVE');
      dialogOpen.mockReturnValueOnce({ afterClosed: () => of('End of life') });
      click('Retire');
      expect(dialogOpen).toHaveBeenCalledWith(RetireProductDialogComponent, expect.anything());
      expect(retireSpy).toHaveBeenCalledWith(1, 'End of life');
      expect(selectedProduct()?.status).toBe('RETIRED');
    });

    it('a cancelled Retire changes nothing', () => {
      setStatus('ACTIVE');
      dialogOpen.mockReturnValueOnce({ afterClosed: () => of(undefined) });
      click('Retire');
      expect(retireSpy).not.toHaveBeenCalled();
      expect(selectedProduct()?.status).toBe('ACTIVE');
    });

    it('a refused transition shows the API error and keeps the status', () => {
      setStatus('DRAFT');
      activateSpy.mockReturnValueOnce(throwError(() => ({ error: { message: 'Cannot transition product from DRAFT to ACTIVE' } })));
      click('Activate');
      expect(component.saveError()).toContain('Cannot transition product from DRAFT to ACTIVE');
      expect(selectedProduct()?.status).toBe('DRAFT');
    });
  });

  it('renders Delete button with icon in view mode and deletes on click', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    const deleteBtn = Array.from(
      compiled.querySelectorAll('button'),
    ).find((btn) => btn.textContent?.includes('Delete'));

    expect(deleteBtn).toBeTruthy();
    expect(deleteBtn?.querySelector('mat-icon')?.textContent?.trim()).toBe(
      'delete',
    );
    expect(compiled.textContent).not.toContain('Save');

    deleteBtn?.click();
    fixture.detectChanges();

    expect(dialogOpen).toHaveBeenCalledWith(
      ConfirmDialogComponent,
      expect.objectContaining({
        data: expect.objectContaining({
          title: 'Delete product',
          confirmText: 'Delete',
          confirmColor: 'warn',
        }),
      }),
    );
    expect(deleteSpy).toHaveBeenCalledWith(1);
    expect(selectedProduct()).toBeNull();
    expect(navigateSpy).toHaveBeenCalledWith(['/catalog']);
    expect(component.deleting()).toBe(false);
    expect(component.saveError()).toBeNull();
  });

  it('renders Save button with icon in edit mode and saves on click', () => {
    const updated: ProductDto = {
      ...toProductDto(MOCK_CATALOG_PRODUCTS[0]),
      name: 'CRM Named Seat Saved',
    };
    updateSpy.mockReturnValue(of(updated));

    component.startEdit();
    component.form.patchValue({ name: 'CRM Named Seat Saved' });
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    const saveBtn = Array.from(compiled.querySelectorAll('button')).find(
      (btn) => btn.textContent?.includes('Save'),
    );

    expect(saveBtn).toBeTruthy();
    expect(saveBtn?.querySelector('mat-icon')?.textContent?.trim()).toBe(
      'save',
    );
    const headerDeleteBtn = Array.from(
      compiled.querySelectorAll('.header-actions button'),
    ).find((btn) => btn.textContent?.includes('Delete'));
    expect(headerDeleteBtn).toBeUndefined();

    saveBtn?.click();
    fixture.detectChanges();

    expect(updateSpy).toHaveBeenCalledWith(
      1,
      expect.objectContaining({ name: 'CRM Named Seat Saved' }),
    );
    expect(component.editing()).toBe(false);
    expect(component.saving()).toBe(false);
    expect(selectedProduct()?.name).toBe('CRM Named Seat Saved');
  });

  it('confirms then soft-deletes via ProductService.delete and navigates to list', () => {
    component.onDelete();

    expect(dialogOpen).toHaveBeenCalledWith(
      ConfirmDialogComponent,
      expect.objectContaining({
        data: expect.objectContaining({
          title: 'Delete product',
          confirmText: 'Delete',
          confirmColor: 'warn',
        }),
      }),
    );
    expect(deleteSpy).toHaveBeenCalledWith(1);
    expect(selectedProduct()).toBeNull();
    expect(navigateSpy).toHaveBeenCalledWith(['/catalog']);
    expect(component.deleting()).toBe(false);
    expect(component.saveError()).toBeNull();
  });

  it('does not delete when ConfirmDialog is cancelled', () => {
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(false),
    });

    component.onDelete();

    expect(dialogOpen).toHaveBeenCalled();
    expect(deleteSpy).not.toHaveBeenCalled();
    expect(navigateSpy).not.toHaveBeenCalled();
  });

  it('keeps Delete named during the confirmed pending request', () => {
    const response = new Subject<void>();
    deleteSpy.mockReturnValueOnce(response);
    component.onDelete();
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    const deleting = host.querySelector<HTMLButtonElement>('.header-actions button[aria-label="Delete"]');
    expect(deleting?.disabled).toBe(true);
    expect(deleting?.querySelector('[role="progressbar"]')?.getAttribute('aria-label')).toBe('Deleting product');

    response.next();
    response.complete();
    expect(navigateSpy).toHaveBeenCalledWith(['/catalog']);
  });

  it('shows error banner on delete failure and stays on detail', () => {
    deleteSpy.mockReturnValueOnce(
      throwError(() => ({
        error: {
          message: 'Cannot delete linked product',
          errorCode: 'PRODUCT_IN_USE',
        },
      })),
    );

    component.onDelete();
    fixture.detectChanges();

    expect(deleteSpy).toHaveBeenCalledWith(1);
    expect(component.deleting()).toBe(false);
    expect(component.saveError()).toBe(
      'Cannot delete linked product [PRODUCT_IN_USE]',
    );
    expect(navigateSpy).not.toHaveBeenCalled();
    expect(selectedProduct()?.id).toBe(1);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain(
      'Cannot delete linked product [PRODUCT_IN_USE]',
    );
  });

  it('does not open delete dialog while editing', () => {
    component.startEdit();
    component.onDelete();

    expect(dialogOpen).not.toHaveBeenCalled();
    expect(deleteSpy).not.toHaveBeenCalled();
  });

  describe('option group read state', () => {
    async function renderWithOptionRead(result: Observable<ProductOptionGroupDto[]>): Promise<HTMLElement> {
      fixture.destroy();
      listGroupsSpy.mockReturnValueOnce(result);
      fixture = TestBed.createComponent(CatalogDetailComponent);
      component = fixture.componentInstance;
      fixture.componentRef.setInput('id', '1');
      fixture.detectChanges();
      // Click the Options tab to render its content
      const tabs = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.mat-mdc-tab'));
      const optionsTab = tabs.find((el) => el.textContent?.includes('Options'));
      (optionsTab as HTMLElement).click();
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();
      const section = (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('section[aria-labelledby="options-heading"]');
      assert.exists(section);
      return section;
    }

    it('names the pending read and holds Create until the actual result arrives', async () => {
      const pending = new Subject<ProductOptionGroupDto[]>();
      const section = await renderWithOptionRead(pending);
      const add = section.querySelector<HTMLButtonElement>('button.create-group-btn');
      assert.exists(add);
      dialogOpen.mockReturnValue({ afterClosed: () => of(null) });

      expect.soft(section.querySelector('[role="progressbar"]')?.getAttribute('aria-label'))
        .toBe('Loading option groups');
      expect.soft(add.disabled).toBe(true);
      component.openCreateGroup();
      expect.soft(dialogOpen).not.toHaveBeenCalled();

      pending.next([]);
      pending.complete();
      fixture.detectChanges();
      expect(add.disabled).toBe(false);
      expect(section.querySelector('app-empty-state')?.textContent).toContain('No option groups');
    });

    it('shows a read failure with Retry and restores groups after a successful retry', async () => {
      const section = await renderWithOptionRead(throwError(() => ({
        error: { message: 'Option groups unavailable', errorCode: 'OPTION_READ_FAILED' },
      })));
      const buttons = [...section.querySelectorAll('button')];
      const retry = buttons.find(button => button.textContent?.trim() === 'Retry');

      expect.soft(section.querySelector('[role="alert"]')?.textContent).toContain('OPTION_READ_FAILED');
      expect.soft(section.querySelector('app-empty-state')).toBeNull();
      expect.soft(section.querySelector<HTMLButtonElement>('button.create-group-btn')?.disabled).toBe(true);
      expect(retry).toBeDefined();
      listGroupsSpy.mockReturnValueOnce(of([SAMPLE_GROUP]));
      retry?.click();
      fixture.detectChanges();

      expect(section.querySelector('[role="alert"]')).toBeNull();
      expect(section.querySelector('mat-card-title')?.textContent).toContain(SAMPLE_GROUP.name);
      expect(listGroupsSpy).toHaveBeenLastCalledWith(1);
    });
  });

  it('opens create-group dialog and appends created group', async () => {
    const created: ProductOptionGroupDto = {
      id: 99,
      uuid: 'g-99',
      productId: 1,
      name: 'Hardware',
      selectionType: 'SINGLE',
      minSelections: 1,
      sortOrder: 1,
      options: [],
    };
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(created),
    });

    component.openCreateGroup();
    fixture.detectChanges();

    expect(dialogOpen).toHaveBeenCalledWith(
      OptionGroupCreateDialogComponent,
      expect.objectContaining({
        data: { productId: 1 },
      }),
    );
    expect(component.optionGroups().some((g) => g.id === 99)).toBe(true);
    // Click Options tab to see the new group
    const compiled = fixture.nativeElement as HTMLElement;
    const tabs = Array.from(compiled.querySelectorAll('.mat-mdc-tab'));
    const optionsTab = tabs.find((el) => el.textContent?.includes('Options'));
    (optionsTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(compiled.textContent).toContain('Hardware');
  });

  it('starts focus trapping immediately for the add-option dialog', () => {
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(null),
    });

    component.openAddOption(SAMPLE_GROUP);

    expect(dialogOpen).toHaveBeenCalledWith(
      OptionCreateDialogComponent,
      expect.objectContaining({
        delayFocusTrap: false,
        data: {
          groupId: 50,
          groupName: 'Tier features',
          productId: 1,
        },
      }),
    );
  });

  it('opens add-option dialog and replaces the updated group', () => {
    const updated: ProductOptionGroupDto = {
      ...SAMPLE_GROUP,
      options: [
        ...(SAMPLE_GROUP.options ?? []),
        {
          id: 502,
          uuid: 'o-502',
          productId: 1,
          name: 'Analytics',
          defaultOption: false,
          sortOrder: 1,
        },
      ],
    };
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(updated),
    });

    component.openAddOption(SAMPLE_GROUP);
    fixture.detectChanges();

    expect(dialogOpen).toHaveBeenCalledWith(
      OptionCreateDialogComponent,
      expect.objectContaining({
        data: {
          groupId: 50,
          groupName: 'Tier features',
          productId: 1,
        },
      }),
    );
    expect(
      component.optionGroups()[0].options?.some((o) => o.name === 'Analytics'),
    ).toBe(true);
  });

  it('confirms then deletes an option group', () => {
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(true),
    });

    component.confirmDeleteGroup(SAMPLE_GROUP);
    fixture.detectChanges();

    expect(dialogOpen).toHaveBeenCalledWith(
      ConfirmDialogComponent,
      expect.objectContaining({
        autoFocus: 'button.cancel-button',
        data: expect.objectContaining({
          title: 'Delete option group',
          confirmColor: 'warn',
        }),
      }),
    );
    expect(deleteGroupSpy).toHaveBeenCalledWith(50);
    expect(component.optionGroups().find((g) => g.id === 50)).toBeUndefined();
  });

  it('does not delete option group when ConfirmDialog is cancelled', () => {
    dialogOpen.mockReturnValueOnce({
      afterClosed: () => of(false),
    });

    component.confirmDeleteGroup(SAMPLE_GROUP);

    expect(deleteGroupSpy).not.toHaveBeenCalled();
    expect(component.optionGroups().some((g) => g.id === 50)).toBe(true);
  });

  describe('attribute values empty state', () => {
    async function renderWithAttributeRead(result: Observable<AttributeValueDto[]>): Promise<HTMLElement> {
      fixture.destroy();
      listValuesSpy.mockReturnValueOnce(result);
      fixture = TestBed.createComponent(CatalogDetailComponent);
      component = fixture.componentInstance;
      fixture.componentRef.setInput('id', '1');
      fixture.detectChanges();
      // Click the Attributes tab to render its content
      const tabs = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.mat-mdc-tab'));
      const attrsTab = tabs.find((el) => el.textContent?.includes('Attributes'));
      (attrsTab as HTMLElement).click();
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();
      const section = (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('section[aria-labelledby="attrs-heading"]');
      assert.exists(section);
      return section;
    }

    it('names the progress indicator while reading attribute values', async () => {
      const pendingRead = new Subject<AttributeValueDto[]>();
      const section = await renderWithAttributeRead(pendingRead);

      expect(section.querySelector('[role="progressbar"]')?.getAttribute('aria-label'))
        .toBe('Loading attribute values');
      expect(section.querySelector('app-empty-state')).toBeNull();

      pendingRead.next([]);
      pendingRead.complete();
      fixture.detectChanges();
      expect(section.querySelector('[role="progressbar"]')).toBeNull();
      expect(section.querySelector('app-empty-state')?.textContent).toContain('No attribute values');
    });

    it('shows a failed attribute read without claiming there are no values', async () => {
      const section = await renderWithAttributeRead(throwError(() => ({
        status: 503,
        error: { message: 'Attribute values temporarily unavailable', errorCode: 'ATTR_READ_FAILED' },
      })));

      expect(section.querySelector('[role="alert"]')?.textContent).toContain('ATTR_READ_FAILED');
      expect(section.querySelector('app-empty-state')).toBeNull();
      expect(section.querySelector('table')).toBeNull();
      expect(section.querySelector('form.attr-form')).not.toBeNull();
    });

    it('shows no values, without an error banner, when the attribute read is a 404 (DRG-969)', async () => {
      const section = await renderWithAttributeRead(throwError(() => new HttpErrorResponse({
        status: 404,
        error: { message: 'Product not found' },
      })));

      expect(section.querySelector('app-empty-state')?.textContent).toContain('No attribute values');
      expect(section.querySelector('[role="alert"]')).toBeNull();
      expect(section.textContent).not.toContain('Product not found');
    });

    it('shows the empty state when the attribute read succeeds with no values', async () => {
      const section = await renderWithAttributeRead(of([]));

      expect(section.querySelector('app-empty-state')?.textContent).toContain('No attribute values');
      expect(section.querySelector('[role="alert"]')).toBeNull();
    });

    it('keeps the confirmed empty state when setting an attribute is rejected', async () => {
      const section = await renderWithAttributeRead(of([]));
      setValueSpy.mockReturnValue(throwError(() => ({
        error: { message: 'Invalid attribute value', errorCode: 'ATTR_VALUE_INVALID' },
      })));

      component.attrForm.setValue({ attributeId: 9, value: 'invalid' });
      component.onSetAttributeValue();
      fixture.detectChanges();

      expect(section.querySelector('[role="alert"]')?.textContent).toContain('ATTR_VALUE_INVALID');
      expect(section.querySelector('app-empty-state')?.textContent).toContain('No attribute values');
      expect(component.attrForm.getRawValue().value).toBe('invalid');
    });
  });

  it('names the pending attribute save and locks the draft until failure restores it', async () => {
    const pendingSave = new Subject<AttributeValueDto>();
    setValueSpy.mockReturnValue(pendingSave);
    // Click the Attributes tab to render its content
    const compiled = fixture.nativeElement as HTMLElement;
    const tabs = Array.from(compiled.querySelectorAll('.mat-mdc-tab'));
    const attrsTab = tabs.find((el) => el.textContent?.includes('Attributes'));
    (attrsTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const form = compiled.querySelector('form.attr-form');
    assert.exists(form);
    const button = form.querySelector('button');
    assert.exists(button);
    const select = form.querySelector('mat-select');
    assert.exists(select);
    const value = form.querySelector('input');
    assert.exists(value);
    component.attrForm.setValue({ attributeId: 9, value: 'draft' });

    component.onSetAttributeValue();
    fixture.detectChanges();

    expect.soft(button.disabled).toBe(true);
    expect.soft(button.getAttribute('aria-label')).toBe('Set value');
    expect.soft(form.querySelector('[role="progressbar"]')?.getAttribute('aria-label'))
      .toBe('Saving attribute value');
    expect.soft(select.getAttribute('aria-disabled')).toBe('true');
    expect.soft(value.disabled).toBe(true);
    component.onSetAttributeValue();
    expect(setValueSpy).toHaveBeenCalledTimes(1);

    pendingSave.error(new Error('Unavailable'));
    fixture.detectChanges();

    expect(button.disabled).toBe(false);
    expect(form.querySelector('[role="progressbar"]')).toBeNull();
    expect(select.getAttribute('aria-disabled')).toBe('false');
    expect(value.disabled).toBe(false);
    expect(value.value).toBe('draft');
  });

  it('sets attribute value via ProductAttributeService.setValue', () => {
    const saved: AttributeValueDto = {
      id: 71,
      uuid: 'v-71',
      productId: 1,
      attributeId: 9,
      attributeName: 'region',
      value: 'EU',
    };
    setValueSpy.mockReturnValue(of(saved));

    component.attrForm.setValue({ attributeId: 9, value: '  EU  ' });
    component.onSetAttributeValue();
    fixture.detectChanges();

    expect(setValueSpy).toHaveBeenCalledWith(1, {
      attributeId: 9,
      value: 'EU',
    });
    expect(
      component.attributeValues().find((v) => v.attributeId === 9)?.value,
    ).toBe('EU');
  });

  it('shows attribute error when setValue fails', async () => {
    setValueSpy.mockReturnValue(
      throwError(() => ({
        error: {
          message: 'Invalid attribute value',
          errorCode: 'ATTR_VALUE_INVALID',
        },
      })),
    );

    component.attrForm.setValue({ attributeId: 9, value: 'bad' });
    component.onSetAttributeValue();
    fixture.detectChanges();

    expect(component.attrsError()).toBe(
      'Invalid attribute value [ATTR_VALUE_INVALID]',
    );
    // Click the Attributes tab to see the error in the DOM
    const compiled = fixture.nativeElement as HTMLElement;
    const tabs = Array.from(compiled.querySelectorAll('.mat-mdc-tab'));
    const attrsTab = tabs.find((el) => el.textContent?.includes('Attributes'));
    (attrsTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(compiled.textContent).toContain(
      'Invalid attribute value [ATTR_VALUE_INVALID]',
    );
  });

  it('applies cdkTextareaAutosize with min/max rows to the edit description textarea', () => {
    component.startEdit();
    fixture.detectChanges();
    const textareaDe = fixture.debugElement.query(By.directive(CdkTextareaAutosize));
    expect(textareaDe).toBeTruthy();
    const autosize = textareaDe.injector.get(CdkTextareaAutosize);
    expect(autosize.minRows).toBe(3);
    expect(autosize.maxRows).toBe(8);
  });

  it('wires CopyButtonComponent for product SKU (DoD P1.2)', () => {
    const copyButtons = fixture.debugElement.queryAll(
      By.directive(CopyButtonComponent),
    );
    expect(copyButtons.length).toBeGreaterThanOrEqual(1);
    const skuBtn = copyButtons
      .map((de) => de.componentInstance as CopyButtonComponent)
      .find((btn) => btn.label() === 'SKU');
    expect(skuBtn?.value()).toBe(MOCK_CATALOG_PRODUCTS[0].sku);
  });

  it('renders 5 tabs', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    const tabLabels = Array.from(compiled.querySelectorAll('.mat-mdc-tab'))
      .map((el) => el.textContent?.trim() ?? '');
    expect(tabLabels.length).toBe(5);
    expect(tabLabels[0]).toContain('Details');
    expect(tabLabels[1]).toContain('Options');
    expect(tabLabels[2]).toContain('Attributes');
    expect(tabLabels[3]).toContain('Configuration');
    expect(tabLabels[4]).toContain('Bundles');
  });

  it('bundles tab shows empty state when no bundles', async () => {
    const compiled = fixture.nativeElement as HTMLElement;
    // Click on the Bundles tab (5th tab, index 4)
    const tabs = Array.from(compiled.querySelectorAll('.mat-mdc-tab'));
    const bundlesTab = tabs.find((el) => el.textContent?.includes('Bundles'));
    expect(bundlesTab).toBeTruthy();
    (bundlesTab as HTMLElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(compiled.textContent).toContain('No bundles');
    expect(compiled.textContent).toContain('This product has no bundles yet.');
  });

  it('breadcrumb renders with link to catalog', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    const breadcrumb = compiled.querySelector('nav[aria-label="Breadcrumb"]');
    expect(breadcrumb).toBeTruthy();
    const link = breadcrumb?.querySelector('a.breadcrumb-link');
    expect(link).toBeTruthy();
    expect(link?.textContent?.trim()).toBe('Product Catalog');
    expect(link?.getAttribute('href')).toBe('/catalog');
  });

  it('calls ProductBundleService.listByProductId on init', () => {
    expect(listByProductIdSpy).toHaveBeenCalledWith(1);
  });
});
