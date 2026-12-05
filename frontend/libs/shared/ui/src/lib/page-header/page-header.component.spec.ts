import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { PageHeaderComponent } from './page-header.component';

@Component({
  standalone: true,
  imports: [PageHeaderComponent],
  template: `
    <app-page-header title="Detail" subtitle="No search here">
      <div actions>
        <button type="button">Edit</button>
      </div>
    </app-page-header>
  `,
})
class HostWithoutSearchComponent {}

@Component({
  standalone: true,
  imports: [PageHeaderComponent],
  template: `
    <app-page-header title="List" subtitle="With search">
      <div actions>
        <button type="button">New</button>
      </div>
      <div search>
        <input type="search" placeholder="Search" />
      </div>
    </app-page-header>
  `,
})
class HostWithSearchComponent {}

@Component({
  standalone: true,
  imports: [PageHeaderComponent],
  template: `
    <app-page-header title="Acme" subtitle="Technology">
      <nav breadcrumb aria-label="Breadcrumb">
        <a href="/organizations">Accounts</a>
        <span> / </span>
        <span>Acme</span>
      </nav>
      <div actions>
        <button type="button">Edit</button>
      </div>
      <div highlights>
        <span class="hl">Phone</span>
      </div>
    </app-page-header>
  `,
})
class HostWithRecordSlotsComponent {}

@Component({
  standalone: true,
  imports: [PageHeaderComponent],
  template: `
    <app-page-header title="Async Record" subtitle="Loads later">
      @if (showBreadcrumb()) {
        <nav breadcrumb aria-label="Breadcrumb">
          <a href="/deals">Opportunities</a>
          <span> / </span>
          <span>Async Record</span>
        </nav>
      }
      @if (showHighlights()) {
        <div highlights>
          <span class="hl">ARR $120,000</span>
        </div>
      }
    </app-page-header>
  `,
})
class HostWithDynamicSlotsComponent {
  showBreadcrumb = signal(false);
  showHighlights = signal(false);
}

@Component({
  standalone: true,
  imports: [PageHeaderComponent],
  template: `
    <app-page-header
      variant="record"
      title="Expansion"
      objectLabel="Opportunity"
      icon="monetization_on"
      iconTone="accent"
    >
      <span status class="pill">Proposal</span>
      <div actions>
        <button type="button">Edit</button>
      </div>
      <div highlights>
        <div class="highlight">
          <span class="highlight-label">Amount</span>
          <span class="highlight-value">$42,000</span>
        </div>
      </div>
    </app-page-header>
  `,
})
class HostRecordVariantComponent {}

@Component({
  standalone: true,
  imports: [PageHeaderComponent],
  template: `<app-page-header title="Leads" subtitle="Manage your lead pipeline" icon="person_search" />`,
})
class HostPageWithIconComponent {}

