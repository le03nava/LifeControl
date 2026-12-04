import { Component, provideZonelessChangeDetection, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { provideLocationMocks } from '@angular/common/testing';
import { provideRouter, Router, RouterOutlet } from '@angular/router';
import { KEYCLOAK_EVENT_SIGNAL, KeycloakEventType } from 'keycloak-angular';
import Keycloak from 'keycloak-js';
import { of } from 'rxjs';
import { App } from '@app/app';
import { routes } from '@app/app.routes';
import { PublicInvoiceService } from './data/public-invoice.service';
import type { PublicTicketSummary } from './models/public-invoice.models';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';
const CLAIM_TOKEN = 'ticket-token-abc';

const SUMMARY: PublicTicketSummary = {
  orderNumber: 'V-000123',
  orderDate: '2026-12-04T10:15:00',
  status: 'COMPLETED',
  currency: 'MXN',
  subtotal: 1000,
  discountTotal: 0,
  taxTotal: 160,
  roundingAdjustment: 0,
  totalAmount: 1160,
  receiverDeclared: false,
};

/** A stand-in for every authenticated screen: what the shell has to keep rendering. */
@Component({ selector: 'app-shell-stub', template: '<p class="stub-page">pantalla</p>' })
class ShellStub {}

/**
 * The shell's half of `T3` (`odd/tasks/public-invoicing-page.md`): the printed ticket page renders **alone**.
 *
 * The customer holding the paper has no session, no company selection and no menu; a `<header>` with a user menu
 * and a Keycloak logout on a page anybody can open is chrome for a person who is not there. So the global shell
 * reads the deepest active route's `data.publicPage` and leaves that route without header, footer and the
 * toast/loading chrome — the flag lives on the route declaration, not on a second layout tree.
 */
describe('the application shell on the public page', () => {
  /** The Keycloak surface the header reads; nothing else in these two cases needs it. */
  function keycloakProviders(): Record<string, unknown>[] {
    return [
      {
        provide: Keycloak,
        useValue: {
          authenticated: false,
          login: vi.fn(),
          logout: vi.fn(),
          hasRealmRole: vi.fn().mockReturnValue(false),
        },
      },
      {
        provide: KEYCLOAK_EVENT_SIGNAL,
        useValue: signal({ type: KeycloakEventType.Ready, token: null }),
      },
    ];
  }

  async function renderAt(url: string): Promise<HTMLElement> {
    const fixture = TestBed.createComponent(App);
    const router = TestBed.inject(Router);

    await router.navigateByUrl(url);
    await settle(fixture);

    return fixture.nativeElement as HTMLElement;
  }

  /** One change-detection cycle plus the microtasks it schedules. */
  async function settle(fixture: ComponentFixture<App>): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** The shell's own elements, as the attributes its markup carries: `app.html` has to name them. */
  function shellPresence(dom: HTMLElement): {
    header: Element | null;
    footer: Element | null;
    toast: Element | null;
  } {
    return {
      header: dom.querySelector('header[app-header]'),
      footer: dom.querySelector('footer[app-footer]'),
      toast: dom.querySelector('app-notification-toast'),
    };
  }

  /** The outlet the routed pages render into, as the directive instance and the element it lives on. */
  function outletOf(fixture: ComponentFixture<App>): {
    directive: RouterOutlet;
    element: HTMLElement;
  } {
    const found = fixture.debugElement.query(By.directive(RouterOutlet));
    return {
      directive: found.componentInstance as RouterOutlet,
      element: found.nativeElement as HTMLElement,
    };
  }

  describe('on the printed ticket page', () => {
    beforeEach(async () => {
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [App],
        providers: [
          provideZonelessChangeDetection(),
          provideRouter(routes),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          {
            provide: PublicInvoiceService,
            useValue: { readTicket: () => of(SUMMARY), stampTicket: () => of(null) },
          },
          ...keycloakProviders(),
        ],
      }).compileComponents();
    });

    it('renders the page and none of the application chrome', async () => {
      const dom = await renderAt(`/factura/${COMPANY_ID}/${CLAIM_TOKEN}`);

      expect(dom.querySelector('app-ticket-invoice')).not.toBeNull();
      expect(shellPresence(dom)).toEqual({ header: null, footer: null, toast: null });
      // The outlet itself stays: it is the one the routed page renders into.
      expect(dom.querySelector('router-outlet')).not.toBeNull();
    });

    /**
     * The bootstrap tick, which is the tick `ApplicationRef._loadComponent` runs **before** the bootstrap listener
     * that starts the initial navigation. In it the router has matched nothing, so every answer derived from the
     * matched routes is a false negative — and a shell painted here is an operator's header on the ticket's page,
     * with its authenticated reads firing for a visitor who has no session.
     */
    it('paints none of the shell in the bootstrap tick, before the router has matched anything', async () => {
      const fixture = TestBed.createComponent(App);

      // Exactly one tick: the one the root component's first render is.
      fixture.detectChanges();

      const dom = fixture.nativeElement as HTMLElement;
      expect(shellPresence(dom)).toEqual({ header: null, footer: null, toast: null });
      // The outlet is still there, so the router can activate into it as soon as it matches.
      expect(dom.querySelector('router-outlet')).not.toBeNull();
    });

    it('crosses the boundary in one session without rebuilding the outlet', async () => {
      const fixture = TestBed.createComponent(App);
      const router = TestBed.inject(Router);
      const dom = (): HTMLElement => fixture.nativeElement as HTMLElement;

      await router.navigateByUrl('/');
      await settle(fixture);
      expect(shellPresence(dom()).header).not.toBeNull();
      const atHome = outletOf(fixture);

      await router.navigateByUrl(`/factura/${COMPANY_ID}/${CLAIM_TOKEN}`);
      await settle(fixture);
      expect(dom().querySelector('app-ticket-invoice')).not.toBeNull();
      expect(shellPresence(dom())).toEqual({ header: null, footer: null, toast: null });
      const atTicket = outletOf(fixture);

      await router.navigateByUrl('/');
      await settle(fixture);
      expect(shellPresence(dom())).toEqual({
        header: expect.anything(),
        footer: expect.anything(),
        toast: expect.anything(),
      });
      const backAtHome = outletOf(fixture);

      // The chrome coming and going must not touch the outlet: it sits outside every conditional, so the same
      // directive and the same element are still the ones rendering the pages.
      expect(atTicket.directive).toBe(atHome.directive);
      expect(backAtHome.directive).toBe(atHome.directive);
      expect(atTicket.element).toBe(atHome.element);
      expect(backAtHome.element).toBe(atHome.element);
    });
  });

  describe('on an authenticated route', () => {
    beforeEach(async () => {
      TestBed.resetTestingModule();
      await TestBed.configureTestingModule({
        imports: [App],
        providers: [
          provideZonelessChangeDetection(),
          provideRouter([{ path: '', component: ShellStub }]),
          provideLocationMocks(),
          provideHttpClient(withXhr()),
          ...keycloakProviders(),
        ],
      }).compileComponents();
    });

    it('still renders header, footer and the toast chrome', async () => {
      const dom = await renderAt('/');

      expect(dom.querySelector('.stub-page')).not.toBeNull();
      expect(shellPresence(dom)).toEqual({
        header: expect.anything(),
        footer: expect.anything(),
        toast: expect.anything(),
      });
    });

    it('paints none of the shell before the router has settled a navigation there either', async () => {
      const fixture = TestBed.createComponent(App);

      fixture.detectChanges();

      expect(shellPresence(fixture.nativeElement as HTMLElement)).toEqual({
        header: null,
        footer: null,
        toast: null,
      });
    });
  });
});
