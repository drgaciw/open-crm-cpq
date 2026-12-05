import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CRM_STATUS_TONES } from '@frontend/shared-models';
import { StatusBadgeComponent, StatusType } from './status-badge.component';

describe('StatusBadgeComponent (SLDS 2 pill)', () => {
  let fixture: ComponentFixture<StatusBadgeComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [StatusBadgeComponent] }).compileComponents();
    fixture = TestBed.createComponent(StatusBadgeComponent);
  });

  function render(status: string, type: StatusType): HTMLElement {
    fixture.componentRef.setInput('status', status);
    fixture.componentRef.setInput('type', type);
    fixture.detectChanges();
    return fixture.nativeElement.querySelector('.status-badge') as HTMLElement;
  }

  it.each([
    ['lead', 'NEW', 'New'],
    ['lead', 'UNQUALIFIED', 'Unqualified'],
    ['deal', 'NEEDS_ANALYSIS', 'Needs Analysis'],
    ['deal', 'WON', 'Won'],
    ['quote', 'PENDING_APPROVAL', 'Pending Approval'],
    ['quote', 'IN_REVIEW', 'In Review'],
    ['product', 'DEPRECATED', 'Deprecated'],
    ['product', 'ACTIVE', 'Active'],
  ] as const)('renders %s status %s as a pill labelled "%s"', (type, status, label) => {
    const badge = render(status, type);

    expect(badge.classList).toContain('status-badge--pill');
    expect(badge.textContent?.trim()).toBe(label);
  });

  it('humanizes an unknown status instead of showing the raw enum', () => {
    const badge = render('ON_HOLD', 'deal');

    expect(badge.textContent?.trim()).toBe('On Hold');
    expect(badge.getAttribute('data-tone')).toBe('muted');
  });

  it('fills the pill with the tone container and keeps ink-colored text', () => {
    const badge = render('CONVERTED', 'lead');

    expect(badge.getAttribute('data-tone')).toBe('success');
    expect(badge.style.getPropertyValue('--crm-status-badge-fill')).toBe(CRM_STATUS_TONES.success.container);
    expect(badge.style.getPropertyValue('--crm-status-badge-tone')).toBe(CRM_STATUS_TONES.success.ink);
  });

  it('keeps the mat-chip host that browser UAT locates the detail status chip by', () => {
    const badge = render('NEW', 'lead');

    expect(badge.tagName.toLowerCase()).toBe('mat-chip');
  });
});
