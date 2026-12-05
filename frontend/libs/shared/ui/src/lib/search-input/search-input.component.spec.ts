import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { SearchInputComponent } from './search-input.component';

describe('SearchInputComponent', () => {
  let component: SearchInputComponent;
  let emitted: string[];

  beforeEach(async () => {
    vi.useFakeTimers();
    await TestBed.configureTestingModule({
      imports: [SearchInputComponent],
      providers: [provideNoopAnimations()],
    }).compileComponents();
    const fixture = TestBed.createComponent(SearchInputComponent);
    component = fixture.componentInstance;
    emitted = [];
    component.searchChange.subscribe((term) => emitted.push(term));
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('emits a debounced term once and skips an unchanged repeat', () => {
    component.onSearchChange('acme');
    vi.advanceTimersByTime(300);
    component.onSearchChange('acme');
    vi.advanceTimersByTime(300);
    expect(emitted).toEqual(['acme']);
  });

  // DRG-515: a host restoring list state from the URL (e.g. on back) sets the box without
  // emitting, and the seller can then search for the earlier term again.
  it('setValue shows a restored term without emitting, and the earlier term can be searched again', () => {
    component.onSearchChange('acme');
    vi.advanceTimersByTime(300);

    component.setValue('');
    vi.advanceTimersByTime(300);
    expect(component.searchValue()).toBe('');
    expect(emitted).toEqual(['acme']);

    component.onSearchChange('acme');
    vi.advanceTimersByTime(300);
    expect(emitted).toEqual(['acme', 'acme']);
  });

  it('does not emit when the seller types the term the host already restored', () => {
    component.setValue('acme');
    component.onSearchChange('acme');
    vi.advanceTimersByTime(300);
    expect(emitted).toEqual([]);
  });

  // DRG-515 review: a term typed just before back must not fire after the host restored the box.
  it('setValue cancels a term still waiting in the debounce', () => {
    component.onSearchChange('acm');
    vi.advanceTimersByTime(100);
    component.setValue('');
    vi.advanceTimersByTime(500);
    expect(emitted).toEqual([]);
    expect(component.searchValue()).toBe('');

    component.onSearchChange('acme');
    vi.advanceTimersByTime(300);
    expect(emitted).toEqual(['acme']);
  });
});
