import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ListViewComponent, ListViewObject, ListViewTone, listViewMeta } from './list-view.component';

@Component({
  standalone: true,
  imports: [ListViewComponent],
  template: `
    <app-list-view [object]="object" [tone]="tone" icon="trending_up" [meta]="meta">
      <h1 listViewHeader>Leads</h1>
      <button listViewActions type="button">New Lead</button>
      <input listViewControls placeholder="Search leads..." />
      <div listViewTabs class="tabs">tabs</div>
      <p class="body">table</p>
    </app-list-view>
  `,
})
class HostComponent {
  object: ListViewObject = 'lead';
  tone: ListViewTone | undefined = undefined;
  meta = '6 items • Sorted by Created Date';
}

describe('listViewMeta', () => {
  it.each([
    [0, 'Created Date', '0 items • Sorted by Created Date'],
    [1, 'Name', '1 item • Sorted by Name'],
    [6, 'Created Date', '6 items • Sorted by Created Date'],
    [1234, 'Last Name', '1,234 items • Sorted by Last Name'],
  ])('describes %i items sorted by %s', (count, sortedBy, text) => {
    expect(listViewMeta(count, sortedBy)).toBe(text);
  });

  it('leaves the sort out when there is none', () => {
    expect(listViewMeta(3)).toBe('3 items');
  });
});

describe('ListViewComponent', () => {
  async function render(object: ListViewObject = 'lead', tone?: ListViewTone) {
    await TestBed.configureTestingModule({ imports: [HostComponent] }).compileComponents();
    const fixture = TestBed.createComponent(HostComponent);
    fixture.componentInstance.object = object;
    fixture.componentInstance.tone = tone;
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('renders one card with header, meta line, controls, tabs and body in order', async () => {
    const host = await render();
    const card = host.querySelector('[data-testid="list-view"]') as HTMLElement;

    expect(card.classList).toContain('list-view');
    expect(card.querySelector('.list-view-header h1')?.textContent).toBe('Leads');
    expect(card.querySelector('.list-view-actions button')?.textContent).toBe('New Lead');
    expect(card.querySelector('[data-testid="list-view-meta"]')?.textContent?.trim()).toBe(
      '6 items • Sorted by Created Date',
    );
    expect(card.querySelector('.list-view-controls input')).not.toBeNull();
    expect(card.querySelector('.list-view-tabs .tabs')).not.toBeNull();
    expect(card.querySelector('.list-view-body .body')).not.toBeNull();
  });

  it.each(['account', 'contact', 'lead', 'opportunity', 'quote', 'product', 'price-book', 'product-bundle'] as const)(
    'shows a decorative %s icon tile',
    async (object) => {
      const host = await render(object);
      const tile = host.querySelector('.list-view-icon') as HTMLElement;

      expect(tile.classList).toContain(`list-view-icon--${object}`);
      expect(tile.getAttribute('aria-hidden')).toBe('true');
      expect(tile.textContent?.trim()).toBe('trending_up');
    },
  );

  it('adds no tone class when no tone is given', async () => {
    const host = await render('contract');
    const tile = host.querySelector('.list-view-icon') as HTMLElement;

    expect(tile.classList).toContain('list-view-icon--contract');
    expect(Array.from(tile.classList).some((c) => c.startsWith('list-view-icon--tone-'))).toBe(false);
  });

  it.each(['brand', 'accent', 'teal', 'warning', 'info', 'neutral'] as const)(
    'colors the icon tile with the %s tone when asked',
    async (tone) => {
      const host = await render('rule-set', tone);
      const tile = host.querySelector('.list-view-icon') as HTMLElement;

      expect(tile.classList).toContain('list-view-icon--rule-set');
      expect(tile.classList).toContain(`list-view-icon--tone-${tone}`);
      expect(tile.getAttribute('aria-hidden')).toBe('true');
    },
  );
});
