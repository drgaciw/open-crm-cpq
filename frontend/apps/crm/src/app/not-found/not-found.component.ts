import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { filter, map } from 'rxjs';

@Component({
  selector: 'app-not-found',
  standalone: true,
  imports: [RouterLink, MatButtonModule, MatCardModule, MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="not-found-page" aria-labelledby="not-found-heading">
      <mat-card class="not-found-card">
        <mat-card-content class="not-found-content">
          <mat-icon class="not-found-icon" aria-hidden="true">explore_off</mat-icon>
          <h1 id="not-found-heading" class="not-found-heading">Page not found</h1>
          <p class="not-found-message">
            No workspace view matches
            <code class="not-found-path">{{ requestedPath() }}</code>.
          </p>
          <div class="not-found-actions">
            <a mat-raised-button color="primary" routerLink="/dashboard">
              <mat-icon aria-hidden="true">dashboard</mat-icon>
              Go to Dashboard
            </a>
            <a mat-stroked-button routerLink="/deals">
              <mat-icon aria-hidden="true">trending_up</mat-icon>
              View Opportunities
            </a>
          </div>
        </mat-card-content>
      </mat-card>
    </section>
  `,
  styles: `
    .not-found-page {
      display: flex;
      justify-content: center;
      padding: var(--crm-space-xl) var(--crm-space-md);
    }
    .not-found-card {
      width: 100%;
      max-width: 560px;
      background: var(--crm-color-surface);
      border: 1px solid var(--crm-color-line);
      border-radius: var(--crm-radius-md);
    }
    .not-found-content {
      display: flex;
      flex-direction: column;
      align-items: center;
      text-align: center;
      gap: var(--crm-space-md);
      padding: var(--crm-space-lg);
    }
    .not-found-icon {
      font-size: 48px;
      width: 48px;
      height: 48px;
      color: var(--crm-color-empty);
    }
    .not-found-heading {
      margin: 0;
      font-size: 1.5rem;
      font-weight: 600;
      color: var(--crm-color-ink);
    }
    .not-found-message {
      margin: 0;
      color: var(--crm-color-muted);
      line-height: 1.5;
    }
    .not-found-path {
      padding: 2px var(--crm-space-xs);
      border-radius: var(--crm-radius-sm);
      background: var(--crm-color-track);
      color: var(--crm-color-ink);
      word-break: break-word;
    }
    .not-found-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: var(--crm-space-sm);
      margin-top: var(--crm-space-xs);
    }
    .not-found-actions a:focus-visible {
      outline: 3px solid var(--crm-focus-ring);
      outline-offset: 2px;
    }
  `,
})
export class NotFoundComponent {
  private readonly router = inject(Router);

  readonly requestedPath = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map((event) => event.urlAfterRedirects),
    ),
    { initialValue: this.router.url },
  );
}
