import { CRM_STATUS_TONES } from './status-tokens';

describe('CRM_STATUS_TONES (SLDS 2 Cosmos retheme)', () => {
  const tones = Object.entries(CRM_STATUS_TONES);

  it('keeps every exported tone name', () => {
    expect(Object.keys(CRM_STATUS_TONES).sort()).toEqual(
      ['accent', 'danger', 'info', 'infoStrong', 'muted', 'neutral', 'success', 'successStrong', 'teal', 'warning'].sort(),
    );
  });

  it.each(tones)('%s resolves only through --crm-* tokens (no raw hex)', (_name, tone) => {
    for (const value of [tone.ink, tone.container]) {
      expect(value).toMatch(/^var\(--crm-[a-z-]+\)$/);
    }
  });

  it('uses AA-contrast ink variants for pill text on light containers', () => {
    expect(CRM_STATUS_TONES.success.ink).toBe('var(--crm-color-success-ink)');
    expect(CRM_STATUS_TONES.warning.ink).toBe('var(--crm-color-warning-ink)');
    expect(CRM_STATUS_TONES.teal.ink).toBe('var(--crm-color-teal-ink)');
    expect(CRM_STATUS_TONES.infoStrong.container).toBe('var(--crm-color-brand-container)');
  });
});
