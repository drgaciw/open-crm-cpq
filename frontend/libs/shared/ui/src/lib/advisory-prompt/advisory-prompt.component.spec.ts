import { ComponentFixture, TestBed } from '@angular/core/testing';
import { JevSuggestion } from '@frontend/shared-models';
import { AdvisoryPromptComponent } from './advisory-prompt.component';

const SUGGESTION: JevSuggestion = {
  value: 'VP_SALES', confidence: 0.81, probabilities: { VP_SALES: 0.81, MANAGER: 0.19 },
  rubricVersion: 'tier-v1', model: 'typesafe/jev-1.13', advisory: true, computedAt: '2026-12-05T10:00:00Z',
};

describe('AdvisoryPromptComponent', () => {
  let fixture: ComponentFixture<AdvisoryPromptComponent>;
  let element: HTMLElement;
  const button = (name: string) =>
    Array.from(element.querySelectorAll('button')).find((item) => item.textContent?.trim() === name);

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [AdvisoryPromptComponent] }).compileComponents();
    fixture = TestBed.createComponent(AdvisoryPromptComponent);
    element = fixture.nativeElement as HTMLElement;
  });

  it('renders nothing without a suggestion', () => {
    fixture.detectChanges();
    expect(element.querySelector('[data-testid="advisory-prompt"]')).toBeNull();
  });

  it('shows the advisory with its label and emits proceed or revise', () => {
    fixture.componentRef.setInput('suggestion', SUGGESTION);
    fixture.componentRef.setInput('labels', { VP_SALES: 'Sales VP' });
    fixture.componentRef.setInput('message', 'You have not reviewed the approval tier advisory.');
    fixture.componentRef.setInput('proceedLabel', 'Submit anyway');
    fixture.detectChanges();
    const events: string[] = [];
    fixture.componentInstance.proceed.subscribe(() => events.push('proceed'));
    fixture.componentInstance.revise.subscribe(() => events.push('revise'));

    const prompt = element.querySelector('[data-testid="advisory-prompt"]');
    expect.soft(prompt?.getAttribute('role')).toBe('alert');
    expect.soft(prompt?.textContent).toContain('Jev suggests Sales VP (81% confidence)');
    expect.soft(prompt?.textContent).toContain('Advisory, not a decision.');
    button('Review advisory')?.click();
    button('Submit anyway')?.click();
    expect(events).toEqual(['revise', 'proceed']);
  });
});
