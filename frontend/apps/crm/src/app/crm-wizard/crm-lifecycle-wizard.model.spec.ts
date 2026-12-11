import {
  CRM_LIFECYCLE_STAGES,
  CRM_STAGE_LABELS,
  deriveCrmLifecycleState,
} from './crm-lifecycle-wizard.model';

describe('deriveCrmLifecycleState (DRG-684)', () => {
  it('falls back safely to SUSPECT with INVALID_CONTEXT on null or undefined context', () => {
    const nullState = deriveCrmLifecycleState(null);
    expect(nullState.stage).toBe('SUSPECT');
    expect(nullState.completedStages).toEqual([]);
    expect(nullState.canAdvance).toBe(false);
    expect(nullState.nextStage).toBe('PROSPECT');
    expect(nullState.refusals.map((r) => r.code)).toEqual(['INVALID_CONTEXT']);

    const malformed = deriveCrmLifecycleState({
      organizationId: -5,
      contactEmail: 'buyer@acme.com',
    });
    expect(malformed.canAdvance).toBe(false);
    expect(malformed.refusals.map((r) => r.code)).toContain('INVALID_CONTEXT');
  });

  it('keeps empty context in SUSPECT and requires organization and contact email', () => {
    const state = deriveCrmLifecycleState({});
    expect(state.stage).toBe('SUSPECT');
    expect(state.stageLabel).toBe('Suspect');
    expect(state.canAdvance).toBe(false);
    expect(state.nextStage).toBe('PROSPECT');
    expect(state.refusals.map((r) => r.code)).toEqual(
      expect.arrayContaining(['MISSING_ORGANIZATION', 'MISSING_CONTACT_EMAIL']),
    );
  });

  it('derives PROSPECT and blocks promotion to LEAD until both org and email are present', () => {
    const orgOnly = deriveCrmLifecycleState({ organizationName: 'Acme Corp' });
    expect(orgOnly.stage).toBe('PROSPECT');
    expect(orgOnly.completedStages).toEqual(['SUSPECT']);
    expect(orgOnly.canAdvance).toBe(false);
    expect(orgOnly.refusals.map((r) => r.code)).toEqual(['MISSING_CONTACT_EMAIL']);

    const readyProspect = deriveCrmLifecycleState({
      organizationName: 'Acme Corp',
      contactEmail: 'buyer@acme.com',
    });
    expect(readyProspect.stage).toBe('PROSPECT');
    expect(readyProspect.canAdvance).toBe(true);
    expect(readyProspect.nextStage).toBe('LEAD');
    expect(readyProspect.refusals).toEqual([]);
  });

  it('derives LEAD and blocks advancing without QUALIFIED status', () => {
    const unqualifiedLead = deriveCrmLifecycleState({
      organizationName: 'Acme Corp',
      contactEmail: 'buyer@acme.com',
      leadId: 42,
      leadStatus: 'WORKING',
    });
    expect(unqualifiedLead.stage).toBe('LEAD');
    expect(unqualifiedLead.completedStages).toEqual(['SUSPECT', 'PROSPECT']);
    expect(unqualifiedLead.canAdvance).toBe(false);
    expect(unqualifiedLead.nextStage).toBe('QUALIFIED_CONTACT');
    expect(unqualifiedLead.refusals.map((r) => r.code)).toEqual([
      'LEAD_NOT_QUALIFIED',
    ]);
  });

  it('derives QUALIFIED_CONTACT when lead is qualified with org and contact and allows advancing to OPPORTUNITY', () => {
    const qualified = deriveCrmLifecycleState({
      organizationName: 'Acme Corp',
      contactEmail: 'buyer@acme.com',
      leadId: 42,
      leadStatus: 'QUALIFIED',
      consentVerified: true,
    });
    expect(qualified.stage).toBe('QUALIFIED_CONTACT');
    expect(qualified.stageLabel).toBe('Contact & Account');
    expect(qualified.completedStages).toEqual(['SUSPECT', 'PROSPECT', 'LEAD']);
    expect(qualified.canAdvance).toBe(true);
    expect(qualified.nextStage).toBe('OPPORTUNITY');
    expect(qualified.nextStageLabel).toBe('Opportunity');
    expect(qualified.refusals).toEqual([]);
  });

  it('derives OPPORTUNITY when dealId or dealStage is present', () => {
    const opportunity = deriveCrmLifecycleState({
      organizationId: 'org-1',
      contactId: 'cnt-1',
      leadId: 'lead-1',
      leadStatus: 'CONVERTED',
      dealId: 99,
      dealStage: 'QUALIFICATION',
    });
    expect(opportunity.stage).toBe('OPPORTUNITY');
    expect(opportunity.stageLabel).toBe('Opportunity');
    expect(opportunity.completedStages).toEqual([
      'SUSPECT',
      'PROSPECT',
      'LEAD',
      'QUALIFIED_CONTACT',
    ]);
    expect(opportunity.canAdvance).toBe(false);
    expect(opportunity.nextStage).toBeNull();
    expect(opportunity.refusals).toEqual([]);
  });

  it('refuses advancing at any stage when identity is suppressed (IDENTITY_SUPPRESSED)', () => {
    const suppressed = deriveCrmLifecycleState({
      organizationName: 'Acme Corp',
      contactEmail: 'erased@acme.com',
      leadStatus: 'QUALIFIED',
      suppressed: true,
    });
    expect(suppressed.stage).toBe('QUALIFIED_CONTACT');
    expect(suppressed.canAdvance).toBe(false);
    expect(suppressed.refusals.map((r) => r.code)).toContain(
      'IDENTITY_SUPPRESSED',
    );
  });

  it('uses Opportunities user-facing copy and exposes canonical CRM & CPQ deep links', () => {
    const state = deriveCrmLifecycleState({});
    expect(CRM_LIFECYCLE_STAGES).toEqual([
      'SUSPECT',
      'PROSPECT',
      'LEAD',
      'QUALIFIED_CONTACT',
      'OPPORTUNITY',
    ]);
    expect(Object.values(CRM_STAGE_LABELS).join(' ')).not.toMatch(/\bDeals?\b/i);
    expect(state.deepLinks.map((l) => l.label)).toContain('Open Opportunities');
    expect(state.deepLinks.map((l) => l.label)).toContain('Launch Quote Wizard');
    expect(state.deepLinks.map((l) => l.route)).toEqual([
      '/organizations',
      '/contacts',
      '/leads',
      '/deals',
      '/quotes/wizard',
    ]);
  });
});
