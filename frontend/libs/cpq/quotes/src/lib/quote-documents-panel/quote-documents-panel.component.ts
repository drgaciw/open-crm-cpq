import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import {
  DOCUMENT_TYPES,
  DOCUMENT_TYPE_LABELS,
  DocumentType,
  QuoteDocumentDto,
} from '@frontend/shared-models';
import { QuoteService } from '../quote.service';

function httpErrorMessage(err: unknown): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || 'An error occurred';
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

function triggerBlobDownload(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = fileName;
  anchor.rel = 'noopener';
  anchor.click();
  URL.revokeObjectURL(url);
}

@Component({
  selector: 'cpq-quote-documents-panel',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatProgressSpinnerModule,
    MatSelectModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="docs-card">
      <mat-card-header>
        <mat-card-title>Documents</mat-card-title>
      </mat-card-header>
      <mat-card-content>
        @if (error(); as err) {
          <div class="error-banner" role="alert">
            <mat-icon>error_outline</mat-icon>
            <span>{{ err }}</span>
            <button mat-button type="button" (click)="clearError()">Dismiss</button>
          </div>
        }

        <form class="generate-row" [formGroup]="generateForm" (ngSubmit)="onGenerate()">
          <mat-form-field appearance="outline">
            <mat-label>Document type</mat-label>
            <mat-select formControlName="type">
              @for (t of documentTypes; track t) {
                <mat-option [value]="t">{{ typeLabel(t) }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <button
            mat-stroked-button
            color="primary"
            type="submit"
            [disabled]="busy() || quoteId() === null || quoteId() === undefined"
          >
            <mat-icon>picture_as_pdf</mat-icon>
            Generate
          </button>
        </form>

        @if (loading()) {
          <div class="loading" role="status" aria-live="polite">
            <mat-spinner diameter="32" />
          </div>
        } @else if (listReadConfirmed() && documents().length === 0) {
          <p class="empty-docs">No documents generated yet.</p>
        } @else if (documents().length > 0) {
          <div class="doc-table" role="table">
            <div class="doc-row doc-head" role="row">
              <span role="columnheader">Type</span>
              <span role="columnheader">File</span>
              <span role="columnheader">Size</span>
              <span role="columnheader">Created</span>
              <span role="columnheader">Actions</span>
            </div>
            @for (doc of documents(); track doc.id) {
              <div class="doc-row" role="row">
                <span role="cell">{{ typeLabel(doc.documentType) }}</span>
                <span role="cell">{{ doc.fileName || 'document.pdf' }}</span>
                <span role="cell">{{ formatSize(doc.fileSize) }}</span>
                <span role="cell">{{ doc.createdAt || '—' }}</span>
                <span role="cell">
                  <button
                    mat-button
                    color="primary"
                    type="button"
                    (click)="onDownload(doc)"
                    [disabled]="busy()"
                  >
                    <mat-icon>download</mat-icon>
                    Download
                  </button>
                </span>
              </div>
            }
          </div>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: [
    `
      .docs-card {
        margin-top: 0;
      }

      .error-banner {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        margin-bottom: var(--crm-space-md, 12px);
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }

      .generate-row {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-md, 12px);
        align-items: flex-start;
        margin-top: var(--crm-space-sm, 8px);
        margin-bottom: var(--crm-space-sm, 8px);
      }

      .generate-row mat-form-field {
        min-width: 200px;
      }

      .loading {
        display: flex;
        justify-content: center;
        padding: var(--crm-space-xl, 24px);
      }

      .empty-docs {
        margin: var(--crm-space-md, 12px) 0 0;
        color: var(--crm-color-muted, #5c5c5c);
      }

      .doc-table {
        margin-top: var(--crm-space-md, 12px);
        display: flex;
        flex-direction: column;
      }

      .doc-row {
        display: grid;
        grid-template-columns: 1.2fr 1.6fr 0.8fr 1.4fr 1fr;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
        min-height: 36px;
        padding: 0 var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-ink, #181818);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }

      /* Table header band per §5.4: 32px, neutral-container fill, 12px / 600 muted. */
      .doc-head {
        min-height: 32px;
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-muted, #5c5c5c);
        background: var(--crm-color-neutral-container, #f3f3f3);
      }

      @media (max-width: 767.98px) {
        .doc-row {
          grid-template-columns: 1fr 1fr;
        }
      }
    `,
  ],
})
export class QuoteDocumentsPanelComponent {
  private readonly quoteService = inject(QuoteService);
  private readonly fb = inject(FormBuilder);

  /** Quote id from parent detail route. */
  readonly quoteId = input<number | null>(null);

  readonly documentTypes = DOCUMENT_TYPES;
  readonly documents = signal<QuoteDocumentDto[]>([]);
  protected readonly listReadConfirmed = signal(false);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  readonly generateForm = this.fb.nonNullable.group({
    type: ['PROPOSAL' as DocumentType],
  });

  private readonly loadOnQuoteId = effect(() => {
    const _id = this.quoteId();
    untracked(() => this.reload());
  });

  typeLabel(type: DocumentType): string {
    return DOCUMENT_TYPE_LABELS[type] ?? type;
  }

  formatSize(bytes?: number): string {
    if (bytes == null || !Number.isFinite(bytes)) {
      return '—';
    }
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  clearError(): void {
    this.error.set(null);
  }

  onGenerate(): void {
    const id = this.quoteId();
    if (id == null || this.busy()) {
      return;
    }
    const type = this.generateForm.controls.type.value;
    this.busy.set(true);
    this.error.set(null);
    this.quoteService.generateDocuments(id, type).subscribe({
      next: () => {
        this.busy.set(false);
        this.reload();
      },
      error: (err) => {
        this.busy.set(false);
        this.error.set(httpErrorMessage(err));
      },
    });
  }

  onDownload(doc: QuoteDocumentDto): void {
    const id = this.quoteId();
    if (id == null || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.quoteService.downloadDocument(id, doc.id).subscribe({
      next: (blob) => {
        triggerBlobDownload(blob, doc.fileName || 'document.pdf');
        this.busy.set(false);
      },
      error: (err) => {
        this.busy.set(false);
        this.error.set(httpErrorMessage(err));
      },
    });
  }

  private reload(): void {
    this.listReadConfirmed.set(false);
    const id = this.quoteId();
    if (id == null) {
      this.documents.set([]);
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.quoteService.listDocuments(id).subscribe({
      next: (docs) => {
        this.documents.set(docs ?? []);
        this.listReadConfirmed.set(true);
        this.loading.set(false);
      },
      error: (err) => {
        this.listReadConfirmed.set(false);
        this.loading.set(false);
        this.documents.set([]);
        this.error.set(httpErrorMessage(err));
      },
    });
  }
}
