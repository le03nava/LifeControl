import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRouteSnapshot, NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { Header, Footer } from '@core/layout';
import { LoadingIndicator } from '@shared/ui/loading-indicator';
import { NotificationToast } from '@shared/ui/notification-toast/notification-toast';
import { LayoutModule } from '@angular/cdk/layout';

/**
 * Whether the route on screen declared `data.publicPage` — on itself or on the parent that resolves it.
 *
 * The walk goes down the **active** chain (`firstChild`), because the flag belongs to the matched route and not to
 * a guard, a service or a URL pattern: a route that declares it is a page that renders without the application
 * shell, and nothing else has to know the page's path.
 *
 * The `data` of every matched level is consulted rather than only the deepest one, so a parent may declare its
 * whole subtree public (`publicPage` on a section) and a child may not un-declare it. Reading only the leaf would
 * make the parent's flag silently inert, which is the kind of half-working flag that gets copied wrongly.
 */
function declaresPublicPage(route: ActivatedRouteSnapshot | null): boolean {
  for (let current = route; current !== null; current = current.firstChild) {
    if (current.data['publicPage'] === true) {
      return true;
    }
  }

  return false;
}

/**
 * Main application component using modern Angular 22 architecture
 * Features:
 * - Standalone component (default in Angular 22)
 * - Signal-based reactive programming
 * - Zoneless change detection
 * - Modern template syntax with control flow
 *
 * **The shell is skippable per route, and the route says so.** A printed ticket's page
 * (`/factura/:companyId/:claimToken`) is opened by a customer who has no session: a header with a user menu and a
 * logout, a footer and the global toast/loading chrome are furniture for a person who is not there. The route
 * declares `data: { publicPage: true }` and this component reads it from the deepest active route, so the
 * decision lives on the route declaration and every authenticated screen keeps the shell it already had.
 *
 * The `router-outlet` stays mounted in **both** cases: it is the one the page renders into, and swapping it out
 * with the chrome would rebuild the outlet on every transition into or out of a public page.
 */
@Component({
  selector: 'app-root',
  imports: [RouterOutlet, Header, Footer, LoadingIndicator, NotificationToast, LayoutModule],
  templateUrl: './app.html',
  styleUrl: './app.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  private readonly router = inject(Router);

  /** The active route's `data.publicPage`, read after every completed navigation. */
  protected readonly publicPage = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map(() => declaresPublicPage(this.router.routerState.snapshot.root)),
    ),
    // A reload straight into a public page must not paint the shell first: `NavigationEnd` has not fired yet when
    // this component is created, so the router's current state seeds the signal and the first navigation only
    // confirms it.
    { initialValue: declaresPublicPage(this.router.routerState.snapshot.root) },
  );
}
