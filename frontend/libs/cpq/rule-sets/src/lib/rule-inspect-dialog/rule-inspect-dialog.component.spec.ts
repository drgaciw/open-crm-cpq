import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { RuleLibraryEntryDto } from '@frontend/shared-models';
import { RuleInspectDialogComponent } from './rule-inspect-dialog.component';

const REVIEWED: RuleLibraryEntryDto = {
  id: 1,
  name: 'Named Seat Volume Discount',
  status: 'ACTIVE',
  ruleSetId: 4,
  ruleSetName: 'Core Pricing Rules',
  rulesInSet: 11,
  activeRulesInSet: 11,
  readyRulesInSet: 11,
  readiness: 'READY',
  readinessReason:
    'Stored status is ACTIVE and the rule set is active and in effect, so pricing can load this rule.',
  conditions: ['Product type', 'Quantity', 'Term length'],
  summaryReviewed: true,
  templateId: 'rule-001',
  reviewedSummary: 'Named-seat SaaS lines with a term of at least 12 months get a quantity tier discount.',
  tierEffects: ['Quantity 1000 or more: 18% discount'],
};

const CUSTOM: RuleLibraryEntryDto = {
  ...REVIEWED,
  id: 2,
  name: 'Custom margin tweak',
  status: 'ACTIVE',
  readiness: 'NOT_READY',
  readinessReason:
    'Stored status is ACTIVE, but rule set "Legacy" is DRAFT, so pricing will not load this rule.',
  conditions: [],
  conditionNote: 'No stored condition group.',
  summaryReviewed: false,
  templateId: undefined,
  reviewedSummary: undefined,
  tierEffects: [],
  customDrlNote:
    'This rule text is not a reviewed seed template. Conditions are shown only from the stored condition group. Custom DRL is not interpreted.',
};

describe('RuleInspectDialogComponent', () => {
  async function setup(entry: RuleLibraryEntryDto) {
    const close = vi.fn();
    await TestBed.configureTestingModule({
      imports: [RuleInspectDialogComponent],
      providers: [
        provideNoopAnimations(),
        { provide: MAT_DIALOG_DATA, useValue: { entry } },
        { provide: MatDialogRef, useValue: { close } },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(RuleInspectDialogComponent);
    fixture.detectChanges();
    return { fixture, close };
  }

  afterEach(() => {
    TestBed.resetTestingModule();
  });

  it('shows the runtime blocker, ownership, scope and date window', async () => {
    const { fixture } = await setup({
      ...REVIEWED, readiness: 'NOT_READY', readinessReason: 'Line pricing is off.',
      owner: 'Pricing Operations', stage: 'LINE', applicability: ['SAAS_SEAT_NAMED'],
      eligibleQuoteTypes: ['NEW', 'RENEWAL'], effectiveDate: '2026-01-01', expirationDate: '2026-12-31',
    });
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    for (const field of ['Line pricing is off.', 'Pricing Operations', 'LINE', 'SAAS_SEAT_NAMED',
      'NEW, RENEWAL', '2026-01-01', '2026-12-31']) expect(text).toContain(field);
  });

  it('shows stored status separately from readiness and the reviewed tiers', async () => {
    const { fixture } = await setup(REVIEWED);
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Stored status');
    expect(text).toContain('Active');
    expect(text).toContain('Ready');
    expect(text).toContain('Stored status is ACTIVE and the rule set is active');
    expect(text).toContain('Product type');
    expect(text).toContain('18% discount');
    expect(text).toContain('11 rules, 11 active, 11 ready');
    expect(text).not.toContain('Custom DRL is not interpreted');
  });

  it('does not invent tier effects for custom DRL and offers no edit actions', async () => {
    const { fixture } = await setup(CUSTOM);
    const el = fixture.nativeElement as HTMLElement;
    const text = el.textContent ?? '';
    expect(text).toContain('Not ready');
    expect(text).toContain('DRAFT');
    expect(text).toContain('Custom DRL is not interpreted');
    expect(text).toContain('no tier effects are shown');
    expect(text).not.toContain('18%');
    const labels = Array.from(el.querySelectorAll('button')).map((button) =>
      button.textContent?.trim(),
    );
    expect(labels).toEqual(['Close']);
  });
});
