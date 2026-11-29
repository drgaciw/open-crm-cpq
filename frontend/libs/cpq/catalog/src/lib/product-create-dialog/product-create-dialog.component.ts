import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { firstValueFrom } from 'rxjs';
import {
  form,
  FormField,
  FormRoot,
  maxLength,
  min,
  required,
  requiredError,
  submit,
  validate,
} from '@angular/forms/signals';
import { MatButtonModule } from '@angular/material/button';
import {
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatIconModule } from '@angular/material/icon';
import { MatSlideToggle } from '@angular/material/slide-toggle';
import {
  BILLING_FREQUENCY_LABELS,
  BillingFrequency,
  CATALOG_PRODUCT_TYPES,
  CatalogProductType,
  CATALOG_PRODUCT_TYPE_LABELS,
  PRODUCT_CATEGORY_LABELS,
  ProductCategory,
  ProductCreateRequest,
  ProductDto,
} from '@frontend/shared-models';
import { ProductService } from '../product.service';

export interface ProductCreateFormModel {
  sku: string;
  name: string;
  productType: CatalogProductType | '';
  category: ProductCategory | '';
  listPrice: number | null;
  currency: string;
  description: string;
  billingFrequency: BillingFrequency | '';
  unitOfMeasure: string;
  effectiveFrom: string;
  effectiveTo: string;
  configurable: boolean;
  bundle: boolean;
  metadata: string;
}

/**
 * Minimal New Product dialog matching ProductCreateRequest.
 * Required: sku, name, productType, category. Optional: listPrice, currency.
 * No status field on create DTO.
 * NG3: Signal Form (`@angular/forms/signals`) — the one v22 form conversion.
 */
