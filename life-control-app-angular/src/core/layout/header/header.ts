import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { Router, RouterModule } from '@angular/router';
import {
  HR_WRITE_ROLES,
  LC_RECEIVING,
  SCHEDULING_READ_ROLES,
  TAX_RATE_ROLES,
} from '@core/security/roles';
import { Button, Hyperlink } from '@shared/ui';
import { CompanyContextService } from '@shared/data/company-context.service';
import Keycloak from 'keycloak-js';
import { KEYCLOAK_EVENT_SIGNAL, KeycloakEventType } from 'keycloak-angular';

/**
 * Application header component
 * Features:
 * - Responsive navigation
 * - User authentication state
 * - User menu dropdown (MatMenu) with profile, preferences, logout
 * - Signal-based reactivity
 * - Breakpoint-aware menu visibility
 */
@Component({
  selector: 'header[app-header]',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Button, Hyperlink, MatDividerModule, MatIconModule, MatMenuModule, RouterModule],
  templateUrl: `header.html`,
  styleUrl: `header.scss`,
})
export class Header implements OnInit {
  private readonly breakpointObserver = inject(BreakpointObserver);
  private readonly destroyRef = inject(DestroyRef);
  private readonly keycloak = inject(Keycloak);
  private readonly keycloakSignal = inject(KEYCLOAK_EVENT_SIGNAL);
  private readonly companyContext = inject(CompanyContextService);
  private readonly router = inject(Router);

  // Signals
  private readonly showMenu = signal(false);
  private readonly isSmallScreen = signal(false);
  isCompanyRole = signal(false);
  isAdmin = signal(false);
  isReceiving = signal(false);
  isSalesRole = signal(false);
  isSchedulingRead = signal(false);
  isHr = signal(false);
  isTaxRate = signal(false);

  /** User display name from Keycloak token — signal for template reactivity */
  userName = signal('');

  // Computed properties
  isMenuOpen = computed(() => {
    const isSmall = this.isSmallScreen();
    const menuOpen = this.showMenu();
    return isSmall ? menuOpen : true;
  });

