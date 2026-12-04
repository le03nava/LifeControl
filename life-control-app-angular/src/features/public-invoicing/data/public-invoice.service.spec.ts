import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { ConfigService } from '@app/services/config.service';
import { SKIP_ERROR_NOTIFICATION } from '@shared/data/skip-error-notification';
import { PublicInvoiceService } from './public-invoice.service';
import type { PublicInvoice, PublicTicketSummary } from '../models/public-invoice.models';

const TEST_API = 'http://test/api';
const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';
const CLAIM_TOKEN = 'ticket-token-abc';
const TICKET_URL = `${TEST_API}/public/companies/${COMPANY_ID}/tickets/${CLAIM_TOKEN}`;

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

const STAMP: PublicInvoice = {
  documentId: 'd0c00000-0000-4000-8000-000000000001',
  status: 'STAMPED',
  uuidFiscal: '1b1e0000-0000-4000-8000-00000000000f',
  stampedAt: '2026-12-04T18:30:00-06:00',
  xml: '<cfdi:Comprobante />',
  stampedByThisAttempt: true,
};

const FACTS = {
  rfc: 'XAXX010101000',
  legalName: 'Cliente de Prueba SA de CV',
  regimenFiscal: '601',
  fiscalZipCode: '06600',
  defaultUsoCfdi: 'G03',
};

describe('PublicInvoiceService', () => {
  let service: PublicInvoiceService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [PublicInvoiceService, { provide: ConfigService, useValue: { apiUrl: TEST_API } }],
    });
    service = TestBed.inject(PublicInvoiceService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  describe('readTicket', () => {
    it('reads the ticket from the path the printed QR encodes', async () => {
      const answer = firstValueFrom(service.readTicket(COMPANY_ID, CLAIM_TOKEN));

      const request = httpMock.expectOne(TICKET_URL);
      expect(request.request.method).toBe('GET');
      request.flush(SUMMARY);

      expect(await answer).toEqual(SUMMARY);
    });

    it('keeps the caller in charge of the outcome instead of the global toast', async () => {
      const answer = firstValueFrom(service.readTicket(COMPANY_ID, CLAIM_TOKEN));

      const request = httpMock.expectOne(TICKET_URL);
      // The ticket's own state — 404 "not invoiceable" — is a normal answer the page states itself, so neither
      // this call nor the stamp may raise a red notification for it.
      expect(request.request.context.get(SKIP_ERROR_NOTIFICATION)).toBe(true);
      request.flush(SUMMARY);

      await answer;
    });

    it('maps the ticket that cannot be invoiced to null instead of an error', async () => {
      const answer = firstValueFrom(service.readTicket(COMPANY_ID, CLAIM_TOKEN));

      httpMock.expectOne(TICKET_URL).flush(null, { status: 404, statusText: 'Not Found' });

      expect(await answer).toBeNull();
    });

    it('rethrows any other failure unchanged', async () => {
      const answer = firstValueFrom(service.readTicket(COMPANY_ID, CLAIM_TOKEN));

      httpMock.expectOne(TICKET_URL).flush('', { status: 500, statusText: 'Server Error' });

      await expect(answer).rejects.toBeInstanceOf(HttpErrorResponse);
    });
  });

  describe('stampTicket', () => {
    it('posts the receiver inline, as the five facts and nothing else', async () => {
      const answer = firstValueFrom(service.stampTicket(COMPANY_ID, CLAIM_TOKEN, FACTS));

      const request = httpMock.expectOne(TICKET_URL);
      expect(request.request.method).toBe('POST');
      expect(request.request.context.get(SKIP_ERROR_NOTIFICATION)).toBe(true);
      // `S6`: no `customerId` and no search. The body is the receiver or it is nothing.
      expect(request.request.body).toEqual(FACTS);
      expect(Object.keys(request.request.body as object).sort()).toEqual([
        'defaultUsoCfdi',
        'fiscalZipCode',
        'legalName',
        'regimenFiscal',
        'rfc',
      ]);
      request.flush(STAMP);

      expect(await answer).toEqual(STAMP);
    });

    it('posts no body at all when the sale already declares its own receiver', async () => {
      const answer = firstValueFrom(service.stampTicket(COMPANY_ID, CLAIM_TOKEN, null));

      const request = httpMock.expectOne(TICKET_URL);
      expect(request.request.body).toBeNull();
      request.flush(STAMP);

      await answer;
    });
  });
});
