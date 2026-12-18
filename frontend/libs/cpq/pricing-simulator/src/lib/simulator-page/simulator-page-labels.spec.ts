import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { By } from '@angular/platform-browser';
import { MatSelect } from '@angular/material/select';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { PricingExecutionService } from '@frontend/cpq-pricing-data-access';
import { PRICING_PRODUCT_TYPE_LABELS, PRICING_PRODUCT_TYPES } from '@frontend/shared-models';
import { SimulatorPageComponent } from './simulator-page.component';

/** [submitted value, rendered label] for every option of the select that offers `code`. */
function optionsOfSelectOffering(fixture: ComponentFixture<unknown>, code: string) {
  const select = fixture.debugElement
    .queryAll(By.directive(MatSelect))
    .map((el) => el.componentInstance as MatSelect)
    .find((s) => s.options.some((o) => o.value === code));
  if (!select) throw new Error(`no select offers ${code}`);
  return select.options.map((o) => [o.value, o.viewValue]);
}

// DRG-760: the options read as words; the pricing context still carries the enum codes.
describe('SimulatorPageComponent enum labels (DRG-760)', () => {
  let fixture: ComponentFixture<SimulatorPageComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SimulatorPageComponent],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: PricingExecutionService, useValue: { execute: vi.fn(), simulate: vi.fn() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(SimulatorPageComponent);
    fixture.detectChanges();
  });

  it('labels the Region options, including the DEMO-NA price book', () => {
    expect(optionsOfSelectOffering(fixture, 'EMEA')).toEqual([
      ['NA', 'North America'],
      ['EMEA', 'EMEA'],
      ['APAC', 'APAC'],
      ['LATAM', 'LATAM'],
      ['DEMO-NA', 'DEMO-NA'],
      ['DEMO-EMEA', 'DEMO-EMEA'],
      ['DEMO-APAC', 'DEMO-APAC'],
      ['DEMO-LATAM', 'DEMO-LATAM'],
      ['DEMO-GLOBAL', 'DEMO-GLOBAL'],
    ]);
    expect(fixture.componentInstance.form.controls.region.value).toBe('NA');
  });

  it('labels real pricing line types and defaults to a named seat', () => {
    const select = fixture.debugElement
      .queryAll(By.directive(MatSelect))
      .map((el) => el.componentInstance as MatSelect)
      .find((s) => s.options.some((o) => o.value === 'SAAS_SEAT_NAMED'));
    const options = select ? select.options.map((o) => [o.value, o.viewValue]) : [];
    expect(options).toEqual(
      PRICING_PRODUCT_TYPES.map((type) => [type, PRICING_PRODUCT_TYPE_LABELS[type]]),
    );
    expect(fixture.componentInstance.form.get('lineItemType')?.value).toBe('SAAS_SEAT_NAMED');
  });

  it('labels the Subscription type options', () => {
    expect(optionsOfSelectOffering(fixture, 'AMENDMENT')).toEqual([
      ['NEW', 'New'],
      ['AMENDMENT', 'Amendment'],
      ['RENEWAL', 'Renewal'],
    ]);
    expect(fixture.componentInstance.form.controls.subscriptionType.value).toBe('NEW');
  });
});
