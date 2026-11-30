import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { MatSelect } from '@angular/material/select';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { PricingExecutionService } from '@frontend/cpq-pricing-data-access';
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
        { provide: PricingExecutionService, useValue: { execute: vi.fn() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(SimulatorPageComponent);
    fixture.detectChanges();
  });

  it('labels the Region options', () => {
    expect(optionsOfSelectOffering(fixture, 'EMEA')).toEqual([
      ['NA', 'North America'],
      ['EMEA', 'EMEA'],
      ['APAC', 'APAC'],
      ['LATAM', 'LATAM'],
    ]);
    expect(fixture.componentInstance.form.controls.region.value).toBe('NA');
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
