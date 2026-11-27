import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  inject,
  signal,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { DatePipe } from '@angular/common';
import { NotificationService } from '@frontend/shared-data-access';
import {
  ConfirmDialogComponent,
  EmptyStateComponent,
  PageHeaderComponent,
} from '@frontend/shared-ui';
import { CatalogVersionDto } from '@frontend/shared-models';
import { CatalogVersionService } from '../catalog-version.service';

@Component({
  selector: 'cpq-catalog-versions',
  standalone: true,
  imports: [
    DatePipe,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatIconModule,
    MatProgressSpinnerModule,
    PageHeaderComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header
      title="Catalog Versions"
      subtitle="Publish and browse immutable catalog snapshots"
    >
      <nav breadcrumb aria-label="Breadcrumb">
        <a routerLink="/catalog">Back to Catalog</a>
      </nav>
      <div actions>
        <button
          mat-flat-button
          color="primary"
          type="button"
          [disabled]="publishing()"
          (click)="onPublish()"
        >
          <mat-icon>publish</mat-icon>
          Publish New Version
        </button>
      </div>
    </app-page-header>

    @if (error()) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>{{ error() }}</span>
        <button mat-button type="button" (click)="clearError()">Dismiss</button>
      </div>
    }

    @if (loading()) {
      <div class="loading-container">
        <mat-spinner diameter="48"></mat-spinner>
      </div>
    } @else if (!latestVersion() && !error()) {
      <app-empty-state
        icon="history"
        title="No versions published"
        message="Publish your first catalog version to create an immutable snapshot of all active and deprecated products."
        actionLabel="Publish Now"
        (action)="onPublish()"
      />
    } @else if (latestVersion(); as version) {
      <div class="version-card-container">
        <mat-card class="version-card">
          <mat-card-header>
            <mat-icon mat-card-avatar class="version-icon">verified</mat-icon>
            <mat-card-title>Latest Published Version</mat-card-title>
            <mat-card-subtitle>v{{ version.versionNumber }}</mat-card-subtitle>
          </mat-card-header>
          <mat-card-content>
            <div class="version-details">
              <div class="detail-row">
                <span class="detail-label">Version</span>
                <span class="detail-value">v{{ version.versionNumber }}</span>
              </div>
              <div class="detail-row">
                <span class="detail-label">Published At</span>
                <span class="detail-value">{{ version.publishedAt | date:'medium' }}</span>
              </div>
              <div class="detail-row">
                <span class="detail-label">Published By</span>
                <span class="detail-value">{{ version.publishedBy }}</span>
              </div>
              <div class="detail-row">
                <span class="detail-label">Products</span>
                <span class="detail-value product-count">
                  <mat-icon class="count-icon">inventory_2</mat-icon>
                  {{ version.productCount }} products
                </span>
              </div>
            </div>
          </mat-card-content>
          <mat-card-actions>
            <button mat-stroked-button type="button" disabled>
              <mat-icon>visibility</mat-icon>
              Browse Products ({{ version.productCount }})
            </button>
          </mat-card-actions>
        </mat-card>
      </div>
    }
  `,
  styles: [`
    .error-banner {
      display: flex;
      align-items: center;
      gap: 8px;
      margin: 0 32px 16px;
      padding: 12px 16px;
      border-radius: 8px;
      background: var(--crm-color-danger-container);
      color: var(--crm-color-danger);
    }

    .loading-container {
      display: flex;
      justify-content: center;
      padding: 64px 0;
    }

    .version-card-container {
      padding: 0 32px;
    }

    .version-card {
      max-width: 560px;
    }

    .version-icon {
      color: var(--crm-color-info);
      background: var(--crm-color-info-container);
      border-radius: 50%;
      width: 40px;
      height: 40px;
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 20px;
    }

    .version-details {
      display: flex;
      flex-direction: column;
      gap: 12px;
      margin-top: 8px;
    }

    .detail-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 4px 0;
      border-bottom: 1px solid var(--crm-color-line);
    }

    .detail-row:last-child {
      border-bottom: none;
    }

    .detail-label {
      font-size: 13px;
      color: var(--crm-color-muted);
      font-weight: 500;
    }

    .detail-value {
      font-size: 14px;
      color: var(--crm-color-ink);
      font-weight: 500;
    }

    .product-count {
      display: flex;
      align-items: center;
      gap: 4px;
    }

    .count-icon {
      font-size: 18px;
      width: 18px;
      height: 18px;
      color: var(--crm-color-info);
    }

    @media (max-width: 768px) {
      .error-banner {
        margin: 0 16px 16px;
      }

      .version-card-container {
        padding: 0 16px;
      }
    }
  `],
})
export class CatalogVersionsComponent implements OnInit {
  private readonly catalogVersionService = inject(CatalogVersionService);
  private readonly dialog = inject(MatDialog);
  private readonly notification = inject(NotificationService);
  private readonly router = inject(Router);

  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly latestVersion = signal<CatalogVersionDto | null>(null);
  readonly publishing = signal(false);

  ngOnInit(): void {
    this.loadLatest();
  }

  onPublish(): void {
    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '440px',
      data: {
        title: 'Publish New Version',
        message:
          'Publish a new catalog version? This will snapshot all active and deprecated products into an immutable version.',
        confirmText: 'Publish',
        confirmColor: 'primary',
      },
    });

    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed) {
        this.publish();
      }
    });
  }

  clearError(): void {
    this.error.set(null);
  }

  private loadLatest(): void {
    this.loading.set(true);
    this.error.set(null);
    this.catalogVersionService.getLatest().subscribe({
      next: (version) => {
        this.latestVersion.set(version);
        this.loading.set(false);
      },
      error: (err) => {
        // A 404 means no versions exist yet, which is not an error
        if (err?.status === 404) {
          this.latestVersion.set(null);
        } else {
          this.error.set(
            err?.error?.message ?? err?.message ?? 'Failed to load latest version',
          );
        }
        this.loading.set(false);
      },
    });
  }

  private publish(): void {
    this.publishing.set(true);
    this.error.set(null);
    this.catalogVersionService.publish().subscribe({
      next: (version) => {
        this.latestVersion.set(version);
        this.publishing.set(false);
        this.notification.success(
          `Catalog version v${version.versionNumber} published successfully`,
        );
      },
      error: (err) => {
        this.publishing.set(false);
        this.error.set(
          err?.error?.message ?? err?.message ?? 'Failed to publish version',
        );
      },
    });
  }
}
