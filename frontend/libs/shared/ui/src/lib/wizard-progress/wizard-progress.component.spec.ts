import { TestBed } from '@angular/core/testing';
import { WizardProgressComponent, type WizardProgress } from './wizard-progress.component';

describe('WizardProgressComponent', () => {
  it('announces progress and only reports completion after the last blocker clears', () => {
    const fixture = TestBed.createComponent(WizardProgressComponent);
    const host = fixture.nativeElement as HTMLElement;
    const render = (progress: WizardProgress) => {
      fixture.componentRef.setInput('progress', progress);
      fixture.detectChanges();
    };

    render({ step: 2, total: 3, label: 'Review', percent: 50 });
    expect(host.getAttribute('data-state')).toBe('active');
    const status = host.querySelector('[role="status"]');
    expect(status?.getAttribute('aria-atomic')).toBe('true');
    expect(host.querySelector('[role="progressbar"]')?.getAttribute('aria-valuetext'))
      .toBe('Step 2 of 3 — Review, 50% complete');

    const finalStep = { step: 3, total: 3, label: 'Finish', percent: 100 };
    render({ ...finalStep, notice: 'Blocked' });
    expect(host.getAttribute('data-state')).toBe('blocked');
    expect(status?.textContent).toContain('Blocked');
    expect(host.querySelector('[role="progressbar"]')).toBeNull();

    render(finalStep);
    expect(host.getAttribute('data-state')).toBe('complete');
    expect(status?.textContent).toContain('100% complete');
    expect(host.querySelector('[role="progressbar"]')?.getAttribute('aria-valuenow')).toBe('100');
  });

  it('keeps unsuccessful terminal states distinct from completion', () => {
    const fixture = TestBed.createComponent(WizardProgressComponent);
    const host = fixture.nativeElement as HTMLElement;
    for (const closed of ['Quote cancelled', 'Quote expired']) {
      fixture.componentRef.setInput('progress', { closed });
      fixture.detectChanges();
      expect(host.getAttribute('data-state')).toBe('closed');
      expect(host.textContent).toContain(closed);
      expect(host.textContent).toContain('Incomplete');
      expect(host.querySelector('[role="progressbar"]')).toBeNull();
    }
  });
});