describe('PageHeaderComponent', () => {
  async function settle(fixture: ComponentFixture<unknown>): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    // afterNextRender runs before paint; flush microtasks + another CD
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    fixture.detectChanges();
  }

  // Angular TestBed compile can exceed Vitest's default timeouts under load.
  describe('without search projection', () => {
    let fixture: ComponentFixture<HostWithoutSearchComponent>;

    beforeEach(async () => {
      await TestBed.configureTestingModule({
        imports: [HostWithoutSearchComponent],
      }).compileComponents();

      fixture = TestBed.createComponent(HostWithoutSearchComponent);
      await settle(fixture);
    }, 30000);

    it('should create', () => {
      expect(fixture.nativeElement.querySelector('app-page-header')).toBeTruthy();
    });

    it('should hide search slot when no [search] projection is provided', () => {
      const search = fixture.nativeElement.querySelector('.page-header-search') as HTMLElement;
      expect(search).toBeTruthy();
      expect(search.hidden).toBe(true);
    });
  });

  describe('with search projection', () => {
    let fixture: ComponentFixture<HostWithSearchComponent>;

    beforeEach(async () => {
      await TestBed.configureTestingModule({
        imports: [HostWithSearchComponent],
      }).compileComponents();

      fixture = TestBed.createComponent(HostWithSearchComponent);
      await settle(fixture);
    }, 30000);

    it('should show search slot when [search] projection is provided', () => {
      const search = fixture.nativeElement.querySelector('.page-header-search') as HTMLElement;
      expect(search).toBeTruthy();
      expect(search.hidden).toBe(false);
      expect(search.querySelector('input[type="search"]')).toBeTruthy();
    });
  });

  describe('with record breadcrumb and highlights', () => {
    let fixture: ComponentFixture<HostWithRecordSlotsComponent>;

    beforeEach(async () => {
      await TestBed.configureTestingModule({
        imports: [HostWithRecordSlotsComponent],
      }).compileComponents();

      fixture = TestBed.createComponent(HostWithRecordSlotsComponent);
      await settle(fixture);
    }, 30000);

    it('shows breadcrumb and highlights when projected', () => {
      const el = fixture.nativeElement as HTMLElement;
      const crumb = el.querySelector('.page-header-breadcrumb') as HTMLElement;
      const highlights = el.querySelector('.page-header-highlights') as HTMLElement;
      expect(crumb.hidden).toBe(false);
      expect(crumb.querySelector('nav[aria-label="Breadcrumb"]')).toBeTruthy();
      expect(highlights.hidden).toBe(false);
      expect(highlights.textContent).toContain('Phone');
      expect(el.querySelector('.page-header--record')).toBeTruthy();
    });

    it('keeps list headers working without those slots', async () => {
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [HostWithoutSearchComponent],
      }).compileComponents();
      const listFixture = TestBed.createComponent(HostWithoutSearchComponent);
      await settle(listFixture);
      const el = listFixture.nativeElement as HTMLElement;
      expect((el.querySelector('.page-header-breadcrumb') as HTMLElement).hidden).toBe(true);
      expect((el.querySelector('.page-header-highlights') as HTMLElement).hidden).toBe(true);
    });
  });

  describe('with dynamically projected breadcrumb and highlights', () => {
    let fixture: ComponentFixture<HostWithDynamicSlotsComponent>;

    beforeEach(async () => {
      await TestBed.configureTestingModule({
        imports: [HostWithDynamicSlotsComponent],
      }).compileComponents();

      fixture = TestBed.createComponent(HostWithDynamicSlotsComponent);
      await settle(fixture);
    }, 30000);

    it('reveals [breadcrumb] and [highlights] slots when content is projected after initial render', async () => {
      const el = fixture.nativeElement as HTMLElement;
      const crumb = el.querySelector('.page-header-breadcrumb') as HTMLElement;
      const highlights = el.querySelector('.page-header-highlights') as HTMLElement;

      expect(crumb.hidden).toBe(true);
      expect(highlights.hidden).toBe(true);

      fixture.componentInstance.showBreadcrumb.set(true);
      fixture.componentInstance.showHighlights.set(true);
      await settle(fixture);

      expect(crumb.hidden).toBe(false);
      expect(crumb.textContent).toContain('Opportunities');
      expect(highlights.hidden).toBe(false);
      expect(highlights.textContent).toContain('ARR $120,000');
      expect(el.querySelector('.page-header--record')).toBeTruthy();

      fixture.componentInstance.showHighlights.set(false);
      await settle(fixture);
      expect(highlights.hidden).toBe(true);
    });
  });
  describe('SLDS record variant (highlights panel)', () => {
    let fixture: ComponentFixture<HostRecordVariantComponent>;

    beforeEach(async () => {
      await TestBed.configureTestingModule({
        imports: [HostRecordVariantComponent],
      }).compileComponents();

      fixture = TestBed.createComponent(HostRecordVariantComponent);
      await settle(fixture);
    }, 30000);

    it('renders the record card with icon tile, object label, title and status slot', () => {
      const el = fixture.nativeElement as HTMLElement;
      const header = el.querySelector('.page-header') as HTMLElement;
      expect(header.classList).toContain('page-header--record');
      const tile = el.querySelector('.page-header-icon') as HTMLElement;
      expect(tile).toBeTruthy();
      expect(tile.classList).toContain('page-header-icon--accent');
      expect(tile.getAttribute('aria-hidden')).toBe('true');
      expect(tile.querySelector('mat-icon')?.textContent?.trim()).toBe('monetization_on');
      expect(el.querySelector('.page-header-object-label')?.textContent?.trim()).toBe('Opportunity');
      expect(el.querySelector('h1.page-header-title')?.textContent?.trim()).toBe('Expansion');
      const status = el.querySelector('.page-header-status') as HTMLElement;
      expect(status.hidden).toBe(false);
      expect(status.textContent).toContain('Proposal');
      expect(el.querySelector('.page-header-actions button')?.textContent).toContain('Edit');
    });

    it('renders the highlights row of label/value fields', () => {
      const highlights = (fixture.nativeElement as HTMLElement).querySelector('.page-header-highlights') as HTMLElement;
      expect(highlights.hidden).toBe(false);
      expect(highlights.querySelector('.highlight-label')?.textContent?.trim()).toBe('Amount');
      expect(highlights.querySelector('.highlight-value')?.textContent?.trim()).toBe('$42,000');
    });
  });

  describe('SLDS page variant', () => {
    it('shows an object icon tile when an icon is given, without an object label or status', async () => {
      await TestBed.configureTestingModule({ imports: [HostPageWithIconComponent] }).compileComponents();
      const fixture = TestBed.createComponent(HostPageWithIconComponent);
      await settle(fixture);
      const el = fixture.nativeElement as HTMLElement;
      const header = el.querySelector('.page-header') as HTMLElement;
      expect(header.classList).toContain('page-header--page');
      expect(header.classList).not.toContain('page-header--record');
      expect(el.querySelector('.page-header-icon mat-icon')?.textContent?.trim()).toBe('person_search');
      expect(el.querySelector('.page-header-icon')?.classList).toContain('page-header-icon--brand');
      expect(el.querySelector('.page-header-object-label')).toBeNull();
      expect((el.querySelector('.page-header-status') as HTMLElement).hidden).toBe(true);
      expect(el.querySelector('.page-header-subtitle')?.textContent?.trim()).toBe('Manage your lead pipeline');
    });

    it('omits the icon tile when no icon is given (existing callers)', async () => {
      await TestBed.configureTestingModule({ imports: [HostWithoutSearchComponent] }).compileComponents();
      const fixture = TestBed.createComponent(HostWithoutSearchComponent);
      await settle(fixture);
      const el = fixture.nativeElement as HTMLElement;
      expect(el.querySelector('.page-header-icon')).toBeNull();
      expect(el.querySelector('h1.page-header-title')?.textContent?.trim()).toBe('Detail');
    });
  });
});