@Component({
  selector: 'cpq-product-create-dialog',
  imports: [
    FormField,
    FormRoot,
    MatDialogModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatButtonModule,
    MatProgressSpinnerModule,
    MatIconModule,
    MatSlideToggle,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>New Product</h2>
    <mat-dialog-content>
      @if (error()) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ error() }}</span>
        </div>
      }
      <form [formRoot]="productForm" class="create-form">
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>SKU</mat-label>
          <input matInput [formField]="productForm.sku" autocomplete="off" />
          @if (productForm.sku().touched() && productForm.sku().invalid()) {
            <mat-error>
              @for (err of productForm.sku().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
            </mat-error>
          }
        </mat-form-field>

        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Name</mat-label>
          <input matInput [formField]="productForm.name" autocomplete="off" />
          @if (productForm.name().touched() && productForm.name().invalid()) {
            <mat-error>
              @for (err of productForm.name().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
            </mat-error>
          }
        </mat-form-field>

        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Description</mat-label>
          <textarea matInput [formField]="productForm.description" rows="3"></textarea>
        </mat-form-field>

        <div class="row">
          <mat-form-field appearance="outline" class="half">
            <mat-label>Product type</mat-label>
            <mat-select [formField]="productForm.productType" aria-label="Product type">
              @for (t of productTypes; track t) {
                <mat-option [value]="t">{{ typeLabels[t] ?? t }}</mat-option>
              }
            </mat-select>
            @if (productForm.productType().touched() && productForm.productType().invalid()) {
              <mat-error>
                @for (err of productForm.productType().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
              </mat-error>
            }
          </mat-form-field>

          <mat-form-field appearance="outline" class="half">
            <mat-label>Category</mat-label>
            <mat-select [formField]="productForm.category" aria-label="Category">
              @for (c of categories; track c) {
                <mat-option [value]="c">{{ categoryLabels[c] ?? c }}</mat-option>
              }
            </mat-select>
            @if (productForm.category().touched() && productForm.category().invalid()) {
              <mat-error>
                @for (err of productForm.category().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
              </mat-error>
            }
          </mat-form-field>
        </div>

        <div class="row">
          <mat-form-field appearance="outline" class="half">
            <mat-label>List price</mat-label>
            <input
              matInput
              type="number"
              [formField]="productForm.listPrice"
              step="0.01"
            />
            @if (productForm.listPrice().touched() && productForm.listPrice().invalid()) {
              <mat-error>
                @for (err of productForm.listPrice().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
              </mat-error>
            }
          </mat-form-field>

          <mat-form-field appearance="outline" class="half">
            <mat-label>Currency</mat-label>
            <input
              matInput
              [formField]="productForm.currency"
              placeholder="USD"
              autocomplete="off"
            />
            @if (productForm.currency().touched() && productForm.currency().invalid()) {
              <mat-error>
                @for (err of productForm.currency().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
              </mat-error>
            }
          </mat-form-field>
        </div>

        <div class="row">
          <mat-form-field appearance="outline" class="half">
            <mat-label>Billing Frequency</mat-label>
            <mat-select [formField]="productForm.billingFrequency" aria-label="Billing frequency">
              <mat-option value="">—</mat-option>
              @for (entry of billingFrequencyOptions; track entry.value) {
                <mat-option [value]="entry.value">{{ entry.label }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" class="half">
            <mat-label>Unit of Measure</mat-label>
            <input matInput [formField]="productForm.unitOfMeasure" autocomplete="off" />
            @if (productForm.unitOfMeasure().touched() && productForm.unitOfMeasure().invalid()) {
              <mat-error>
                @for (err of productForm.unitOfMeasure().errors(); track err.kind) { <span class="error-line">{{ err.message }}</span> }
              </mat-error>
            }
          </mat-form-field>
        </div>

        <div class="row">
          <mat-form-field appearance="outline" class="half">
            <mat-label>Effective From</mat-label>
            <input matInput type="date" [formField]="productForm.effectiveFrom" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="half">
            <mat-label>Effective To</mat-label>
            <input matInput type="date" [formField]="productForm.effectiveTo" />
          </mat-form-field>
        </div>

        <div class="row toggles-row">
          <mat-slide-toggle [formField]="productForm.configurable">Configurable</mat-slide-toggle>
          <mat-slide-toggle [formField]="productForm.bundle">Bundle</mat-slide-toggle>
        </div>

        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Metadata (JSON)</mat-label>
          <textarea matInput [formField]="productForm.metadata" rows="2"></textarea>
        </mat-form-field>
      </form>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" [disabled]="saving()" mat-dialog-close>
        Cancel
      </button>
      <button
        mat-raised-button
        color="primary"
        type="button"
        [disabled]="productForm().invalid() || saving()"
        (click)="onSubmit()"
      >
        @if (saving()) {
          <mat-spinner diameter="20" />
        } @else {
          Create
        }
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    mat-dialog-content {
      min-width: min(480px, 90vw);
      padding-top: 8px;
    }

    .create-form {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }

    .full-width {
      width: 100%;
    }

    /* One mat-error per field (so it projects into the subscript slot); stack its messages. */
    .error-line {
      display: block;
    }

    .row {
      display: flex;
      gap: 12px;
      flex-wrap: wrap;
    }

    .half {
      flex: 1 1 180px;
    }

    .error-banner {
      display: flex;
      align-items: center;
      gap: 8px;
      margin-bottom: 12px;
      padding: 10px 12px;
      border-radius: 8px;
      background: var(--crm-color-danger-container);
      color: var(--crm-color-danger);
      font-size: 0.875rem;
    }

    .toggles-row {
      gap: 24px;
      align-items: center;
      padding: 8px 0;
    }
  `,
})
export class ProductCreateDialogComponent {
  /** Users read labels; the enum value is the API contract (found by the Jev + Playwright MCP UAT). */
  protected readonly typeLabels: Record<string, string> = CATALOG_PRODUCT_TYPE_LABELS;
  protected readonly categoryLabels: Record<string, string> = PRODUCT_CATEGORY_LABELS;
  protected readonly billingFrequencyLabels: Record<string, string> = BILLING_FREQUENCY_LABELS;
  protected readonly billingFrequencyOptions = (['MONTHLY', 'QUARTERLY', 'ANNUAL', 'ONE_TIME'] as BillingFrequency[])
    .map(v => ({ value: v, label: BILLING_FREQUENCY_LABELS[v] }));

  private readonly productService = inject(ProductService);
  private readonly dialogRef = inject(MatDialogRef<ProductCreateDialogComponent, ProductDto>);

  readonly productTypes: CatalogProductType[] = [...CATALOG_PRODUCT_TYPES];
  readonly categories: ProductCategory[] = [
    'SUBSCRIPTION',
    'LICENSE',
    'SUPPORT',
    'SERVICES',
    'ADD_ON',
  ];

  readonly error = signal<string | null>(null);

  readonly productModel = signal<ProductCreateFormModel>({
    sku: '',
    name: '',
    productType: '',
    category: '',
    listPrice: null,
    currency: '',
    description: '',
    billingFrequency: '' as BillingFrequency | '',
    unitOfMeasure: '',
    effectiveFrom: '',
    effectiveTo: '',
    configurable: false,
    bundle: false,
    metadata: '',
  });

  readonly productForm = form(
    this.productModel,
    (path) => {
      required(path.sku, { message: 'SKU is required' });
      // H-CPQ-P-014: required() accepts whitespace; the request trims, so "   " is missing too.
      validate(path.sku, ({ value }) =>
        value() !== '' && value().trim() === '' ? requiredError({ message: 'SKU is required' }) : undefined);
      maxLength(path.sku, 100, { message: 'SKU must be at most 100 characters' });
      required(path.name, { message: 'Name is required' });
      validate(path.name, ({ value }) =>
        value() !== '' && value().trim() === '' ? requiredError({ message: 'Name is required' }) : undefined);
      maxLength(path.name, 255, { message: 'Name must be at most 255 characters' });
      required(path.productType, { message: 'Product type is required' });
      required(path.category, { message: 'Category is required' });
      min(path.listPrice, 0, { message: 'List price must be at least 0' });
      maxLength(path.currency, 3, { message: 'Currency must be 3 characters' });
      maxLength(path.unitOfMeasure, 50, { message: 'Unit of measure must be at most 50 characters' });
    },
    {
      submission: {
        action: (field) => this.createProduct(field().value()),
      },
    },
  );

  readonly saving = computed(() => this.productForm().submitting());

  async onSubmit(): Promise<void> {
    this.error.set(null);
    await submit(this.productForm, () => this.createProduct(this.productForm().value()));
  }

  private async createProduct(value: ProductCreateFormModel) {
    const request: ProductCreateRequest = {
      sku: value.sku.trim(),
      name: value.name.trim(),
      productType: value.productType as CatalogProductType,
      category: value.category as ProductCategory,
      configurable: !!value.configurable,
      bundle: !!value.bundle,
    };

    if (value.listPrice != null && !Number.isNaN(Number(value.listPrice))) {
      request.listPrice = Number(value.listPrice);
    }
    const currency = value.currency?.trim();
    if (currency) {
      request.currency = currency.toUpperCase();
    }

    const description = value.description?.trim();
    if (description) request.description = description;

    if (value.billingFrequency) {
      request.billingFrequency = value.billingFrequency as BillingFrequency;
    }
    const uom = value.unitOfMeasure?.trim();
    if (uom) request.unitOfMeasure = uom;

    if (value.effectiveFrom) request.effectiveFrom = value.effectiveFrom;
    if (value.effectiveTo) request.effectiveTo = value.effectiveTo;

    const metadata = value.metadata?.trim();
    if (metadata) request.metadata = metadata;

    try {
      const product = await firstValueFrom(this.productService.create(request));
      this.dialogRef.close(product);
      return;
    } catch (err: unknown) {
      const e = err as { error?: { message?: string }; message?: string };
      const message = e?.error?.message || e?.message || 'Failed to create product';
      this.error.set(message);
      return { kind: 'serverError', message };
    }
  }
}
