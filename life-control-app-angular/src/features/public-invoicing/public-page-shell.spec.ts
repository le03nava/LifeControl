import { Component, provideZonelessChangeDetection, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { provideLocationMocks } from '@angular/common/testing';
import { provideRouter, Router } from '@angular/router';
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
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    return fixture.nativeElement as HTMLElement;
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
      // The shell's own elements, as the attributes its markup carries: the page has a `<header>` of its own.
      expect(dom.querySelector('header[app-header]')).toBeNull();
      expect(dom.querySelector('footer[app-footer]')).toBeNull();
      expect(dom.querySelector('app-notification-toast')).toBeNull();
      // The outlet itself stays: it is the one the routed page renders into.
      expect(dom.querySelector('router-outlet')).not.toBeNull();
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
      expect(dom.querySelector('header[app-header]')).not.toBeNull();
      expect(dom.querySelector('footer[app-footer]')).not.toBeNull();
      expect(dom.querySelector('app-notification-toast')).not.toBeNull();
    });
  });
});
