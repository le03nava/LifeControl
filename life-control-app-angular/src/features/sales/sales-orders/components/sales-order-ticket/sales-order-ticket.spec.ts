import { LOCALE_ID } from '@angular/core';
import { formatDate, registerLocaleData } from '@angular/common';
import localeEsMx from '@angular/common/locales/es-MX';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { ConfigService } from '@app/services/config.service';
import { formatMoney } from '@shared/pipes/money.pipe';
import { SO_STATUS_LABELS } from '../../data/status-config';
import type { SalesOrder, SalesOrderItem } from '../../models/sales-order.models';
import { SalesOrderTicket } from './sales-order-ticket';

const TEST_API = 'http://test/api';

/** The locale the money and date expectations are computed in, provided to the ticket as the app does. */
const SPEC_LOCALE = 'es-MX';

// The app registers the locale in `app.config.ts`, which a spec module never loads; without it `DatePipe` refuses
// with NG0701 and the receipt's date is the one line no test could reach.
registerLocaleData(localeEsMx);

/** The handle jsdom does not implement, stubbed here because the ticket is this tree's second user of it. */
const OBJECT_URL = 'blob:ticket-claim-qr';

/** The bytes the endpoint serves: an SVG, which is what the `Content-Type` states. */
const CLAIM_SVG = '<svg xmlns="http://www.w3.org/2000/svg" width="120" height="120"></svg>';

const STORE_NAME = 'Tienda Centro';

/** The date format the receipt prints, which is the one the date assertion computes with. */
const DATE_FORMAT = 'dd/MM/yyyy HH:mm';

/**
 * The one status a sale has to reach to have a ticket at all, taken from the sale's own vocabulary.
 *
 * Typing `'Completed'` here would be a second copy of the status name — the defect `S1` of
 * `sale-receiver-at-issue` names — so the spec reads it from the same map the component does.
 */
const COMPLETED = SO_STATUS_LABELS['Completed'];

/**
 * One charged line: `2 × 250` is **500** on the client, and the line the server states is **580** because it
 * carries its tax. The difference is what makes the "server's values" case below able to fail: a receipt that
 * summed quantities and list prices would print 500 and not 580.
 */
const CHARGED_LINE: SalesOrderItem = {
  id: 'item-1',
  salesOrderId: 'so-1',
  productVariantId: 'pv-1',
  productVariantName: 'Playera Roja - M',
  quantity: 2,
  listPrice: 250,
  discountApplied: 0,
  subtotal: 500,
  taxAmount: 80,
  finalPrice: 580,
  promotionId: undefined,
  statusId: 'st-item-added',
  statusName: 'Added',
  createdAt: '2026-11-20T16:40:00Z',
  updatedAt: '2026-11-20T16:40:00Z',
};

/**
 * A second charged line, and the reason it exists: with one line the line's amount and the document's total are the
 * same number, so an assertion on either could be satisfied by the other. Two lines with different amounts and a
 * total that matches neither is what lets each of them be asserted on its own — a receipt printing the quantity, a
 * list price or a locally summed total in either place now says something the sale never stated.
 */
const SECOND_LINE: SalesOrderItem = {
  id: 'item-2',
  salesOrderId: 'so-1',
  productVariantId: 'pv-2',
  productVariantName: 'Gorra Azul - U',
  quantity: 1,
  listPrice: 200,
  discountApplied: 0,
  subtotal: 200,
  taxAmount: 32,
  finalPrice: 232,
  promotionId: undefined,
  statusId: 'st-item-added',
  statusName: 'Added',
  createdAt: '2026-11-20T16:41:00Z',
  updatedAt: '2026-11-20T16:41:00Z',
};

/** The charged sale as the API answers it: the total is the document's own number, not a sum of the lines. */
const CHARGED_SALE: SalesOrder = {
  id: 'so-1',
  orderNumber: 'SO-00042',
  customerId: null,
  companyStoreId: 'store-1',
  orderDate: '2026-11-20T16:45:00Z',
  statusId: 'st-completed',
  statusName: COMPLETED,
  currency: 'MXN',
  subtotal: 700,
  discountTotal: 0,
  taxTotal: 112,
  roundingAdjustment: 0,
  totalAmount: 812,
  enabled: true,
  createdAt: '2026-11-20T16:30:00Z',
  updatedAt: '2026-11-20T16:45:00Z',
  items: [CHARGED_LINE, SECOND_LINE],
};

/**
 * The printed ticket the operator hands over (`T8`, `S5`).
 *
 * The ticket is the receipt a customer takes away: the store, the folio, the date, the lines, the total in the
 * document's currency and — when the deployment has a public page — the QR that lets the customer invoice it
 * online before the cut-off. It prints itself once the charge succeeded and the claim block is settled, because
 * a receipt printed before its QR arrived would be a ticket nobody can claim.
 */
