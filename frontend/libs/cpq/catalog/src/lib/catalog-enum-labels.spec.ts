import { type Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { MatSelect } from '@angular/material/select';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { CONFIG_RULE_TYPE_LABELS } from '@frontend/shared-models';
import { ConfigRuleCreateDialogComponent } from './config-rule-create-dialog/config-rule-create-dialog.component';
import { CONFIG_RULE_TYPES } from './configuration-rule.model';
import { ConfigurationRuleService } from './configuration-rule.service';
import { OptionCreateDialogComponent } from './option-create-dialog/option-create-dialog.component';
import { OptionGroupCreateDialogComponent } from './option-group-create-dialog/option-group-create-dialog.component';
import { ProductOptionService } from './product-option.service';

/** [submitted value, rendered label] for every option of the select that offers `code`. */
function optionsOfSelectOffering(fixture: ComponentFixture<unknown>, code: string) {
  const select = fixture.debugElement
    .queryAll(By.directive(MatSelect))
    .map((el) => el.componentInstance as MatSelect)
    .find((s) => s.options.some((o) => o.value === code));
  if (!select) throw new Error(`no select offers ${code}`);
  return select.options.map((o) => [o.value, o.viewValue]);
}

async function render<T>(dialog: Type<T>): Promise<ComponentFixture<T>> {
  await TestBed.configureTestingModule({
    imports: [dialog],
    providers: [
      provideNoopAnimations(),
      { provide: MAT_DIALOG_DATA, useValue: { groupId: 7, groupName: 'Tier', productId: 42 } },
      { provide: MatDialogRef, useValue: { close: vi.fn() } },
      { provide: ProductOptionService, useValue: {} },
      { provide: ConfigurationRuleService, useValue: {} },
    ],
  }).compileComponents();
  const fixture = TestBed.createComponent(dialog);
  fixture.detectChanges();
  return fixture;
}

// DRG-760: the options read as words; the form still submits the enum code.
describe('catalog create dialog enum labels (DRG-760)', () => {
  it('labels the option group Selection type', async () => {
    const fixture = await render(OptionGroupCreateDialogComponent);

    expect(optionsOfSelectOffering(fixture, 'SINGLE')).toEqual([
      ['SINGLE', 'Single'],
      ['MULTIPLE', 'Multiple'],
      ['REQUIRED_SINGLE', 'Required single'],
    ]);
  });

  it('labels the option Adjustment type', async () => {
    const fixture = await render(OptionCreateDialogComponent);

    expect(optionsOfSelectOffering(fixture, 'ABSOLUTE')).toEqual([
      [null, '—'],
      ['ABSOLUTE', 'Absolute'],
      ['PERCENTAGE', 'Percentage'],
    ]);
  });

  it('labels the configuration Rule type', async () => {
    const fixture = await render(ConfigRuleCreateDialogComponent);

    expect(optionsOfSelectOffering(fixture, 'REQUIRES')).toEqual([
      ['REQUIRES', 'Requires'],
      ['EXCLUDES', 'Excludes'],
      ['RECOMMENDS', 'Recommends'],
      ['DEFAULT', 'Default'],
      ['VALIDATES', 'Validates'],
    ]);
  });

  it('keeps the shared rule type labels in step with CONFIG_RULE_TYPES', () => {
    expect(Object.keys(CONFIG_RULE_TYPE_LABELS)).toEqual([...CONFIG_RULE_TYPES]);
  });
});
