import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { of, throwError } from 'rxjs';
import { NotificationService } from '@frontend/shared-data-access';
import { CatalogVersionDto } from '@frontend/shared-models';
import { CatalogVersionsComponent } from './catalog-versions.component';
import { CatalogVersionService } from '../catalog-version.service';

const MOCK_VERSION: CatalogVersionDto = {
  versionId: 'v-001',
  versionNumber: 12,
  tenantId: 'tenant-1',
  publishedAt: '2025-06-15T10:30:00Z',
  publishedBy: 'admin@example.com',
  productCount: 42,
};

describe('CatalogVersionsComponent', () => {
  let fixture: ComponentFixture<CatalogVersionsComponent>;
  let component: CatalogVersionsComponent;
  let getLatestSpy: ReturnType<typeof vi.fn>;
  let publishSpy: ReturnType<typeof vi.fn>;
  let dialogOpenSpy: ReturnType<typeof vi.fn>;
  let notificationSuccessSpy: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    getLatestSpy = vi.fn().mockReturnValue(of(MOCK_VERSION));
    publishSpy = vi.fn().mockReturnValue(
      of({ ...MOCK_VERSION, versionNumber: 13, versionId: 'v-002' }),
    );
    dialogOpenSpy = vi.fn().mockReturnValue({
      afterClosed: () => of(true),
    });
    notificationSuccessSpy = vi.fn();

    await TestBed.configureTestingModule({
      imports: [CatalogVersionsComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        {
          provide: CatalogVersionService,
          useValue: {
            getLatest: getLatestSpy,
            publish: publishSpy,
          },
        },
        {
          provide: NotificationService,
          useValue: { success: notificationSuccessSpy },
        },
        { provide: MatDialog, useValue: { open: dialogOpenSpy } },
      ],
    }).compileComponents();
  });

  function createComponent(): void {
    fixture = TestBed.createComponent(CatalogVersionsComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  it('renders loading state while fetching latest version', () => {
    // Make getLatest never complete so loading stays true
    getLatestSpy.mockReturnValue(new (of(MOCK_VERSION).constructor as any)(() => {}));
    // Use a subject-like observable that never emits
    const { Subject } = require('rxjs');
    const subject = new Subject();
    getLatestSpy.mockReturnValue(subject.asObservable());

    createComponent();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('mat-spinner')).toBeTruthy();
    expect(el.querySelector('.version-card')).toBeNull();
  });

  it('renders latest version card with version number, date, and product count', () => {
    createComponent();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('v12');
    expect(el.textContent).toContain('42 products');
    expect(el.textContent).toContain('admin@example.com');
    expect(el.querySelector('.version-card')).toBeTruthy();
    expect(el.querySelector('mat-spinner')).toBeNull();
  });

  it('shows empty state when no versions published (404 response)', () => {
    getLatestSpy.mockReturnValue(
      throwError(() => ({ status: 404, message: 'Not Found' })),
    );

    createComponent();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('app-empty-state')).toBeTruthy();
    expect(el.textContent).toContain('No versions published');
    expect(el.querySelector('.version-card')).toBeNull();
    // Should NOT show error banner for 404
    expect(el.querySelector('[role="alert"]')).toBeNull();
  });

  it('publish button opens confirm dialog and calls service.publish() on confirm', () => {
    createComponent();

    component.onPublish();

    expect(dialogOpenSpy).toHaveBeenCalledWith(
      expect.any(Function),
      expect.objectContaining({
        width: '440px',
        data: expect.objectContaining({
          title: 'Publish New Version',
          confirmText: 'Publish',
        }),
      }),
    );
    expect(publishSpy).toHaveBeenCalled();
    expect(notificationSuccessSpy).toHaveBeenCalledWith(
      'Catalog version v13 published successfully',
    );
  });

  it('does not call publish when dialog is cancelled', () => {
    dialogOpenSpy.mockReturnValue({
      afterClosed: () => of(false),
    });

    createComponent();
    component.onPublish();

    expect(publishSpy).not.toHaveBeenCalled();
  });

  it('shows error banner on API failure', () => {
    getLatestSpy.mockReturnValue(
      throwError(() => ({
        status: 500,
        message: 'Internal Server Error',
        error: { message: 'Service unavailable' },
      })),
    );

    createComponent();

    const el = fixture.nativeElement as HTMLElement;
    const alert = el.querySelector('[role="alert"]');
    expect(alert).toBeTruthy();
    expect(alert?.textContent).toContain('Service unavailable');
  });

  it('clears error on dismiss', () => {
    getLatestSpy.mockReturnValue(
      throwError(() => ({
        status: 500,
        error: { message: 'Service unavailable' },
      })),
    );

    createComponent();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[role="alert"]')).toBeTruthy();

    component.clearError();
    fixture.detectChanges();

    expect(el.querySelector('[role="alert"]')).toBeNull();
  });

  it('shows error banner when publish fails', () => {
    createComponent();

    publishSpy.mockReturnValue(
      throwError(() => ({
        status: 500,
        error: { message: 'Publish failed' },
      })),
    );

    component.onPublish();
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[role="alert"]')?.textContent).toContain(
      'Publish failed',
    );
  });
});