  items = computed(() => {
    const menuItems: {
      id: string;
      /** The entry's destination. Every entry navigates: there are no menu-only labels. */
      routeLink: string;
      textLink: string;
      icon: string;
    }[] = [];

    if (this.isCompanyRole()) {
      // A plain link, like Compras and Recursos Humanos: Store Zones and Store Locations
      // used to hang from a caret here, and they are exactly the cards of the
      // `/companies` landing page this label navigates to, so nothing is stranded.
      menuItems.push({
        id: '2',
        routeLink: '/companies',
        textLink: 'Companies',
        icon: 'business',
      });
    }

    if (this.isSalesRole()) {
      menuItems.push({ id: '6', routeLink: '/sales', textLink: 'Sales', icon: 'point_of_sale' });
    }

    if (this.isAdmin()) {
      menuItems.push({
        id: '3',
        // `/products` is the area's hub: pressing Products shows its options (All Products, New Product,
        // Categories, Suppliers) without asking for a company first. The company is chosen inside All
        // Products and then travels as `?companyId=`, because a product belongs to one.
        routeLink: '/products',
        textLink: 'Products',
        icon: 'inventory_2',
      });
    }

    // Stock by store is the one variant screen that is not admin-only, so it cannot be a
    // child of Products: sales has a store and a real job there (per-store stock and
    // prices), while the products ABM stays admin-only. Gated on exactly the role pair
    // the backend authorises on the variant endpoints.
    //
    // It stays outside the company segment and this entry keeps pointing at it, because the read it
    // serves is store-addressed (`/api/product-variants/search?storeId=`): the page has no company of
    // its own and asks for one only to open a row in the product-scoped editor. Sending it through
    // `/products` instead would put this role's only entry point behind the company picker, whose
    // destination is the admin-only hub.
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '7',
        routeLink: '/products/variants',
        textLink: 'Stock por tienda',
        icon: 'storefront',
      });
    }

    // Compras is the one purchase entry a receiving-only user may see: the
    // purchases dashboard and its receipts area accept `lc-receiving`, while
    // Products, Users Admin and the orders routes stay admin-only.
    if (this.isAdmin() || this.isReceiving()) {
      menuItems.push({
        id: '4',
        routeLink: '/purchases',
        textLink: 'Compras',
        icon: 'shopping_cart',
      });
    }

    if (this.isAdmin()) {
      menuItems.push({
        id: '5',
        routeLink: '/users-admin',
        textLink: 'Users Admin',
        icon: 'admin_panel_settings',
      });
    }

    // The activities list and the week calendar are URL-only without an entry here, so a
    // scheduling reader has no rendered control reaching `/scheduling`. The entry is a
    // plain link to the activities list, which owns the calendar control
    // (`onOpenCalendar`), so the week calendar is one click further and the caret and its
    // panel are gone. The gate reuses the read roster constant as the single source of
    // truth shared with the route data.
    if (this.isSchedulingRead()) {
      menuItems.push({
        id: '8',
        routeLink: '/scheduling/list',
        textLink: 'Calendario y citas',
        icon: 'calendar_month',
      });
    }

    // Recursos Humanos is appended last so the pinned product-order relations are
    // untouched. Like Compras, it is a plain entry with a destination: the label
    // navigates to the `/hr` landing page, which lists the catalogs this feature has
    // shipped — Departamentos, Puestos and Empleados — as cards. The entry therefore
    // carries no `children` of its own (`hr-menu-entry-navigates-to-hr-landing` D1);
    // the earlier menu-only variant that made the label a submenu trigger is gone.
    // Its visibility is the union of the four HR write sets (D17):
    // anyone who can write in at least one HR catalog gets the entry, and each
    // screen then gates its own controls on the narrower list. The `/hr` route is
    // gated on that same union, so the page is visible exactly where the entry is,
    // and the three reads it links to gate themselves on their own sets.
    if (this.isHr()) {
      menuItems.push({
        id: '9',
        routeLink: '/hr',
        textLink: 'Recursos Humanos',
        icon: 'badge',
      });
    }

    // Reportes is the reports subtree, and the entry is offered to the two roles its parent route gate names —
    // `SALES_REPORT_ROLES` (`['lc-admin','lc-sales']`, `S10` of `odd/tasks/sales-report-by-item.md`). Its
    // destination is not the same for both, because the default child is the audit trail
    // (`GET /api/activity-logs`, `hasRole('lc-admin')`): an admin gets `/reports`, and a caller who cannot read
    // the audit trail gets `/reports/sales-cut`, since `/reports` would open a screen whose read answers 403 —
    // a menu entry that promises a screen the caller cannot read is the defect this entry exists to prevent.
    // Appended when it landed, so nothing above it moved, and its `id` is the next unused one after Recursos
    // Humanos.
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '10',
        routeLink: this.isAdmin() ? '/reports' : '/reports/sales-cut',
        textLink: 'Reportes',
        icon: 'assessment',
      });
    }

    // Configuración is the catalogs index, not a catalog of its own: one entry and one landing with a card
    // per catalog, because an entry per catalog would grow this menu linearly with every ABM the tree ships
    // (`S1`). Its gate is the same pair its one card's writes use, so the entry cannot offer a destination
    // the route refuses; `lc-tax` is the functional role those endpoints already authorise.
    if (this.isTaxRate()) {
      menuItems.push({
        id: '11',
        routeLink: '/configuration',
        textLink: 'Configuración',
        icon: 'settings',
      });
    }

    // Clientes es la pantalla del receptor: el listado de lectura sobre `GET /api/customers`, que está
    // gateado en `hasAnyRole('lc-admin','lc-sales')` en sus seis métodos. Los dos únicos roles que el
    // endpoint autoriza son los que ofrece la entrada, resueltas con los signals que ya existen
    // (`isAdmin()` / `isSalesRole()`, el mismo par que usa «Stock por tienda») — no se agrega un signal que
    // duplique uno. `contacts` no lo usa ningún vecino: `badge` es de Recursos Humanos, `business` de
    // Companies y `storefront` de Stock por tienda. Se agrega al final para no mover ninguna entrada
    // existente, con el siguiente id libre después de Configuración.
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '12',
        routeLink: '/customers',
        textLink: 'Clientes',
        icon: 'contacts',
      });
    }

    // Corte de ventas is the first of the reports under Reportes: the read-only cut of a range by store and
    // payment method (`S9` of `odd/tasks/sales-report-period-cut.md`). It is offered to the same pair the entry
    // above takes — `lc-admin` and `lc-sales` — because the parent `/reports` gate is `SALES_REPORT_ROLES` and
    // the cut's endpoint always admitted that pair; the parent gate being `lc-admin` only was the reason this
    // entry used to be admin-only, and that reason no longer holds (`S10` of
    // `odd/tasks/sales-report-by-item.md`). Appended when it landed, so nothing above it moved, with the next id
    // free after Clientes, and `summarize` is not the icon of any neighbour: `assessment` belongs to Reportes.
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '13',
        routeLink: '/reports/sales-cut',
        textLink: 'Corte de ventas',
        icon: 'summarize',
      });
    }

    // Ventas por ítem is the second report under Reportes: what each variant sold, what it left and the margin
    // where the ledger froze a cost (`S1` of `odd/tasks/sales-report-by-item.md`). Offered to the same pair as
    // the two entries above, because the parent gate is `SALES_REPORT_ROLES` and the endpoint is
    // `hasAnyRole('lc-admin','lc-sales')` — the two signals that already exist, not a new one. Appended at the
    // end so no existing entry moves, with the next free id after Corte de ventas, and `table_chart` is not the
    // icon of any neighbour: `assessment` belongs to Reportes and `summarize` to Corte de ventas. (It is no
    // longer the tail: `Impuestos y descuentos` was appended after it by its own slice.)
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '14',
        routeLink: '/reports/by-item',
        textLink: 'Ventas por ítem',
        icon: 'table_chart',
      });
    }

    // Impuestos y descuentos is the third report under Reportes: what was charged as tax by code and rate, and
    // what the discounts cost, split between what a promotion explains and what it does not (`T7` of
    // `odd/tasks/sales-report-tax-discount.md`). Offered to the same pair as the three entries above, because
    // the parent gate is `SALES_REPORT_ROLES` and the endpoint is `hasAnyRole('lc-admin','lc-sales')` — the two
    // signals that already exist, not a new one. Appended at the end so no existing entry moves, with the next
    // free id after Ventas por ítem, and `percent` is not the icon of any neighbour: `assessment` belongs to
    // Reportes, `summarize` to Corte de ventas and `table_chart` to Ventas por ítem. (It is no longer the
    // tail: `Ventas por cliente` was appended after it by its own slice.)
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '15',
        routeLink: '/reports/tax-discount',
        textLink: 'Impuestos y descuentos',
        icon: 'percent',
      });
    }

    // Ventas por cliente is the fourth report under Reportes: what each customer left, whether the range is new
    // business or the same people coming back, and the counter-sale bucket kept apart because it is not a
    // customer (`T6` of `odd/tasks/sales-report-by-customer.md`). Offered to the same pair as the four entries
    // above, because the parent gate is `SALES_REPORT_ROLES` and the endpoint is
    // `hasAnyRole('lc-admin','lc-sales')` — the two signals that already exist, not a new one. Appended at the
    // end so no existing entry moves, with the next free id after Impuestos y descuentos, and `groups` is not
    // the icon of any neighbour: `assessment` belongs to Reportes, `summarize` to Corte de ventas,
    // `table_chart` to Ventas por ítem, `percent` to Impuestos y descuentos and `contacts` to Clientes.
    if (this.isAdmin() || this.isSalesRole()) {
      menuItems.push({
        id: '16',
        routeLink: '/reports/by-customer',
        textLink: 'Ventas por cliente',
        icon: 'groups',
      });
    }

    return menuItems;
  });

  authenticated = signal(false);

  ngOnInit(): void {
    this.companyContext.loadCompanies();
  }

  constructor() {
    // Observe breakpoint changes
    this.breakpointObserver
      .observe([Breakpoints.Small, Breakpoints.XSmall])
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result) => {
        this.isSmallScreen.set(result.matches);
      });

    // Subscribe to keycloak events
    const keycloakEvent = this.keycloakSignal();
    if (keycloakEvent?.type === KeycloakEventType.Ready) {
      this.authenticated.set(this.keycloak.authenticated ?? false);
      this.updateUserFromToken();
    }

    effect(() => {
      const event = this.keycloakSignal();
      if (event?.type === KeycloakEventType.Ready) {
        this.authenticated.set(this.keycloak.authenticated ?? false);
        const token = this.keycloak.tokenParsed;
        const clientRoles: string[] = token?.resource_access?.['life-control-client']?.roles ?? [];
        this.isAdmin.set(clientRoles.includes('lc-admin'));
        this.isReceiving.set(clientRoles.includes(LC_RECEIVING));
        this.isCompanyRole.set(
          clientRoles.includes('lc-admin') ||
            clientRoles.includes('lc-company') ||
            clientRoles.includes('lc-company-country') ||
            clientRoles.includes('lc-company-region') ||
            clientRoles.includes('lc-company-zone') ||
            clientRoles.includes('lc-company-store'),
        );
        this.isSalesRole.set(clientRoles.includes('lc-sales') || clientRoles.includes('lc-admin'));
        this.isSchedulingRead.set(SCHEDULING_READ_ROLES.some((role) => clientRoles.includes(role)));
        this.isHr.set(HR_WRITE_ROLES.some((role) => clientRoles.includes(role)));
        this.isTaxRate.set(TAX_RATE_ROLES.some((role) => clientRoles.includes(role)));
        this.updateUserFromToken();
      }
      if (event?.type === KeycloakEventType.AuthLogout) {
        this.authenticated.set(false);
        this.isAdmin.set(false);
        this.isReceiving.set(false);
        this.isCompanyRole.set(false);
        this.isSalesRole.set(false);
        this.isSchedulingRead.set(false);
        this.isHr.set(false);
        this.isTaxRate.set(false);
        this.userName.set('');
      }
    });
  }

  /** Extract user display name from Keycloak token: name → preferred_username → empty */
  private updateUserFromToken(): void {
    const token = this.keycloak.tokenParsed;
    const name = (token?.['name'] as string) || (token?.['preferred_username'] as string) || '';
    this.userName.set(name);
  }

  toggleMenu(): void {
    this.showMenu.update((value) => !value);
  }

  login() {
    this.keycloak.login();
  }

  logout() {
    this.keycloak.logout();
  }

  /** Navigate to the user profile page */
  viewProfile(): void {
    this.router.navigate(['/profile']);
  }

  /** Navigate to profile edit page */
  editPreferences(): void {
    this.router.navigate(['/profile'], { queryParams: { edit: true } });
  }
}
