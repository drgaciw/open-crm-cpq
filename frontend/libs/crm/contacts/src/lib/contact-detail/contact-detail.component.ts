import { Component, effect, inject, input, untracked, ChangeDetectionStrategy } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatChipsModule } from '@angular/material/chips';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { CopyButtonComponent, PageHeaderComponent } from '@frontend/shared-ui';
import { ContactService } from '../contact.service';

@Component({
  selector: 'app-contact-detail',
  standalone: true,
  imports: [RouterLink, MatCardModule, MatButtonModule, MatIconModule, MatChipsModule, MatProgressSpinnerModule, CopyButtonComponent, PageHeaderComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (service.loading()) {
      <div class="loading" role="status" aria-live="polite"><mat-spinner diameter="40" aria-label="Loading contact"></mat-spinner></div>
    } @else if (service.error(); as err) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>{{ err }}</span>
        <button mat-button type="button" (click)="clearError()">Dismiss</button>
        <button mat-button type="button" (click)="retry()">Retry</button>
      </div>
    } @else if (service.selectedContact(); as contact) {
      <app-page-header
        variant="record"
        objectLabel="Contact"
        icon="contact_page"
        iconTone="accent"
        [title]="contact.firstName + ' ' + contact.lastName"
      >
        <div actions class="header-actions">
          <button mat-icon-button type="button" (click)="goBack()" aria-label="Go back to contacts"><mat-icon>arrow_back</mat-icon></button>
          <button mat-stroked-button type="button" (click)="onEdit()"><mat-icon>edit</mat-icon> Edit</button>
          <button mat-stroked-button color="warn" type="button" (click)="onDelete()"><mat-icon>delete</mat-icon> Delete</button>
        </div>
        <div highlights class="record-highlights">
          <div class="highlight">
            <span class="highlight-label">Title</span>
            <span class="highlight-value">{{ contact.jobTitle || '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Account</span>
            <span class="highlight-value">
              @if (contact.organizationId && contact.organizationName) {
                <a [routerLink]="['/organizations', contact.organizationId]">{{ contact.organizationName }}</a>
              } @else {
                —
              }
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Email</span>
            <span class="highlight-value">
              @if (contact.email) {
                <a [href]="'mailto:' + contact.email">{{ contact.email }}</a>
              } @else {
                —
              }
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Phone</span>
            <span class="highlight-value">{{ contact.phone || '—' }}</span>
          </div>
        </div>
      </app-page-header>

      <div class="detail-grid">
        <mat-card>
          <mat-card-header><mat-card-title>Contact Information</mat-card-title></mat-card-header>
          <mat-card-content>
            <div class="info-grid">
              <div class="info-item">
                <span class="label">Email</span>
                <span class="value value-with-copy">
                  <span>{{ contact.email || '—' }}</span>
                  @if (contact.email) {
                    <app-copy-button [value]="contact.email" label="email" />
                  }
                </span>
              </div>
              <div class="info-item">
                <span class="label">Phone</span>
                <span class="value value-with-copy">
                  <span>{{ contact.phone || '—' }}</span>
                  @if (contact.phone) {
                    <app-copy-button [value]="contact.phone" label="phone" />
                  }
                </span>
              </div>
              <div class="info-item"><span class="label">Department</span><span class="value">{{ contact.department || '—' }}</span></div>
            </div>
          </mat-card-content>
        </mat-card>

        @if (contact.organizationId && contact.organizationName) {
          <mat-card>
            <mat-card-header><mat-card-title>Organization</mat-card-title></mat-card-header>
            <mat-card-content>
              <div class="org-link">
                <mat-icon>business</mat-icon>
                <a [routerLink]="['/organizations', contact.organizationId]" class="link">
                  {{ contact.organizationName }}
                </a>
              </div>
            </mat-card-content>
          </mat-card>
        }

        @if (contact.notes) {
          <mat-card class="full-width">
            <mat-card-header><mat-card-title>Notes</mat-card-title></mat-card-header>
            <mat-card-content><p>{{ contact.notes }}</p></mat-card-content>
          </mat-card>
        }
      </div>
    }
  `,
  styles: [`
    .loading { display: flex; justify-content: center; padding: var(--crm-space-xxl, 32px); }
    .error-banner {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
      margin: 0 0 var(--crm-space-lg, 16px);
      padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-danger-container, #feded8);
      color: var(--crm-color-danger, #ba0517);
    }
    .error-banner > span { overflow-wrap: anywhere; }
    .record-highlights { display: contents; }
    .detail-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(350px, 100%), 1fr));
      gap: var(--crm-space-lg, 16px);
      overflow-wrap: anywhere;
    }
    .detail-grid mat-card {
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
    }
    .detail-grid mat-card-title {
      font-size: 0.875rem;
      font-weight: 600;
      line-height: 1.4;
      color: var(--crm-color-ink, #181818);
    }
    .full-width { grid-column: 1 / -1; }
    .info-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--crm-space-md, 12px) var(--crm-space-xl, 24px);
      padding: var(--crm-space-sm, 8px) 0;
    }
    .info-item {
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-xxs, 2px);
      min-width: 0;
      padding-bottom: var(--crm-space-xs, 4px);
      border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
    }
    .label { font-size: 0.75rem; line-height: 1.25; color: var(--crm-color-muted, #5c5c5c); }
    .value { font-size: 0.875rem; color: var(--crm-color-ink, #181818); }
    .value-with-copy { display: inline-flex; align-items: center; gap: var(--crm-space-xs, 4px); }
    .org-link { display: flex; align-items: center; gap: var(--crm-space-sm, 8px); padding: var(--crm-space-sm, 8px) 0; }
    .org-link mat-icon { color: var(--crm-color-weak, #747474); }
    .link { color: var(--crm-color-brand, #066afe); text-decoration: none; }
    .link:hover { text-decoration: underline; }
    @media (max-width: 600px) {
      .info-grid { grid-template-columns: minmax(0, 1fr); }
    }
  `],
})
export class ContactDetailComponent {
  readonly service = inject(ContactService);
  private readonly router = inject(Router);
  id = input.required<string>();

  constructor() {
    effect(() => {
      const recordId = Number(this.id());
      untracked(() => this.service.getById(recordId));
    });
  }

  clearError(): void {
    this.service.error.set(null);
  }

  retry(): void {
    this.service.getById(Number(this.id()));
  }

  goBack(): void { this.router.navigate(['/contacts']); }
  onEdit(): void { this.router.navigate(['/contacts', this.id(), 'edit']); }
  onDelete(): void {
    const c = this.service.selectedContact();
    if (c && confirm(`Delete "${c.firstName} ${c.lastName}"?`)) {
      this.service.delete(c.id).subscribe(() => this.router.navigate(['/contacts']));
    }
  }
}
