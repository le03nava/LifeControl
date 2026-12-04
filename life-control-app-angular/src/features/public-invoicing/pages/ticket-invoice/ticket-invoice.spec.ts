import { ComponentFixture, TestBed } from '@angular/core/testing';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';
import { TicketInvoice } from './ticket-invoice';
import { PublicInvoiceService } from '../../data/public-invoice.service';
import type { PublicInvoice, PublicTicketSummary } from '../../models/public-invoice.models';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';
const CLAIM_TOKEN = 'ticket-token-abc';
const OBJECT_URL = 'blob:factura-ticket';
/** The one sentence the page owns for the quota (`429`), whichever of its two calls hits it. */
const TOO_MANY_REQUESTS_COPY =
  'Hicimos demasiados intentos seguidos. Esperá unos segundos y volvé a intentar.';
const XML_BODY = '<?xml version="1.0"?><cfdi:Comprobante Folio="V-000123" />';

const FACTS = {
  rfc: 'XAXX010101000',
  legalName: 'Cliente de Prueba SA de CV',
  regimenFiscal: '601',
  fiscalZipCode: '06600',
  defaultUsoCfdi: 'G03',
};

/**
 * The page a printed ticket's QR opens (`S4`–`S6`, `T3` of `odd/tasks/public-invoicing-page.md`).
 *
 * What this spec holds the page to, in the order the customer meets it: the summary of the sale with **the
 * document's own money and currency**, the five fiscal facts (or the reason there is nothing to ask), the issue
 * action, and the stamped result — the fiscal UUID, the stamp time and the XML as a **download**, never rendered.
 *
 * The two answers that are not failures one by one: a `404` on the read means the ticket is not invoiceable, and
 * a `200` on the stamp means this ticket already stamped the document. Both are stated as sentences, and neither
 * may surface as an empty box or as the interceptor's toast.
 */
