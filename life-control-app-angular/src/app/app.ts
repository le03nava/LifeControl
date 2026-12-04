import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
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
 *
 * **An unmatched router answers `false`, and that is why this function alone is not a safe answer.** Before the
 * first navigation there is no chain to walk, so "not public" is what an empty tree says — see
 * {@link App.showShell}.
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
 * **The chrome waits for the router to have matched something, and that wait is load-bearing.**
 * `ApplicationRef._loadComponent` renders the root component's first `tick()` **before** the
 * `APP_BOOTSTRAP_LISTENER` that starts the initial navigation (`INITIAL_NAVIGATION` defaults to non-blocking), so
 * in that tick `router.routerState.snapshot.root` matches nothing. Gating the chrome on the matched route alone
 * therefore painted the operator's header, footer and toast on a directly-loaded ticket page — and fired the
 * header's own authenticated reads for a visitor with no session — until `NavigationEnd` arrived and took them
 * away. What a normal screen pays for the fix is one navigation's worth of latency: the header appears with the
 * first `NavigationEnd` instead of a frame before it, which is the same moment the routed screen appears, because
 * until then the outlet has nothing to render either.
 *
 * The `router-outlet` stays mounted **outside every conditional**: it is the one the page renders into, and
 * swapping it out with the chrome would rebuild the outlet on every transition into or out of a public page.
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

  /**
   * Whether the router has settled a navigation yet. It starts `false` and flips on the first `NavigationEnd`.
   *
   * Read {@link App.showShell} for what it is for, and for why it cannot be derived from the matched route.
   */
  private readonly navigationSettled = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map(() => true),
    ),
    { initialValue: false },
  );

  /** Whether the route the router settled on declares `data.publicPage` (`false` before it settles at all). */
  private readonly activeRouteIsPublic = toSignal(
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      map(() => declaresPublicPage(this.router.routerState.snapshot.root)),
    ),
    { initialValue: false },
  );

  /**
   * Whether to render the operator's chrome — header, footer and the toast/loading indicators.
   *
   * Both halves are needed and neither is a path literal. `navigationSettled` keeps the chrome off the screen for
   * a page the router has not matched yet, which is the bootstrap tick: without it, a ticket page would flash the
   * operator's header and start its authenticated reads. `!activeRouteIsPublic` is the route's own declaration
   * doing the work, so no page is identified by its URL here.
   */
  protected readonly showShell = computed(
    () => this.navigationSettled() && !this.activeRouteIsPublic(),
  );
}
