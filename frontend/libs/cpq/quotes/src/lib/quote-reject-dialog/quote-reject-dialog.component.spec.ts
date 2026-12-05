import { TestBed } from '@angular/core/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { QuoteRejectDialogComponent } from './quote-reject-dialog.component';

describe('QuoteRejectDialogComponent (H-CPQ-Q-005)', () => {
  let close: ReturnType<typeof vi.fn>;
  let component: QuoteRejectDialogComponent;

  beforeEach(async () => {
    close = vi.fn();
    await TestBed.configureTestingModule({
      imports: [QuoteRejectDialogComponent],
      providers: [provideNoopAnimations(), { provide: MatDialogRef, useValue: { close } }],
    }).compileComponents();
    component = TestBed.createComponent(QuoteRejectDialogComponent).componentInstance;
  });

  it('closes with the trimmed optional reason', () => {
    component.form.setValue({ reason: '  No budget  ' });
    component.onSubmit();
    expect(close).toHaveBeenCalledWith({ reason: 'No budget' });
  });

  it('allows rejecting without a reason', () => {
    component.form.setValue({ reason: '   ' });
    component.onSubmit();
    expect(close).toHaveBeenCalledWith({ reason: '' });
  });

  it('uses the shared dialog-form pattern with a destructive primary action (contract §5.12)', () => {
    const fixture = TestBed.createComponent(QuoteRejectDialogComponent);
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelector('form.crm-dialog-form')).toBeTruthy();
    const actions = host.querySelector('mat-dialog-actions.crm-dialog-actions');
    const [cancel, primary] = Array.from(actions?.querySelectorAll('button') ?? []);
    expect(cancel.hasAttribute('mat-button')).toBe(true);
    expect(primary.hasAttribute('mat-flat-button')).toBe(true);
    expect(primary.getAttribute('color')).toBe('warn');
    expect(primary.textContent?.trim()).toBe('Reject');
  });
});
