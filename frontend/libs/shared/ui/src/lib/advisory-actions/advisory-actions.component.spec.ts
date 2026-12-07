import { ComponentFixture, TestBed } from '@angular/core/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { AdvisoryDecision } from '@frontend/shared-models';
import { AdvisoryActionsComponent } from './advisory-actions.component';

describe('AdvisoryActionsComponent', () => {
  let fixture: ComponentFixture<AdvisoryActionsComponent>;
  let element: HTMLElement;
  let decisions: AdvisoryDecision[];

  const button = (name: string) =>
    Array.from(element.querySelectorAll('button')).find((item) => item.textContent?.trim() === name);

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdvisoryActionsComponent, NoopAnimationsModule],
    }).compileComponents();
    fixture = TestBed.createComponent(AdvisoryActionsComponent);
    element = fixture.nativeElement as HTMLElement;
    decisions = [];
    fixture.componentInstance.decided.subscribe((decision) => decisions.push(decision));
    fixture.detectChanges();
  });

  it('emits accept and dismiss', () => {
    button('Accept')?.click();
    button('Dismiss')?.click();
    expect(decisions).toEqual([{ outcome: 'ACCEPTED' }, { outcome: 'DISMISSED' }]);
  });

  it('asks for a reason before recording an override', async () => {
    button('Override')?.click();
    fixture.detectChanges();
    const confirm = button('Record override');
    expect.soft(confirm?.disabled).toBe(true);

    const reason = element.querySelector<HTMLInputElement>('[data-testid="advisory-override-reason"]');
    if (!reason) throw new Error('reason input missing');
    reason.value = ' Strategic account ';
    reason.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect.soft(button('Record override')?.disabled).toBe(false);
    button('Record override')?.click();
    expect(decisions).toEqual([{ outcome: 'OVERRIDDEN', reason: 'Strategic account' }]);
  });

  it('cancels an override without emitting', () => {
    button('Override')?.click();
    fixture.detectChanges();
    button('Cancel')?.click();
    fixture.detectChanges();
    expect.soft(decisions).toEqual([]);
    expect(button('Accept')).toBeTruthy();
  });

  it('shows the recorded decision instead of the buttons', () => {
    fixture.componentRef.setInput('recorded', 'OVERRIDDEN');
    fixture.componentRef.setInput('recordedReason', 'Strategic account');
    fixture.detectChanges();
    const recorded = element.querySelector('[data-testid="advisory-recorded"]');
    expect.soft(recorded?.textContent).toContain('You overrode this advisory');
    expect.soft(recorded?.textContent).toContain('Strategic account');
    expect(button('Accept')).toBeUndefined();
  });
});