describe('SalesOrderTicket', () => {
  let fixture: ComponentFixture<SalesOrderTicket>;
  let httpTesting: HttpTestingController;
  let print: ReturnType<typeof vi.spyOn>;
  let createObjectURL: ReturnType<typeof vi.fn>;
  let revokeObjectURL: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    createObjectURL = vi.fn(() => OBJECT_URL);
    revokeObjectURL = vi.fn();
    // jsdom implements neither half of the object-URL API.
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
    // jsdom's `window.print` is a "not implemented" that raises a virtual-console error; the spy is also the
    // only way to assert the automatic print.
    print = vi.spyOn(window, 'print').mockImplementation(() => undefined);

    await TestBed.configureTestingModule({
      imports: [SalesOrderTicket, HttpClientTestingModule],
      providers: [
        { provide: ConfigService, useValue: { apiUrl: TEST_API } },
        { provide: LOCALE_ID, useValue: SPEC_LOCALE },
      ],
    }).compileComponents();

    httpTesting = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    Reflect.deleteProperty(URL, 'createObjectURL');
    Reflect.deleteProperty(URL, 'revokeObjectURL');
    // The class is a document-level side effect: a case that asserted it is gone leaves the body clean, and this is
    // the belt for a case that fails before its own assertion takes it off.
    document.body.classList.remove('printing-ticket');
  });

  /** Mounts the ticket the way the sale page does: the charged sale and the store's resolved name. */
  function render(sale: SalesOrder = CHARGED_SALE, storeName: string | null = STORE_NAME): void {
    fixture = TestBed.createComponent(SalesOrderTicket);
    fixture.componentRef.setInput('order', sale);
    fixture.componentRef.setInput('storeName', storeName);
    fixture.detectChanges();
  }

  /** The one claim-QR read the contract states, addressed by the charged sale's own id. */
  function claimQrRequest() {
    return httpTesting.expectOne(`${TEST_API}/sales-orders/${CHARGED_SALE.id}/claim-qr`);
  }

  /** The rendered text, with whitespace collapsed so an assertion does not depend on template indentation. */
  function text(): string {
    return ((fixture.nativeElement as HTMLElement).textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  /** The claim block's image, or `null` when the ticket printed no claim block. */
  function claimImage(): HTMLImageElement | null {
    return (fixture.nativeElement as HTMLElement).querySelector('img');
  }

  /**
   * One column of the line table, cell by cell.
   *
   * Reading a column of the body instead of the whole receipt is what makes the assertion able to fail: `2` and the
   * folio `SO-00042` both appear anywhere in the text, while a quantity column that printed a price, a sum or nothing
   * has nowhere to hide once the cells are named. The header is excluded because it reuses the column's class.
   */
  function lineColumn(className: string): string[] {
    return Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll(`tbody .${className}`),
      (cell) => (cell.textContent ?? '').trim(),
    );
  }

  /** Answers the claim read with the SVG, and lets the browser report the image as decoded. */
  function loadClaimQr(): void {
    claimQrRequest().flush(new Blob([CLAIM_SVG], { type: 'image/svg+xml' }));
    fixture.detectChanges();

    claimImage()?.dispatchEvent(new Event('load'));
  }

  // ══════════════════════════════════════════════════════════
  // WHAT THE RECEIPT STATES
  // ══════════════════════════════════════════════════════════

  it('states the store, the folio, the date, the lines and the total the server answered', () => {
    render();

    expect(text()).toContain(STORE_NAME);
    expect(text()).toContain(CHARGED_SALE.orderNumber);
    expect(
      text(),
      'the date on paper is the sale’s own order date, not the moment the ticket was printed',
    ).toContain(formatDate(CHARGED_SALE.orderDate, DATE_FORMAT, SPEC_LOCALE));

    expect(text()).toContain(CHARGED_LINE.productVariantName!);
    expect(text()).toContain(SECOND_LINE.productVariantName!);
    expect(
      lineColumn('ticket-line-quantity'),
      'the quantity column states each line’s own quantity, not a number that happens to appear elsewhere',
    ).toEqual([String(CHARGED_LINE.quantity), String(SECOND_LINE.quantity)]);
    expect(text()).toContain(
      formatMoney(CHARGED_LINE.listPrice, CHARGED_SALE.currency, SPEC_LOCALE)!,
    );
    expect(
      lineColumn('ticket-line-amount'),
      'each line prints the amount the server stated for it: 580 and 232 are values only this sale carries',
    ).toEqual([
      formatMoney(CHARGED_LINE.finalPrice, CHARGED_SALE.currency, SPEC_LOCALE)!,
      formatMoney(SECOND_LINE.finalPrice, CHARGED_SALE.currency, SPEC_LOCALE)!,
    ]);

    expect(
      text(),
      'the total is the document’s own breakdown result: the client does not sum lines for it',
    ).toContain(formatMoney(CHARGED_SALE.totalAmount, CHARGED_SALE.currency, SPEC_LOCALE)!);
    expect(
      text(),
      '2 × 250 is 500 and the sale states 812, so a receipt printing 500 summed the lines itself',
    ).not.toContain(
      formatMoney(
        CHARGED_LINE.quantity * CHARGED_LINE.listPrice,
        CHARGED_SALE.currency,
        SPEC_LOCALE,
      )!,
    );
    expect(
      text(),
      '700 is both lines at list price, so a receipt printing it added up prices the sale never totalled',
    ).not.toContain(
      formatMoney(
        CHARGED_LINE.quantity * CHARGED_LINE.listPrice + SECOND_LINE.listPrice,
        CHARGED_SALE.currency,
        SPEC_LOCALE,
      )!,
    );
  });

  it('renders and prints nothing for a sale that is not completed', () => {
    render({ ...CHARGED_SALE, statusName: SO_STATUS_LABELS['Pending'] });

    expect(
      (fixture.nativeElement as HTMLElement).querySelector('[data-testid="sales-order-ticket"]'),
      'only a charged sale has a ticket to hand over (`S1`)',
    ).toBeNull();
    expect(text()).toBe('');
    expect(print).not.toHaveBeenCalled();
    // Not even asked: an unrendered ticket reads no claim token.
    httpTesting.expectNone((request) => request.url.includes('/claim-qr'));
  });

  // ══════════════════════════════════════════════════════════
  // THE CLAIM BLOCK
  // ══════════════════════════════════════════════════════════

  it('reads the claim QR as a blob for the charged sale and hands the object URL to the image', () => {
    render();

    const request = claimQrRequest();
    expect(request.request.method).toBe('GET');
    expect(
      request.request.responseType,
      'an <img src> carries no bearer token, so the bytes are fetched and handed over as an object URL',
    ).toBe('blob');

    request.flush(new Blob([CLAIM_SVG], { type: 'image/svg+xml' }));
    fixture.detectChanges();

    expect(createObjectURL).toHaveBeenCalledTimes(1);
    expect(claimImage()?.getAttribute('src')).toBe(OBJECT_URL);
  });

  it('prints the receipt once the claim block is settled, and only once', () => {
    render();

    expect(
      print,
      'a receipt printed before its QR arrived is a ticket the customer cannot claim',
    ).not.toHaveBeenCalled();

    loadClaimQr();

    expect(print).toHaveBeenCalledTimes(1);
  });

  it('marks the body for printing and takes the mark off when the dialog closes', () => {
    render();
    loadClaimQr();

    expect(
      document.body.classList.contains('printing-ticket'),
      'styles.scss hides the application shell only under this class, so without it the receipt prints inside the chrome',
    ).toBe(true);

    window.dispatchEvent(new Event('afterprint'));

    expect(
      document.body.classList.contains('printing-ticket'),
      'a leaked class hides every later print in the tab, so the mark comes off when the dialog closes',
    ).toBe(false);
  });

  it('omits the claim block on a 404 and still prints the receipt', () => {
    render();

    claimQrRequest().flush(null, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();

    expect(
      print,
      'a 404 never blocks printing: the claim block goes, the receipt stays',
    ).toHaveBeenCalledTimes(1);
    expect(claimImage(), 'no QR means no image, never a broken one').toBeNull();
    expect(
      (fixture.nativeElement as HTMLElement).querySelector('[data-testid="ticket-claim"]'),
      'the block is omitted, not rendered empty',
    ).toBeNull();
    expect(text()).toContain(CHARGED_SALE.orderNumber);
    expect(text()).toContain(
      formatMoney(CHARGED_SALE.totalAmount, CHARGED_SALE.currency, SPEC_LOCALE)!,
    );
  });

  it('omits the claim block when the QR answer carries no bytes', () => {
    render();

    claimQrRequest().flush(new Blob([], { type: 'image/svg+xml' }));
    fixture.detectChanges();

    expect(createObjectURL).not.toHaveBeenCalled();
    expect(claimImage()).toBeNull();
    expect(print).toHaveBeenCalledTimes(1);
  });

  it('drops the claim block when the browser cannot decode the image, never printing a broken one', () => {
    render();
    loadClaimQr();
    expect(claimImage()).not.toBeNull();

    claimImage()!.dispatchEvent(new Event('error'));
    fixture.detectChanges();

    expect(
      claimImage(),
      'a QR the browser could not decode is removed instead of printed',
    ).toBeNull();
    expect(revokeObjectURL).toHaveBeenCalledWith(OBJECT_URL);
    expect(print).toHaveBeenCalledTimes(1);
  });

  it('revokes the claim object URL when the ticket is destroyed', () => {
    render();
    loadClaimQr();

    fixture.destroy();

    expect(revokeObjectURL).toHaveBeenCalledTimes(1);
    expect(revokeObjectURL).toHaveBeenCalledWith(OBJECT_URL);
  });
});
