import { provideLocationMocks } from '@angular/common/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { KEYCLOAK_EVENT_SIGNAL, KeycloakEventType } from 'keycloak-angular';
import { Header } from './header';
import Keycloak from 'keycloak-js';

describe('Header', () => {
  let keycloakMock: Partial<Keycloak>;

  /**
   * Set up the Header component with mocked Keycloak tokenParsed.
   * @param clientRoles - roles inside resource_access['life-control-client'].roles
   * @param extraTokenParsed - additional tokenParsed properties (e.g. realm_access for backward-compat tests)
   */
  const setup = (clientRoles: string[] = [], extraTokenParsed: Record<string, unknown> = {}) => {
    const tokenParsed =
      clientRoles.length > 0 || Object.keys(extraTokenParsed).length > 0
        ? {
            ...extraTokenParsed,
            resource_access: {
              ...((extraTokenParsed['resource_access'] as Record<string, unknown>) || {}),
              ...(clientRoles.length > 0 ? { 'life-control-client': { roles: clientRoles } } : {}),
            },
          }
        : undefined;

    keycloakMock = {
      login: vi.fn(),
      logout: vi.fn(),
      accountManagement: vi.fn(),
      hasRealmRole: vi.fn().mockReturnValue(false),
      tokenParsed: tokenParsed as Keycloak['tokenParsed'],
      authenticated: clientRoles.length > 0 || Object.keys(extraTokenParsed).length > 0,
    };

    // Create a keycloak event signal for the test
    const keycloakEventSignal = signal({
      type: KeycloakEventType.Ready,
      token: null,
    });

    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideLocationMocks(),
        provideHttpClient(withXhr()),
        { provide: Keycloak, useValue: keycloakMock },
        { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
      ],
    });

    const fixture = TestBed.createComponent(Header);
    const component = fixture.componentInstance;

    fixture.detectChanges();

    return { fixture, component };
  };

  /** The rendered `li.nav-item` whose text contains `text`, for DOM-level assertions. */
  const findNavItem = (fixture: ComponentFixture<Header>, text: string) =>
    Array.from(
      fixture.nativeElement.querySelectorAll('li.nav-item') as NodeListOf<HTMLElement>,
    ).find((li) => li.textContent?.includes(text));

  // ─── Menu items — basic structure ─────────────────────────────

  describe('menu items', () => {
    it('should not include expressions menu item after deletion', () => {
      const { component } = setup();
      const items = component.items();
      const expressionsItem = items.find((item) => item.routeLink === '/expressions');
      expect(expressionsItem).toBeUndefined();
    });

    it('should render home link in template', () => {
      const { fixture } = setup();
      const homeLink = fixture.nativeElement.querySelector('a[routerLink="/"]');
      expect(homeLink).toBeTruthy();
      expect(homeLink.textContent).toContain('Life Control');
    });
  });

  // ─── Companies menu gating (client roles) ─────────────────────

  describe('companies menu gating', () => {
    it('should show Companies menu when user has lc-admin client role', () => {
      const { component } = setup(['lc-admin']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(true);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
    });

    it('should show Companies menu when user has lc-company client role', () => {
      const { component } = setup(['lc-company']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
      expect(items.length).toBe(1); // Companies only
    });

    it('should show Companies menu when user has lc-company-country client role', () => {
      const { component } = setup(['lc-company-country']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
      expect(items.length).toBe(1); // Companies only
    });

    it('should NOT show the Companies menu for lc-company-read alone (S3: API access, no screen)', () => {
      // S3 of `odd/tasks/hierarchy-read-roles.md`: the role reaches the two
      // company reads and must never reach the administration screen. This pin
      // lives here because the menu is what makes the screen reachable; the
      // matching pin over the route gates is in `companies.routes.spec.ts`.
      const { component } = setup(['lc-company-read']);

      expect(component.isCompanyRole()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/companies')).toBe(false);
    });

    it('should show Companies + admin menus when user has lc-admin + lc-company-country', () => {
      const { component } = setup(['lc-admin', 'lc-company-country']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(true);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
      expect(items.some((i) => i.routeLink === '/users-admin')).toBe(true);
      // Fifteen: the thirteen entries plus `Impuestos y descuentos` and `Ventas por cliente`, which an admin
      // reaches as one of the two roles `SALES_REPORT_ROLES` names.
      expect(items.length).toBe(15); // Companies + Sales + Products + Stock by store + Purchases + Users Admin + Calendario y citas + Recursos Humanos + Reportes + Corte de ventas + Configuración + Clientes + Ventas por ítem + Impuestos y descuentos + Ventas por cliente
    });

    it('should NOT show Companies menu when user has no company client roles', () => {
      const { component } = setup([]);
      expect(component.isCompanyRole()).toBe(false);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeUndefined();
      expect(items.length).toBe(0); // No items (Home is rendered directly in template)
    });
  });

  // ─── Companies menu entry — no children ──────────────────────

  describe('companies menu entry', () => {
    it('should expose the Companies entry with no children', () => {
      const { component } = setup(['lc-admin']);
      const companiesItem = component.items().find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      // Store Zones and Store Locations are not menu children any more: the cards of
      // the `/companies` landing page own them, which is where the label navigates.
      expect(companiesItem).not.toHaveProperty('children');
    });

    it('should keep the Companies parent navigating to /companies (D7)', () => {
      const { component } = setup(['lc-admin']);
      const companiesItem = component.items().find((i) => i.id === '2');
      expect(companiesItem?.routeLink).toBe('/companies');
    });

    it.each([
      'lc-admin',
      'lc-company',
      'lc-company-country',
      'lc-company-region',
      'lc-company-zone',
      'lc-company-store',
    ])('should expose the Companies entry under company gating for %s', (role) => {
      const { component } = setup([role]);
      const companiesItem = component.items().find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.routeLink).toBe('/companies');
      expect(companiesItem).not.toHaveProperty('children');
    });

    it('should NOT expose the Companies entry when user has no company role', () => {
      const { component } = setup(['lc-sales']);
      const companiesItem = component.items().find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeUndefined();
    });

    it('should render no caret trigger for any entry', () => {
      // `lc-admin` renders every entry the menu can hold, so this instance covers them
      // all: no entry carries a caret or a panel of its own. Companies and Calendario y
      // citas reach their extra destinations from the pages their labels navigate to
      // (the `/companies` cards and the activities list).
      const { fixture } = setup(['lc-admin']);
      const triggers = fixture.nativeElement.querySelectorAll('.submenu-trigger');
      expect(triggers).toHaveLength(0);
    });

    it('should render no item whose own label opens a submenu', () => {
      // The label-as-trigger markup (`opensSubmenu`) existed only for the HR entry and
      // was removed with it. `lc-admin` renders every entry the menu can hold, so this
      // instance covers them all.
      const { fixture } = setup(['lc-admin']);
      expect(fixture.nativeElement.querySelectorAll('.nav-item-trigger')).toHaveLength(0);
    });

    it('should keep the Companies label as a link to /companies', () => {
      const { fixture } = setup(['lc-admin']);
      const companies = findNavItem(fixture, 'Companies');

      expect(companies?.querySelector('a')?.getAttribute('href')).toBe('/companies');
    });
  });

  // ─── Admin role visibility (client roles) — company-selector removed ───

  describe('admin role visibility', () => {
    it('should show Users Admin nav for lc-admin role', () => {
      const { component } = setup(['lc-admin']);
      expect(component.isAdmin()).toBe(true);
      expect(component.isCompanyRole()).toBe(true);
      const items = component.items();
      expect(items.some((i) => i.routeLink === '/users-admin')).toBe(true);
      expect(items.length).toBe(15); // Companies + Sales + Products + Stock by store + Purchases + Users Admin + Calendario y citas + Recursos Humanos + Reportes + Corte de ventas + Configuración + Clientes + Ventas por ítem + Impuestos y descuentos + Ventas por cliente
    });

    it('should NOT show Users Admin for lc-company role', () => {
      const { component } = setup(['lc-company']);
      expect(component.isAdmin()).toBe(false);
      expect(component.isCompanyRole()).toBe(true);
      const items = component.items();
      expect(items.some((i) => i.routeLink === '/users-admin')).toBe(false);
      expect(items.length).toBe(1); // Companies only
    });

    it('should hide Users Admin with no client roles', () => {
      const { component } = setup([]);
      expect(component.isAdmin()).toBe(false);
      expect(component.isCompanyRole()).toBe(false);
      const items = component.items();
      expect(items.some((i) => i.routeLink === '/users-admin')).toBe(false);
      expect(items.length).toBe(0); // No items (Home is rendered directly in template)
    });
  });

  // ─── No backward compat for Companies (old realm roles ignored) ─

  describe('no backward compat for companies', () => {
    it('should NOT show Companies menu when user has old realm roles but no client roles', () => {
      const { component } = setup([], {
        realm_access: { roles: ['life-control-admin', 'life-control-country'] },
      });
      expect(component.isCompanyRole()).toBe(false);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeUndefined();
      expect(items.length).toBe(0); // No items (Home is rendered directly in template)
    });
  });

  // ─── New company hierarchy roles (lc-company-region, lc-company-zone, lc-company-store) ─

  describe('region/zone/store company roles', () => {
    it('should show Companies menu when user has only lc-company-region role', () => {
      const { component } = setup(['lc-company-region']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
      expect(items.length).toBe(1); // Companies only
    });

    it('should show Companies menu when user has only lc-company-zone role', () => {
      const { component } = setup(['lc-company-zone']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
      expect(items.length).toBe(1); // Companies only
    });

    it('should show Companies menu when user has only lc-company-store role', () => {
      const { component } = setup(['lc-company-store']);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeDefined();
      expect(companiesItem?.textLink).toBe('Companies');
      expect(items.length).toBe(1); // Companies only
    });

    it('should NOT set isCompanyRole when user has no company hierarchy roles', () => {
      const { component } = setup(['lc-user']);
      expect(component.isCompanyRole()).toBe(false);
      expect(component.isAdmin()).toBe(false);
    });

    it('should reset isCompanyRole on AuthLogout event for lc-company-region user', () => {
      const keycloakEventSignal = signal({
        type: KeycloakEventType.Ready,
        token: null,
      });

      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: Keycloak,
            useValue: {
              login: vi.fn(),
              logout: vi.fn(),
              accountManagement: vi.fn(),
              hasRealmRole: vi.fn().mockReturnValue(false),
              tokenParsed: {
                resource_access: { 'life-control-client': { roles: ['lc-company-region'] } },
              },
              authenticated: true,
            } as Partial<Keycloak>,
          },
          { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
        ],
      });

      const fixture = TestBed.createComponent(Header);
      const component = fixture.componentInstance;
      fixture.detectChanges();

      // After Ready event, isCompanyRole should be true
      expect(component.isCompanyRole()).toBe(true);

      // Simulate AuthLogout event
      keycloakEventSignal.set({ type: KeycloakEventType.AuthLogout, token: null });
      fixture.detectChanges();

      // After logout, isCompanyRole should be false
      expect(component.isCompanyRole()).toBe(false);
      const items = component.items();
      const companiesItem = items.find((i) => i.routeLink === '/companies');
      expect(companiesItem).toBeUndefined();
    });
  });

  // ─── User menu (MatMenu) — NEW ──────────────────────────────────

  describe('user menu — userName signal', () => {
    it('should display user name from keycloak tokenParsed name', () => {
      const { component } = setup(['lc-admin'], {
        name: 'John Doe',
        preferred_username: 'jdoe',
        email: 'john@test.com',
      });
      expect(component.userName()).toBe('John Doe');
    });

    it('should fall back to preferred_username when name is missing', () => {
      const { component } = setup(['lc-company'], {
        preferred_username: 'jdoe',
        email: 'john@test.com',
      });
      expect(component.userName()).toBe('jdoe');
    });

    it('should show empty userName when not authenticated', () => {
      const { component } = setup([]);
      expect(component.userName()).toBe('');
    });

    it('should reset userName on logout', () => {
      const keycloakEventSignal = signal({
        type: KeycloakEventType.Ready,
        token: null,
      });

      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: Keycloak,
            useValue: {
              login: vi.fn(),
              logout: vi.fn(),
              accountManagement: vi.fn(),
              hasRealmRole: vi.fn().mockReturnValue(false),
              tokenParsed: {
                name: 'John Doe',
                preferred_username: 'jdoe',
                resource_access: {
                  'life-control-client': { roles: ['lc-admin'] },
                },
              },
              authenticated: true,
            } as Partial<Keycloak>,
          },
          { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
        ],
      });

      const fixture = TestBed.createComponent(Header);
      const component = fixture.componentInstance;
      fixture.detectChanges();

      // After Ready event, userName should be set
      expect(component.userName()).toBe('John Doe');

      // Simulate AuthLogout event
      keycloakEventSignal.set({ type: KeycloakEventType.AuthLogout, token: null });
      fixture.detectChanges();

      // After logout, userName should be reset
      expect(component.userName()).toBe('');
    });
  });

  describe('user menu — DOM', () => {
    it('should show user menu trigger when authenticated', () => {
      const { fixture } = setup(['lc-admin'], { name: 'John Doe' });
      const trigger = fixture.nativeElement.querySelector('.user-menu-trigger');
      expect(trigger).toBeTruthy();
    });

    it('should show user name in the trigger button', () => {
      const { fixture } = setup(['lc-admin'], { name: 'John Doe' });
      expect(fixture.nativeElement.textContent).toContain('John Doe');
    });

    it('should show Login button when unauthenticated', () => {
      const { fixture } = setup([]);
      const loginButton = fixture.nativeElement.querySelector('button[variant="primary"]');
      expect(loginButton).toBeTruthy();
      expect(fixture.nativeElement.textContent).toContain('Login');
    });

    it('should NOT show user menu trigger when unauthenticated', () => {
      const { fixture } = setup([]);
      const trigger = fixture.nativeElement.querySelector('.user-menu-trigger');
      expect(trigger).toBeFalsy();
    });

    it('should show account_circle icon in menu trigger', () => {
      const { fixture } = setup(['lc-admin'], { name: 'John Doe' });
      const icon = fixture.nativeElement.querySelector('.user-menu-trigger mat-icon');
      expect(icon).toBeTruthy();
    });
  });

  describe('user menu — actions', () => {
    it('viewProfile should navigate to /profile', () => {
      const { component } = setup(['lc-admin']);
      const router = TestBed.inject(Router);
      const navigateSpy = vi.spyOn(router, 'navigate');
      component.viewProfile();
      expect(navigateSpy).toHaveBeenCalledWith(['/profile']);
    });

    it('editPreferences should navigate to /profile?edit=true', () => {
      const { component } = setup(['lc-admin']);
      const router = TestBed.inject(Router);
      const navigateSpy = vi.spyOn(router, 'navigate');
      component.editPreferences();
      expect(navigateSpy).toHaveBeenCalledWith(['/profile'], { queryParams: { edit: true } });
    });

    it('logout should call keycloak.logout', () => {
      const { component } = setup(['lc-admin']);
      component.logout();
      expect(keycloakMock.logout).toHaveBeenCalled();
    });
  });

  // ─── Sales menu gating (lc-sales / lc-admin client roles from life-control-client) ─

  describe('sales menu gating', () => {
    it('should show Sales menu when user has lc-sales client role', () => {
      const { component } = setup(['lc-sales']);
      expect(component.isSalesRole()).toBe(true);
      const items = component.items();
      const salesItem = items.find((i) => i.routeLink === '/sales');
      expect(salesItem).toBeDefined();
      expect(salesItem?.textLink).toBe('Sales');
      expect(salesItem?.icon).toBe('point_of_sale');
    });

    it('should show Sales menu when user has only lc-sales role', () => {
      const { component } = setup(['lc-sales']);
      expect(component.isSalesRole()).toBe(true);
      expect(component.isCompanyRole()).toBe(false);
      expect(component.isAdmin()).toBe(false);
      const items = component.items();
      const salesItem = items.find((i) => i.routeLink === '/sales');
      expect(salesItem).toBeDefined();
      // Eight: Sales + Stock por tienda + Clientes, and the five reports the parent gate and the sales-report
      // endpoints admit the pair for (`Reportes`, `Corte de ventas`, `Ventas por ítem`, `Impuestos y
      // descuentos`, `Ventas por cliente`).
      expect(items.length).toBe(8); // Sales + Stock by store + Clientes + Reportes + Corte de ventas + Ventas por ítem + Impuestos y descuentos + Ventas por cliente
    });

    it('should NOT show Sales menu when user has no lc-sales role', () => {
      const { component } = setup(['lc-company']);
      expect(component.isSalesRole()).toBe(false);
      const items = component.items();
      const salesItem = items.find((i) => i.routeLink === '/sales');
      expect(salesItem).toBeUndefined();
    });

    it('should show Sales menu for lc-admin even without explicit lc-sales role', () => {
      const { component } = setup(['lc-admin'], {
        name: 'Admin User',
      });
      expect(component.isSalesRole()).toBe(true);
      expect(component.isAdmin()).toBe(true);
      const items = component.items();
      const salesItem = items.find((i) => i.routeLink === '/sales');
      expect(salesItem).toBeDefined();
    });

    it('should show Sales menu alongside Companies and Admin menus', () => {
      const { component } = setup(['lc-admin', 'lc-sales']);
      expect(component.isSalesRole()).toBe(true);
      expect(component.isCompanyRole()).toBe(true);
      expect(component.isAdmin()).toBe(true);
      const items = component.items();
      const salesItem = items.find((i) => i.routeLink === '/sales');
      expect(salesItem).toBeDefined();
      expect(items.length).toBe(15); // Companies + Sales + Products + Stock by store + Purchases + Users Admin + Calendario y citas + Recursos Humanos + Reportes + Corte de ventas + Configuración + Clientes + Ventas por ítem + Impuestos y descuentos + Ventas por cliente
    });

    it('should reset isSalesRole on AuthLogout event', () => {
      const keycloakEventSignal = signal({
        type: KeycloakEventType.Ready,
        token: null,
      });

      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: Keycloak,
            useValue: {
              login: vi.fn(),
              logout: vi.fn(),
              accountManagement: vi.fn(),
              hasRealmRole: vi.fn().mockReturnValue(false),
              tokenParsed: {
                resource_access: {
                  'life-control-client': { roles: ['lc-sales'] },
                },
              },
              authenticated: true,
            } as Partial<Keycloak>,
          },
          { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
        ],
      });

      const fixture = TestBed.createComponent(Header);
      const component = fixture.componentInstance;
      fixture.detectChanges();

      expect(component.isSalesRole()).toBe(true);

      keycloakEventSignal.set({ type: KeycloakEventType.AuthLogout, token: null });
      fixture.detectChanges();

      expect(component.isSalesRole()).toBe(false);
      const items = component.items();
      const salesItem = items.find((i) => i.routeLink === '/sales');
      expect(salesItem).toBeUndefined();
    });
  });

  // ─── Receiving menu gating (lc-receiving client role) ──────────

  // ─── Store-scoped stock entry (lc-admin / lc-sales, not the company roles) ────

  describe('stock by store menu gating', () => {
    it('should show the store-scoped stock entry for a sales-only user', () => {
      const { component } = setup(['lc-sales']);
      const stockItem = component.items().find((i) => i.routeLink === '/products/variants');

      expect(stockItem).toBeDefined();
      expect(stockItem?.textLink).toBe('Stock por tienda');
      expect(stockItem?.icon).toBe('storefront');
    });

    it('should show the store-scoped stock entry for an admin', () => {
      const { component } = setup(['lc-admin']);

      expect(component.items().some((i) => i.routeLink === '/products/variants')).toBe(true);
    });

    it('should NOT show the store-scoped stock entry to a company role', () => {
      // The company roles reach the store administration pages; the backend only
      // authorises lc-admin and lc-sales on the variant endpoints, so offering them the
      // entry would promise a screen the API refuses.
      const { component } = setup(['lc-company-store']);

      expect(component.items().some((i) => i.routeLink === '/products/variants')).toBe(false);
    });

    it('should NOT show the store-scoped stock entry to a receiving-only user', () => {
      const { component } = setup(['lc-receiving']);

      expect(component.items().some((i) => i.routeLink === '/products/variants')).toBe(false);
    });
  });

  describe('receiving menu gating', () => {
    it('should show only the Compras menu for a receiving-only user', () => {
      const { component } = setup(['lc-receiving']);
      expect(component.isReceiving()).toBe(true);
      expect(component.isAdmin()).toBe(false);

      const items = component.items();
      const comprasItem = items.find((i) => i.routeLink === '/purchases');
      expect(comprasItem).toBeDefined();
      expect(comprasItem?.textLink).toBe('Compras');
      expect(items.some((i) => i.routeLink === '/products')).toBe(false);
      expect(items.some((i) => i.routeLink === '/users-admin')).toBe(false);
      expect(items.length).toBe(1); // Compras only
    });

    it('should keep the admin menu unchanged: Products, Compras, Users Admin', () => {
      const { component } = setup(['lc-admin']);
      expect(component.isReceiving()).toBe(false);

      const routes = component.items().map((i) => i.routeLink);
      expect(routes).toContain('/products');
      expect(routes).toContain('/purchases');
      expect(routes).toContain('/users-admin');
      // Compras stays between Products and Users Admin for an admin.
      expect(routes.indexOf('/products')).toBeLessThan(routes.indexOf('/purchases'));
      expect(routes.indexOf('/purchases')).toBeLessThan(routes.indexOf('/users-admin'));
    });

    it('should reset isReceiving on AuthLogout event', () => {
      const keycloakEventSignal = signal({
        type: KeycloakEventType.Ready,
        token: null,
      });

      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: Keycloak,
            useValue: {
              login: vi.fn(),
              logout: vi.fn(),
              accountManagement: vi.fn(),
              hasRealmRole: vi.fn().mockReturnValue(false),
              tokenParsed: {
                resource_access: {
                  'life-control-client': { roles: ['lc-receiving'] },
                },
              },
              authenticated: true,
            } as Partial<Keycloak>,
          },
          { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
        ],
      });

      const fixture = TestBed.createComponent(Header);
      const component = fixture.componentInstance;
      fixture.detectChanges();

      expect(component.isReceiving()).toBe(true);

      keycloakEventSignal.set({ type: KeycloakEventType.AuthLogout, token: null });
      fixture.detectChanges();

      expect(component.isReceiving()).toBe(false);
      const comprasItem = component.items().find((i) => i.routeLink === '/purchases');
      expect(comprasItem).toBeUndefined();
    });
  });

  // ─── Scheduling menu gating (lc-admin / lc-scheduling / lc-scheduling-read) ───

  describe('scheduling menu gating', () => {
    it('should show the Calendario y citas entry with no children for a read user', () => {
      const { component } = setup(['lc-scheduling-read']);
      const items = component.items();

      // A scheduling-read-only user is in the read roster and in nothing else, so the
      // scheduling entry is the whole menu. It carries no children: Actividades is the
      // entry's own destination, and the calendar is reached from the activities list.
      expect(items).toHaveLength(1);
      expect(items[0]).toEqual({
        id: '8',
        routeLink: '/scheduling/list',
        textLink: 'Calendario y citas',
        icon: 'calendar_month',
      });
      expect(items[0]).not.toHaveProperty('children');
    });

    it('should render the Calendario y citas link for a scheduling-read user', () => {
      const { fixture } = setup(['lc-scheduling-read']);
      const navItems = Array.from(
        fixture.nativeElement.querySelectorAll('li.nav-item') as NodeListOf<HTMLElement>,
      );
      const parent = navItems.find((li) => li.textContent?.includes('Calendario y citas'));

      expect(parent).toBeDefined();
      expect(parent?.querySelector('a')).toBeTruthy();
    });

    it('should show the parent for the scheduling write role lc-scheduling', () => {
      const { component } = setup(['lc-scheduling']);
      expect(component.isSchedulingRead()).toBe(true);
      expect(component.items().some((i) => i.routeLink === '/scheduling/list')).toBe(true);
    });

    it('should show the parent for an admin', () => {
      const { component } = setup(['lc-admin']);
      expect(component.items().some((i) => i.routeLink === '/scheduling/list')).toBe(true);
    });

    it('should NOT show the parent for a sales-only user', () => {
      const { component } = setup(['lc-sales']);
      expect(component.isSchedulingRead()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/scheduling/list')).toBe(false);
    });

    it('should NOT show the parent for a receiving-only user', () => {
      const { component } = setup(['lc-receiving']);
      expect(component.isSchedulingRead()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/scheduling/list')).toBe(false);
    });

    it('should render the Calendario y citas label as a plain link with no caret', () => {
      const { fixture } = setup(['lc-admin']);
      const parent = findNavItem(fixture, 'Calendario y citas');

      expect(parent?.querySelector('a')?.getAttribute('href')).toBe('/scheduling/list');
      expect(parent?.querySelector('.submenu-trigger')).toBeNull();
      expect(parent?.querySelector('mat-menu')).toBeNull();
    });
  });

  // ─── HR menu gating (lc-admin / lc-department / lc-position / lc-seniority-level / lc-employee) ───

  describe('human resources menu entry', () => {
    it('should render the Recursos Humanos label as a link to /hr, like Compras', () => {
      const { fixture } = setup(['lc-department']);
      const parent = findNavItem(fixture, 'Recursos Humanos');

      expect(parent).toBeDefined();
      // The label navigates to the landing page that lists the three destinations, the
      // way `Compras` navigates to `/purchases`: no caret and no panel of its own.
      expect(parent?.querySelector('a')?.getAttribute('href')).toBe('/hr');
      expect(parent?.querySelector('.submenu-trigger')).toBeNull();
      expect(parent?.querySelector('.nav-item-trigger')).toBeNull();
      expect(parent?.querySelector('mat-menu')).toBeNull();
    });

    it('should show the Recursos Humanos link for a department user, as the whole menu', () => {
      const { component } = setup(['lc-department']);
      const items = component.items();

      // A department-only user is in the HR write union and in nothing else, so
      // the HR entry is the whole menu. It carries no children: the three
      // destinations are reached from `/hr`, which is the entry's destination.
      expect(items).toHaveLength(1);
      expect(items[0]).toEqual({
        id: '9',
        routeLink: '/hr',
        textLink: 'Recursos Humanos',
        icon: 'badge',
      });
    });

    it.each(['lc-department', 'lc-position', 'lc-seniority-level', 'lc-employee', 'lc-admin'])(
      'should show the Recursos Humanos link for %s',
      (role) => {
        const { component } = setup([role]);
        expect(component.isHr()).toBe(true);
        expect(component.items().some((i) => i.routeLink === '/hr')).toBe(true);
      },
    );

    it('should NOT carry HR children in the menu for an employee-only user', () => {
      const { component } = setup(['lc-employee']);
      expect(component.isHr()).toBe(true);

      const hrItem = component.items().find((item) => item.id === '9');
      expect(hrItem).not.toHaveProperty('children');
      // The three destinations are not menu children any more: the landing page owns
      // them, and no menu entry points at them directly.
      expect(component.items().some((i) => i.routeLink === '/hr/employees')).toBe(false);
    });

    it('should give every rendered entry a destination', () => {
      // `routeLink` is required again: no entry is menu-only, so every entry navigates.
      const { component } = setup(['lc-admin']);
      expect(component.items().every((item) => typeof item.routeLink === 'string')).toBe(true);
    });

    it('should NOT show the Recursos Humanos parent for an unrelated role', () => {
      const { component } = setup(['lc-sales']);
      expect(component.isHr()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/hr')).toBe(false);
    });

    it('should reset isHr on AuthLogout event', () => {
      const keycloakEventSignal = signal({
        type: KeycloakEventType.Ready,
        token: null,
      });

      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: Keycloak,
            useValue: {
              login: vi.fn(),
              logout: vi.fn(),
              accountManagement: vi.fn(),
              hasRealmRole: vi.fn().mockReturnValue(false),
              tokenParsed: {
                resource_access: { 'life-control-client': { roles: ['lc-department'] } },
              },
              authenticated: true,
            } as Partial<Keycloak>,
          },
          { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
        ],
      });

      const fixture = TestBed.createComponent(Header);
      const component = fixture.componentInstance;
      fixture.detectChanges();

      expect(component.isHr()).toBe(true);

      keycloakEventSignal.set({ type: KeycloakEventType.AuthLogout, token: null });
      fixture.detectChanges();

      expect(component.isHr()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/hr')).toBe(false);
    });
  });

  // ─── Reportes menu entry (activity log for admin, sales cut for sales) ────

  describe('reports menu entry', () => {
    it('should show Reportes to lc-admin, pointing at the audit trail', () => {
      const { component } = setup(['lc-admin']);
      const items = component.items();
      const reportsItem = items.find((i) => i.routeLink === '/reports');

      expect(reportsItem).toBeDefined();
      expect(reportsItem?.textLink).toBe('Reportes');
      expect(reportsItem?.icon).toBe('assessment');
      // The next unused id after `9` Recursos Humanos.
      expect(reportsItem?.id).toBe('10');
      // `/reports` is the audit trail, which is `hasRole('lc-admin')`: the admin is the caller that can read
      // it, so that is the destination the entry offers.
      expect(reportsItem?.routeLink).toBe('/reports');
      // Appended, not inserted: /hr still comes before it. It is no longer the last entry — `Configuración`
      // was appended after it by its own slice — so the claim pinned here is the relative order, not the tail.
      const hrIndex = items.findIndex((i) => i.routeLink === '/hr');
      const reportsIndex = items.findIndex((i) => i.routeLink === '/reports');
      expect(hrIndex).toBeGreaterThanOrEqual(0);
      expect(reportsIndex).toBeGreaterThan(hrIndex);
    });

    it('should offer Reportes to a sales-only caller, pointing at the sales cut instead of the audit trail', () => {
      // The `/reports` parent gate is `SALES_REPORT_ROLES` (`['lc-admin','lc-sales']`, `S10` of
      // `odd/tasks/sales-report-by-item.md`), so a sales caller reaches the subtree; the default child is the
      // audit trail, whose endpoint is `hasRole('lc-admin')` and would answer this caller with a 403 inside the
      // screen. The entry therefore points at the cut, which the same pair admits.
      const { fixture, component } = setup(['lc-sales']);

      expect(component.isAdmin()).toBe(false);
      const reportsItem = component.items().find((i) => i.textLink === 'Reportes');
      expect(reportsItem).toBeDefined();
      expect(reportsItem?.routeLink).toBe('/reports/sales-cut');
      expect(reportsItem?.id).toBe('10');
      // The rendered label carries that destination: a sales caller has a control, not just a URL.
      const entry = findNavItem(fixture, 'Reportes');
      expect(entry?.querySelector('a')?.getAttribute('href')).toBe('/reports/sales-cut');
    });

    it('should NOT show Reportes to a role outside the report pair', () => {
      // `lc-company` holds neither `lc-admin` nor `lc-sales`, so neither the parent gate nor the endpoints
      // admit it, and no entry pointing into the reports subtree appears under another name either.
      const { component } = setup(['lc-company']);

      expect(component.isAdmin()).toBe(false);
      expect(component.isSalesRole()).toBe(false);
      expect(component.items().some((i) => i.routeLink.startsWith('/reports'))).toBe(false);
    });

    it('should keep every pre-existing entry and its id in the order they had', () => {
      // PRESERVE pin for the menu these entries were appended to: adding Reportes, Configuración, Corte de
      // ventas and then Ventas por ítem must not reorder, re-id or drop an entry that was already there.
      const { component } = setup(['lc-admin']);
      const items = component.items();

      expect(items.map((i) => i.id)).toEqual([
        '2',
        '6',
        '3',
        '7',
        '4',
        '5',
        '8',
        '9',
        '10',
        '11',
        '12',
        '13',
        '14',
        '15',
        '16',
      ]);
      expect(items.map((i) => i.routeLink)).toEqual([
        '/companies',
        '/sales',
        '/products',
        '/products/variants',
        '/purchases',
        '/users-admin',
        '/scheduling/list',
        '/hr',
        '/reports',
        '/configuration',
        '/customers',
        '/reports/sales-cut',
        '/reports/by-item',
        '/reports/tax-discount',
        '/reports/by-customer',
      ]);
    });

    it('should offer Corte de ventas to lc-admin with the next free id of its slice', () => {
      const { component } = setup(['lc-admin']);
      const items = component.items();
      const routes = items.map((i) => i.routeLink);
      const salesCut = items.find((i) => i.routeLink === '/reports/sales-cut');

      expect(salesCut).toBeDefined();
      expect(salesCut?.textLink).toBe('Corte de ventas');
      // The next unused id after `12` Clientes; the Reports entry keeps `10`.
      expect(salesCut?.id).toBe('13');
      expect(items.find((i) => i.routeLink === '/reports')?.id).toBe('10');
      // Appended when it landed, not inserted: every entry above it kept its position, and the three reports
      // that landed after it were appended behind it — so the claim pinned here is the relative order, not the
      // tail, which keeps moving with each slice.
      expect(routes.indexOf('/reports/sales-cut')).toBe(routes.indexOf('/customers') + 1);
      expect(routes.indexOf('/reports/by-item')).toBe(routes.indexOf('/reports/sales-cut') + 1);
    });

    it('should offer Corte de ventas to a sales-only caller, the other role of the parent gate', () => {
      // The reason it used to be admin-only is gone: the `/reports` parent gate is `SALES_REPORT_ROLES`
      // (`['lc-admin','lc-sales']`, `S10` of `odd/tasks/sales-report-by-item.md`) and the cut's endpoint always
      // admitted that pair, so the entry and the route name the same two roles.
      //
      // It is found by its own `id` and not by `routeLink`, because for this caller `Reportes` points at the same
      // screen — the audit trail is admin-only, so that is the destination the entry above offers a sales caller.
      // Two labels, one destination, and each still an entry of its own.
      const { component } = setup(['lc-sales']);

      expect(component.isSalesRole()).toBe(true);
      expect(component.isAdmin()).toBe(false);
      const salesCut = component.items().find((i) => i.id === '13');
      expect(salesCut).toBeDefined();
      expect(salesCut?.textLink).toBe('Corte de ventas');
      expect(salesCut?.routeLink).toBe('/reports/sales-cut');
    });

    it('should render the Corte de ventas label as a link to the cut, with no caret and no panel', () => {
      const { fixture } = setup(['lc-admin']);
      const entry = findNavItem(fixture, 'Corte de ventas');

      expect(entry).toBeDefined();
      expect(entry?.querySelector('a')?.getAttribute('href')).toBe('/reports/sales-cut');
      expect(entry?.querySelector('.submenu-trigger')).toBeNull();
      expect(entry?.querySelector('mat-menu')).toBeNull();
    });
  });

  // ─── Ventas por ítem menu entry (lc-admin / lc-sales, SALES_REPORT_ROLES) ───

  describe('sales by item menu entry', () => {
    it('should offer Ventas por ítem to lc-admin, appended with the next free id of its slice', () => {
      const { component } = setup(['lc-admin']);
      const items = component.items();
      const byItem = items.find((i) => i.routeLink === '/reports/by-item');

      expect(byItem).toBeDefined();
      expect(byItem?.textLink).toBe('Ventas por ítem');
      // The next unused id after `13` Corte de ventas. `table_chart` is not the icon of any neighbouring
      // entry: `assessment` belongs to Reportes and `summarize` to Corte de ventas.
      expect(byItem?.id).toBe('14');
      expect(byItem?.icon).toBe('table_chart');
      // Appended when it landed, so no entry that was already there moved. `Impuestos y descuentos` and then
      // `Ventas por cliente` were appended after it by their own slices, so the claim pinned here is the
      // relative order, not the tail.
      const items2 = items.map((i) => i.routeLink);
      expect(items2.indexOf('/reports/by-item')).toBe(items2.indexOf('/reports/sales-cut') + 1);
      expect(items2.indexOf('/reports/tax-discount')).toBe(items2.indexOf('/reports/by-item') + 1);
    });

    it('should offer Ventas por ítem to lc-sales, the other role the route and the endpoint name', () => {
      // `GET /sales-reports/by-item` is `hasAnyRole('lc-admin','lc-sales')` and the parent `/reports` gate is
      // the same pair, so a sales-only caller reaches the screen and must reach it from the menu.
      const { component } = setup(['lc-sales']);

      expect(component.isAdmin()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/reports/by-item')).toBe(true);
    });

    it('should NOT offer Ventas por ítem to a role outside the report pair', () => {
      const { component } = setup(['lc-company']);

      expect(component.items().some((i) => i.routeLink === '/reports/by-item')).toBe(false);
    });

    it('should render the Ventas por ítem label as a link to the report, with no caret and no panel', () => {
      const { fixture } = setup(['lc-sales']);
      const entry = findNavItem(fixture, 'Ventas por ítem');

      expect(entry).toBeDefined();
      expect(entry?.querySelector('a')?.getAttribute('href')).toBe('/reports/by-item');
      expect(entry?.querySelector('.submenu-trigger')).toBeNull();
      expect(entry?.querySelector('mat-menu')).toBeNull();
    });
  });

  // ─── Impuestos y descuentos menu entry (lc-admin / lc-sales, SALES_REPORT_ROLES) ───

  describe('tax and discount menu entry', () => {
    it('should offer Impuestos y descuentos to lc-admin, appended last with the next free id', () => {
      const { component } = setup(['lc-admin']);
      const items = component.items();
      const entry = items.find((i) => i.routeLink === '/reports/tax-discount');

      expect(entry).toBeDefined();
      expect(entry?.textLink).toBe('Impuestos y descuentos');
      // The next unused id after `14` Ventas por ítem. `percent` is not the icon of any neighbouring entry:
      // `assessment` belongs to Reportes, `summarize` to Corte de ventas and `table_chart` to Ventas por ítem.
      expect(entry?.id).toBe('15');
      expect(entry?.icon).toBe('percent');
      // Appended at the end when it landed, so no entry that was already there moved. `Ventas por cliente` was
      // appended after it by its own slice, so the claim pinned here is the relative order, not the tail.
      const routeLinks = items.map((i) => i.routeLink);
      expect(routeLinks.indexOf('/reports/tax-discount')).toBe(
        routeLinks.indexOf('/reports/by-item') + 1,
      );
    });

    it('should offer Impuestos y descuentos to lc-sales, the other role the route and the endpoint name', () => {
      // `GET /sales-reports/tax-discount` is `hasAnyRole('lc-admin','lc-sales')` and the parent `/reports` gate
      // is the same pair, so a sales-only caller reaches the screen and must reach it from the menu.
      const { component } = setup(['lc-sales']);

      expect(component.isAdmin()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/reports/tax-discount')).toBe(true);
    });

    it('should NOT offer Impuestos y descuentos to a role outside the report pair', () => {
      const { component } = setup(['lc-company']);

      expect(component.items().some((i) => i.routeLink === '/reports/tax-discount')).toBe(false);
    });

    it('should render the Impuestos y descuentos label as a link to the report, with no caret and no panel', () => {
      const { fixture } = setup(['lc-sales']);
      const entry = findNavItem(fixture, 'Impuestos y descuentos');

      expect(entry).toBeDefined();
      expect(entry?.querySelector('a')?.getAttribute('href')).toBe('/reports/tax-discount');
      expect(entry?.querySelector('.submenu-trigger')).toBeNull();
      expect(entry?.querySelector('mat-menu')).toBeNull();
    });
  });

  // ─── Ventas por cliente menu entry (lc-admin / lc-sales, SALES_REPORT_ROLES) ───

  describe('sales by customer menu entry', () => {
    it('should offer Ventas por cliente to lc-admin, appended last with the next free id', () => {
      const { component } = setup(['lc-admin']);
      const items = component.items();
      const entry = items.find((i) => i.routeLink === '/reports/by-customer');

      expect(entry).toBeDefined();
      expect(entry?.textLink).toBe('Ventas por cliente');
      // The next unused id after `15` Impuestos y descuentos. `groups` is not the icon of any neighbouring
      // entry: `assessment` belongs to Reportes, `summarize` to Corte de ventas, `table_chart` to Ventas por
      // ítem, `percent` to Impuestos y descuentos and `contacts` to Clientes.
      expect(entry?.id).toBe('16');
      expect(entry?.icon).toBe('groups');
      // Appended at the end, so no entry that was already there moved.
      expect(items[items.length - 1].routeLink).toBe('/reports/by-customer');
      const routeLinks = items.map((i) => i.routeLink);
      expect(routeLinks.indexOf('/reports/by-customer')).toBe(
        routeLinks.indexOf('/reports/tax-discount') + 1,
      );
    });

    it('should offer Ventas por cliente to lc-sales, the other role the route and the endpoint name', () => {
      // `GET /sales-reports/by-customer` is `hasAnyRole('lc-admin','lc-sales')` and the parent `/reports` gate
      // is the same pair, so a sales-only caller reaches the screen and must reach it from the menu.
      const { component } = setup(['lc-sales']);

      expect(component.isAdmin()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/reports/by-customer')).toBe(true);
    });

    it('should NOT offer Ventas por cliente to a role outside the report pair', () => {
      const { component } = setup(['lc-company']);

      expect(component.items().some((i) => i.routeLink === '/reports/by-customer')).toBe(false);
    });

    it('should render the Ventas por cliente label as a link to the report, with no caret and no panel', () => {
      const { fixture } = setup(['lc-sales']);
      const entry = findNavItem(fixture, 'Ventas por cliente');

      expect(entry).toBeDefined();
      expect(entry?.querySelector('a')?.getAttribute('href')).toBe('/reports/by-customer');
      expect(entry?.querySelector('.submenu-trigger')).toBeNull();
      expect(entry?.querySelector('mat-menu')).toBeNull();
    });
  });

  // ─── Configuración entry ──────────────────────────────────────

  describe('configuration menu entry', () => {
    it('should offer Configuración to a holder of lc-tax, the role the tax-rate writes use', () => {
      const { component } = setup(['lc-tax']);

      expect(component.isTaxRate()).toBe(true);
      const entry = component.items().find((i) => i.routeLink === '/configuration');
      expect(entry?.textLink).toBe('Configuración');
      // `lc-tax` is a functional role, not an administration one: the only entry it
      // grants is the one it exists for.
      expect(component.items().length).toBe(1);
    });

    it('should not offer Configuración to a company role that cannot write a rate', () => {
      const { component } = setup(['lc-company']);

      expect(component.isTaxRate()).toBe(false);
      expect(component.items().some((i) => i.routeLink === '/configuration')).toBe(false);
    });

    it('should render the entry as a link to the landing, never as a submenu trigger', () => {
      const { fixture } = setup(['lc-admin']);
      const link = findNavItem(fixture, 'Configuración')?.querySelector('a');

      expect(link?.getAttribute('href')).toBe('/configuration');
    });
  });

  // ─── Clientes menu entry (lc-admin / lc-sales, the CustomerController pair) ───

  describe('customers menu entry', () => {
    it('should offer Clientes to lc-admin, the first of the two roles the customer endpoints name', () => {
      const { component } = setup(['lc-admin']);
      const entry = component.items().find((i) => i.routeLink === '/customers');

      expect(entry).toBeDefined();
      expect(entry?.textLink).toBe('Clientes');
      // `contacts` is not the icon of any neighbouring entry: `badge` belongs to Recursos
      // Humanos, `business` to Companies and `storefront` to Stock por tienda.
      expect(entry?.icon).toBe('contacts');
    });

    it('should offer Clientes to lc-sales, the other role `@PreAuthorize` admits', () => {
      // `CustomerController` gates all six methods on `hasAnyRole('lc-admin','lc-sales')`, so a
      // sales-only user reaches the endpoint and must therefore reach its screen (S3).
      const { component } = setup(['lc-sales']);

      expect(component.isSalesRole()).toBe(true);
      expect(component.items().some((i) => i.routeLink === '/customers')).toBe(true);
    });

    it('should NOT offer Clientes to a company role, which the endpoint refuses', () => {
      const { component } = setup(['lc-company']);

      expect(component.items().some((i) => i.routeLink === '/customers')).toBe(false);
    });

    it('should NOT offer Clientes to an unauthenticated user', () => {
      const { component } = setup([]);

      expect(component.items().some((i) => i.routeLink === '/customers')).toBe(false);
    });

    it('should render the Clientes label as a link to /customers, with no caret and no panel', () => {
      const { fixture } = setup(['lc-sales']);
      const entry = findNavItem(fixture, 'Clientes');

      expect(entry).toBeDefined();
      expect(entry?.querySelector('a')?.getAttribute('href')).toBe('/customers');
      expect(entry?.querySelector('.submenu-trigger')).toBeNull();
      expect(entry?.querySelector('mat-menu')).toBeNull();
    });

    it('should keep the Sales entry reachable for a sales user, beside Clientes', () => {
      // PRESERVE: the pair that already shared this gate keeps its entry and its order.
      const { component } = setup(['lc-sales']);
      const routes = component.items().map((i) => i.routeLink);

      expect(routes).toContain('/sales');
      expect(routes).toContain('/customers');
      expect(routes.indexOf('/sales')).toBeLessThan(routes.indexOf('/customers'));
    });

    it('should drop Clientes on AuthLogout, like the other role-gated entries', () => {
      const keycloakEventSignal = signal({
        type: KeycloakEventType.Ready,
        token: null,
      });

      TestBed.configureTestingModule({
        providers: [
          provideRouter([]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: Keycloak,
            useValue: {
              login: vi.fn(),
              logout: vi.fn(),
              accountManagement: vi.fn(),
              hasRealmRole: vi.fn().mockReturnValue(false),
              tokenParsed: {
                resource_access: { 'life-control-client': { roles: ['lc-sales'] } },
              },
              authenticated: true,
            } as Partial<Keycloak>,
          },
          { provide: KEYCLOAK_EVENT_SIGNAL, useValue: keycloakEventSignal },
        ],
      });

      const fixture = TestBed.createComponent(Header);
      const component = fixture.componentInstance;
      fixture.detectChanges();

      expect(component.items().some((i) => i.routeLink === '/customers')).toBe(true);

      keycloakEventSignal.set({ type: KeycloakEventType.AuthLogout, token: null });
      fixture.detectChanges();

      expect(component.items().some((i) => i.routeLink === '/customers')).toBe(false);
    });
  });
});
