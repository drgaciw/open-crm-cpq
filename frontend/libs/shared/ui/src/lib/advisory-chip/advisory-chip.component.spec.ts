import { ComponentFixture, TestBed } from '@angular/core/testing';
import { JevSuggestion } from '@frontend/shared-models';
import { AdvisoryChipComponent } from './advisory-chip.component';
import { ADVISORY_CONFIDENCE_THRESHOLDS } from './advisory-thresholds';

const SUGGESTION: JevSuggestion = {
  value: '3',
  confidence: 0.82,
  probabilities: { '3': 0.82, '4': 0.18 },
  rubricVersion: 'lead-score-v1',
  model: 'typesafe/jev-1.13',
  advisory: true,
  computedAt: '2026-12-05T10:00:00Z',
};

describe('AdvisoryChipComponent', () => {
  let fixture: ComponentFixture<AdvisoryChipComponent>;
  let element: HTMLElement;

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [AdvisoryChipComponent] }).compileComponents();
    fixture = TestBed.createComponent(AdvisoryChipComponent);
    element = fixture.nativeElement as HTMLElement;
  });

  it('renders nothing without a suggestion', () => {
    fixture.detectChanges();
    expect(element.textContent?.trim()).toBe('');
  });

  it('shows the muted "AI advice off" chip when the area is not active', () => {
    fixture.componentRef.setInput('notActive', true);
    fixture.detectChanges();
    const chip = element.querySelector('[data-testid="advisory-chip-off"]');
    expect.soft(chip?.textContent).toContain('AI advice off');
    expect(element.querySelector('button')).toBeNull();
  });

  it('shows the labelled recommendation and confidence, and emits open on click', () => {
    fixture.componentRef.setInput('suggestion', SUGGESTION);
    fixture.componentRef.setInput('labels', { '3': 'Likely' });
    fixture.detectChanges();
    const opened: unknown[] = [];
    fixture.componentInstance.open.subscribe(() => opened.push(true));
    const chip = element.querySelector<HTMLButtonElement>('[data-testid="advisory-chip"]');
    expect.soft(chip?.textContent).toContain('Suggests: Likely');
    expect.soft(chip?.textContent).toContain('82%');
    expect.soft(chip?.getAttribute('aria-label')).toContain('Advisory, not a decision');
    expect.soft(chip?.classList).not.toContain('advisory-chip--muted');
    chip?.click();
    expect(opened).toHaveLength(1);
  });

  it('mutes a low-confidence advisory', () => {
    fixture.componentRef.setInput('suggestion', { ...SUGGESTION, confidence: 0.4 });
    fixture.detectChanges();
    const chip = element.querySelector('[data-testid="advisory-chip"]');
    expect.soft(chip?.classList).toContain('advisory-chip--muted');
    expect(chip?.textContent).toContain('Low confidence: 3');
  });

  it('shows the recorded decision', () => {
    fixture.componentRef.setInput('suggestion', SUGGESTION);
    fixture.componentRef.setInput('decision', 'OVERRIDDEN');
    fixture.detectChanges();
    expect(element.textContent).toContain('Overridden');
  });

  it('uses the configured threshold for its area', async () => {
    TestBed.resetTestingModule();
    await TestBed.configureTestingModule({
      imports: [AdvisoryChipComponent],
      providers: [{ provide: ADVISORY_CONFIDENCE_THRESHOLDS, useValue: { 'lead-score': 0.9 } }],
    }).compileComponents();
    const areaFixture = TestBed.createComponent(AdvisoryChipComponent);
    areaFixture.componentRef.setInput('suggestion', SUGGESTION);
    areaFixture.componentRef.setInput('area', 'lead-score');
    areaFixture.detectChanges();
    const chip = (areaFixture.nativeElement as HTMLElement).querySelector('[data-testid="advisory-chip"]');
    expect(chip?.classList).toContain('advisory-chip--muted');
  });
});
