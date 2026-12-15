import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { CdkTextareaAutosize } from '@angular/cdk/text-field';
import { MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { LoseReasonDialogComponent } from './lose-reason-dialog.component';

describe('LoseReasonDialogComponent (H-CRM-017)', () => {
  let close: ReturnType<typeof vi.fn>;
  let fixture: ComponentFixture<LoseReasonDialogComponent>;
  let component: LoseReasonDialogComponent;

  beforeEach(async () => {
    close = vi.fn();
    await TestBed.configureTestingModule({
      imports: [LoseReasonDialogComponent],
      providers: [provideNoopAnimations(), { provide: MatDialogRef, useValue: { close } }],
    }).compileComponents();
    fixture = TestBed.createComponent(LoseReasonDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('rejects a whitespace-only reason', () => {
    component.form.setValue({ reason: '   \n ' });
    expect(component.form.valid).toBe(false);
    expect(component.form.get('reason')?.hasError('required')).toBe(true);
    component.onSubmit();
    expect(close).not.toHaveBeenCalled();
  });

  it('closes with the trimmed reason', () => {
    component.form.setValue({ reason: '  Went with a competitor  ' });
    component.onSubmit();
    expect(close).toHaveBeenCalledWith('Went with a competitor');
  });

  it('allows the dialog content to shrink with the viewport-sized pane', () => {
    const host = fixture.nativeElement as HTMLElement;
    const content = host.querySelector('mat-dialog-content');
    assert.exists(content);
    expect(getComputedStyle(content).minWidth).toBe('0px');
  });

  it('applies cdkTextareaAutosize with min/max rows to the reason textarea', () => {
    const textareaDe = fixture.debugElement.query(By.directive(CdkTextareaAutosize));
    expect(textareaDe).toBeTruthy();
    const autosize = textareaDe.injector.get(CdkTextareaAutosize);
    expect(autosize.minRows).toBe(3);
    expect(autosize.maxRows).toBe(8);
  });
});