describe('TicketInvoice', () => {
  let fixture: ComponentFixture<TicketInvoice>;
  let readTicket: ReturnType<typeof vi.fn>;
  let stampTicket: ReturnType<typeof vi.fn>;
  let createObjectURL: ReturnType<typeof vi.fn>;
  let revokeObjectURL: ReturnType<typeof vi.fn>;
  let clickedAnchors: HTMLAnchorElement[];

  function summary(overrides: Partial<PublicTicketSummary> = {}): PublicTicketSummary {
    return {
      orderNumber: 'V-000123',
      orderDate: '2026-12-04T10:15:00',
      status: 'COMPLETED',
      currency: 'USD',
      subtotal: 1000,
      discountTotal: 25,
      taxTotal: 156,
      roundingAdjustment: 0.2,
      totalAmount: 1131.2,
      receiverDeclared: false,
      ...overrides,
    };
  }

  function invoice(overrides: Partial<PublicInvoice> = {}): PublicInvoice {
    return {
      documentId: 'd0c00000-0000-4000-8000-000000000001',
      status: 'STAMPED',
      uuidFiscal: '1b1e0000-0000-4000-8000-00000000000f',
      stampedAt: '2026-12-04T18:30:00-06:00',
      xml: XML_BODY,
      stampedByThisAttempt: true,
      ...overrides,
    };
  }

  function apiFailure(status: number, body: unknown): HttpErrorResponse {
    return new HttpErrorResponse({ status, statusText: `${status}`, error: body });
  }

  beforeEach(() => {
    readTicket = vi.fn<() => Observable<PublicTicketSummary | null>>(() => of(summary()));
    stampTicket = vi.fn(() => of(invoice()));

    clickedAnchors = [];
    createObjectURL = vi.fn(() => OBJECT_URL);
    revokeObjectURL = vi.fn();
    // jsdom implements neither half of the object-URL API; the page hands the XML off through both.
    Object.defineProperty(URL, 'createObjectURL', {
      configurable: true,
      writable: true,
      value: createObjectURL,
    });
    Object.defineProperty(URL, 'revokeObjectURL', {
      configurable: true,
      writable: true,
      value: revokeObjectURL,
    });

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [TicketInvoice],
      providers: [
        { provide: PublicInvoiceService, useValue: { readTicket, stampTicket } },
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: convertToParamMap({ companyId: COMPANY_ID, claimToken: CLAIM_TOKEN }),
            },
          },
        },
      ],
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
    Reflect.deleteProperty(URL, 'createObjectURL');
    Reflect.deleteProperty(URL, 'revokeObjectURL');
  });

  async function render(): Promise<void> {
    fixture = TestBed.createComponent(TicketInvoice);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Waits one macrotask, which is the boundary the object URL's revoke is deferred past. */
  function nextTask(): Promise<void> {
    return new Promise((resolve) => setTimeout(resolve, 0));
  }

  function host(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function text(): string {
    return host().textContent ?? '';
  }

  function byTestId(testId: string): HTMLElement | null {
    return host().querySelector<HTMLElement>(`[data-testid="${testId}"]`);
  }

  async function click(testId: string): Promise<void> {
    byTestId(testId)?.click();
    await settle();
  }

  /** Fills the four text facts the way a customer does — through the controls, not through the group. */
  function typeInto(control: string, value: string): void {
    const input = host().querySelector<HTMLInputElement>(`[formcontrolname="${control}"]`);
    if (!input) {
      throw new Error(`the receiver form renders no \`${control}\` control`);
    }
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  async function clickIssueWithoutFacts(): Promise<void> {
    await click('issue-invoice');
  }

  async function fillTheFiveFacts(): Promise<void> {
    typeInto('rfc', FACTS.rfc);
    typeInto('legalName', FACTS.legalName);
    typeInto('fiscalZipCode', FACTS.fiscalZipCode);
    // The two catalog facts are selects, so the group is the honest way to type them.
    fixture.componentInstance.form.controls.regimenFiscal.setValue(FACTS.regimenFiscal);
    fixture.componentInstance.form.controls.defaultUsoCfdi.setValue(FACTS.defaultUsoCfdi);
    await settle();
  }

  describe('the summary', () => {
    it('reads the ticket the path names', async () => {
      await render();

      expect(readTicket).toHaveBeenCalledWith(COMPANY_ID, CLAIM_TOKEN);
    });

    it('renders the sale with money in the document currency and a stated date format', async () => {
      await render();

      expect(byTestId('ticket-order-number')?.textContent).toContain('V-000123');
      expect(byTestId('ticket-order-date')?.textContent).toContain('04/12/2026');
      // `MoneyPipe` with the summary's own currency: `USD`, never the app's default `MXN`.
      expect(byTestId('ticket-subtotal')?.textContent).toContain('1,000.0000');
      expect(byTestId('ticket-discount')?.textContent).toContain('25.0000');
      expect(byTestId('ticket-tax')?.textContent).toContain('156.0000');
      expect(byTestId('ticket-rounding')?.textContent).toContain('0.2000');
      expect(byTestId('ticket-total')?.textContent).toContain('1,131.2000');
      expect(byTestId('ticket-total')?.textContent).toContain('USD');
    });
  });

  describe('the receiver facts', () => {
    it('asks for the five fiscal facts when the sale declares no receiver', async () => {
      await render();

      expect(byTestId('receiver-form')).not.toBeNull();
      for (const fact of ['rfc', 'legalName', 'regimenFiscal', 'fiscalZipCode', 'defaultUsoCfdi']) {
        expect(fixture.componentInstance.form.contains(fact)).toBe(true);
      }
    });

    it('hides the form and explains that the sale already declares a receiver', async () => {
      readTicket.mockReturnValue(of(summary({ receiverDeclared: true })));

      await render();

      expect(byTestId('receiver-form')).toBeNull();
      expect(byTestId('receiver-declared')?.textContent).toContain('ya declara un receptor');
      expect(byTestId('receiver-declared')?.textContent).toContain('se emitirá a su nombre');
      // Nothing is asked, so the action stays: the invoice is issued to the sale's own receiver.
      expect(byTestId('issue-invoice')).not.toBeNull();
    });

    it('names the missing fact in Spanish and sends nothing', async () => {
      await render();

      await clickIssueWithoutFacts();

      expect(stampTicket).not.toHaveBeenCalled();
      const refusal = byTestId('receiver-facts-error')?.textContent ?? '';
      expect(refusal).toContain('Falta el RFC');
      expect(refusal).toContain('Falta la razón social');
      expect(refusal).toContain('Falta el régimen fiscal');
      expect(refusal).toContain('Falta el código postal fiscal');
      expect(refusal).toContain('Falta el uso de CFDI');
    });

    it('sends exactly the five facts and no customer id', async () => {
      await render();
      await fillTheFiveFacts();

      await click('issue-invoice');

      expect(stampTicket).toHaveBeenCalledTimes(1);
      const [companyId, claimToken, body] = stampTicket.mock.calls[0] as [
        string,
        string,
        Record<string, string>,
      ];
      expect(companyId).toBe(COMPANY_ID);
      expect(claimToken).toBe(CLAIM_TOKEN);
      expect(body).toEqual(FACTS);
      expect(Object.keys(body).sort()).toEqual([
        'defaultUsoCfdi',
        'fiscalZipCode',
        'legalName',
        'regimenFiscal',
        'rfc',
      ]);
    });

    it('sends no body when the sale declares its own receiver', async () => {
      readTicket.mockReturnValue(of(summary({ receiverDeclared: true })));
      await render();

      await click('issue-invoice');

      expect(stampTicket).toHaveBeenCalledWith(COMPANY_ID, CLAIM_TOKEN, null);
    });
  });

  describe('the stamped result', () => {
    it('shows the fiscal UUID and the stamp time of the document this attempt stamped', async () => {
      await render();
      await fillTheFiveFacts();

      await click('issue-invoice');

      expect(byTestId('stamped-uuid')?.textContent).toContain(
        '1b1e0000-0000-4000-8000-00000000000f',
      );
      expect(byTestId('stamped-at')?.textContent).toContain(
        new DatePipe('en-US').transform('2026-12-04T18:30:00-06:00', 'dd/MM/yyyy HH:mm'),
      );
    });

    it('offers the CFDI XML as a download of the bytes the API returned, never rendered', async () => {
      vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
        this: HTMLAnchorElement,
      ): void {
        clickedAnchors.push(this);
      });
      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      await click('download-xml');

      expect(createObjectURL).toHaveBeenCalledTimes(1);
      const handed = createObjectURL.mock.calls[0]?.[0] as Blob;
      expect(handed).toBeInstanceOf(Blob);
      expect(handed.type).toBe('application/xml');
      expect(await handed.text()).toBe(XML_BODY);
      expect(clickedAnchors).toHaveLength(1);
      expect(clickedAnchors[0]?.download).toBe('factura-V-000123.xml');
      // WebKit has aborted downloads whose object URL was revoked in the same task as the click, so the handle is
      // given back only after the current task ends — and never before the click reached the browser.
      expect(revokeObjectURL).not.toHaveBeenCalled();
      await nextTask();
      expect(revokeObjectURL).toHaveBeenCalledWith(OBJECT_URL);
      // The document is a download, not a page: its markup is nowhere in the rendered text.
      expect(text()).not.toContain('cfdi:Comprobante');
    });

    it('calls a replay a success, and still shows the document and the download', async () => {
      stampTicket.mockReturnValue(of(invoice({ stampedByThisAttempt: false })));

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      expect(byTestId('stamp-replay')?.textContent).toContain('ya estaba emitida');
      expect(byTestId('stamped-uuid')?.textContent).toContain(
        '1b1e0000-0000-4000-8000-00000000000f',
      );
      expect(byTestId('download-xml')).not.toBeNull();
    });

    it('offers no download when the replayed document kept no bytes', async () => {
      stampTicket.mockReturnValue(of(invoice({ stampedByThisAttempt: false, xml: null })));

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      expect(byTestId('stamped-uuid')).not.toBeNull();
      expect(byTestId('download-xml')).toBeNull();
    });
  });

  describe('the states that are not failures', () => {
    it('states that the ticket is not invoiceable when the read answers 404', async () => {
      // `PublicInvoiceService.readTicket` maps the ticket's own 404 to `null`: the state is an answer, not an
      // error, and the page must never dress it as one.
      readTicket.mockReturnValue(of(null));

      await render();

      expect(byTestId('not-invoiceable')?.textContent).toContain('Este ticket no es facturable');
      expect(byTestId('receiver-form')).toBeNull();
      expect(byTestId('read-failure')).toBeNull();
    });

    it('states the same thing when the stamp answers 404, without an empty error box', async () => {
      stampTicket.mockReturnValue(throwError(() => apiFailure(404, null)));

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      expect(byTestId('not-invoiceable')?.textContent).toContain('Este ticket no es facturable');
      expect(byTestId('stamp-failure')).toBeNull();
    });
  });

  describe('the failures that are failures', () => {
    it('answers the API 400 that carries no body with copy of its own', async () => {
      stampTicket.mockReturnValue(throwError(() => apiFailure(400, '')));

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      const refusal = byTestId('stamp-failure')?.textContent ?? '';
      expect(refusal.trim()).not.toBe('');
      expect(refusal).toContain('datos fiscales');
    });

    it('prefers the API sentence when the 400 carries one', async () => {
      stampTicket.mockReturnValue(
        throwError(() =>
          apiFailure(400, { message: 'regimenFiscal is not a code of the SAT catalog' }),
        ),
      );

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      expect(byTestId('stamp-failure')?.textContent).toContain(
        'regimenFiscal is not a code of the SAT catalog',
      );
    });

    it('tells the customer the sale was already invoiced when the stamp answers 409', async () => {
      stampTicket.mockReturnValue(
        throwError(() =>
          apiFailure(409, { message: 'Sales order already has a stamped document' }),
        ),
      );

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      // The counter endpoint's sentence names the existing document and its fiscal UUID; a ticket holder is not
      // told what the business already issued, so the page states the sale's state in its own words.
      expect(byTestId('stamp-failure')?.textContent).toContain('ya fue facturada');
      expect(byTestId('stamp-failure')?.textContent).not.toContain('fiscal UUID');
    });

    it('asks the visitor to wait when the stamp answers 429', async () => {
      stampTicket.mockReturnValue(throwError(() => apiFailure(429, '')));

      await render();
      await fillTheFiveFacts();
      await click('issue-invoice');

      expect(byTestId('stamp-failure')?.textContent).toContain(TOO_MANY_REQUESTS_COPY);
    });

    it('gives the read the same quota sentence the stamp owns, not the shared fallback', async () => {
      readTicket.mockReturnValue(throwError(() => apiFailure(429, '')));

      await render();

      const refusal = byTestId('read-failure')?.textContent ?? '';
      expect(refusal).toContain(TOO_MANY_REQUESTS_COPY);
      expect(refusal).not.toContain('Ocurrió un error inesperado');
      expect(byTestId('receiver-form')).toBeNull();
    });

    it('shows the read failure it cannot explain as the ticket state, and retries on demand', async () => {
      readTicket.mockReturnValue(throwError(() => apiFailure(500, '')));

      await render();

      const failure = byTestId('read-failure')?.textContent ?? '';
      expect(failure.trim()).not.toBe('');
      expect(byTestId('receiver-form')).toBeNull();

      readTicket.mockReturnValue(of(summary()));
      await click('retry-read');

      expect(readTicket).toHaveBeenCalledTimes(2);
      expect(byTestId('receiver-form')).not.toBeNull();
    });
  });
});
