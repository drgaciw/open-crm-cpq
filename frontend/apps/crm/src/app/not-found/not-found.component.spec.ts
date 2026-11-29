import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { NotFoundComponent } from './not-found.component';

describe('NotFoundComponent', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [NotFoundComponent],
      providers: [provideNoopAnimations(), provideRouter([])],
    }).compileComponents();
  });

  it('renders a single h1 heading and semantic dashboard recovery link', () => {
    const fixture = TestBed.createComponent(NotFoundComponent);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    const headings = host.querySelectorAll('h1');
    expect(headings).toHaveLength(1);
    expect(headings[0].textContent?.trim()).toBe('Page not found');

    const dashboardLink = host.querySelector<HTMLAnchorElement>('a[href="/dashboard"]');
    expect(dashboardLink?.textContent).toContain('Go to Dashboard');
  });
});
