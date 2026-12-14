import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, Observable, of, throwError } from 'rxjs';
import { CompanyContextService } from '@shared/data';
import { formatMoney } from '@shared/pipes/money.pipe';
import { SalesByCustomerService } from '../../data/sales-by-customer.service';
import {
  SalesByCustomerBucket,
  SalesByCustomerCounterSale,
  SalesByCustomerReport,
  SalesByCustomerTotals,
} from '../../models/sales-by-customer.models';
import { reportsRoutes } from '../../reports.routes';
import { SalesByCustomer } from './sales-by-customer';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';

/**
 * The sales report by customer screen (`S1`-`S5`, `S8`, `T5` of `odd/tasks/sales-report-by-customer.md`).
 *
 * What holds the screen to the record, in the order an operator meets it:
 *
 * 1. **No figure while the answer is unknown** — loading renders words, never a zero and never a row.
 * 2. **Every bucket prints its money in its own currency**: a bucket is `(currency, customer)` and this
 *    ecosystem has no exchange rate, so two currencies are two rows and two totals, never one sum.
 * 3. **A counter sale is not a customer** (`S4`, `S5`): it is rendered in its own table, physically apart from
 *    the customer table, labelled so it reads as *not a customer* — never given a name, never merged into a
 *    customer row, never folded into a customer's money.
 * 4. **New versus returning is the flag the API states** (`S3`, `S8`) — measured against the customer's first
 *    purchase *before* the range — so the screen prints it and never recomputes it from the range it holds.
 * 5. **First and last purchase are lifetime facts** (`S8`), the API's `firstPurchase`/`lastPurchase` across the
 *    whole tenant; the screen prints them and never substitutes the range's bounds.
 * 6. **A failed read says so** instead of rendering an empty report, and an inverted range is the endpoint's
 *    400 — the screen has no range rule of its own that could drift from the API's.
 * 7. **An empty range is an empty report**: no row, no zero total.
 * 8. **An unknown average ticket is an absence** (`—`), never a `0` — `averageTicket` is `null` on zero orders.
 */
describe('SalesByCustomer', () => {
  let fixture: ComponentFixture<SalesByCustomer>;
  let read: ReturnType<typeof vi.fn>;

  /** Money as the app's `MoneyPipe` renders it in the spec's locale, so the expectation is the same rule. */
  const money = (amount: number, currency: string): string =>
    formatMoney(amount, currency, 'en-US') ?? '';

  const bucket = (overrides: Partial<SalesByCustomerBucket> = {}): SalesByCustomerBucket => ({
    currency: 'MXN',
    customerId: 'customer-1',
    customerName: 'Aceros del Norte',
    orderCount: 4,
    deletedOrderCount: 1,
    totalAmount: 11600,
    averageTicket: 2900,
    firstPurchase: '2025-03-14',
    lastPurchase: '2026-12-05',
    returning: true,
    ...overrides,
  });

  const counterSale = (
    overrides: Partial<SalesByCustomerCounterSale> = {},
  ): SalesByCustomerCounterSale => ({
    currency: 'MXN',
    orderCount: 2,
    deletedOrderCount: 0,
    totalAmount: 1740,
    averageTicket: 870,
    ...overrides,
  });

  const totals = (overrides: Partial<SalesByCustomerTotals> = {}): SalesByCustomerTotals => ({
    currency: 'MXN',
    orderCount: 6,
    deletedOrderCount: 1,
    totalAmount: 13340,
    averageTicket: 2223.3333,
    ...overrides,
  });

  const report = (overrides: Partial<SalesByCustomerReport> = {}): SalesByCustomerReport => ({
    companyId: COMPANY_ID,
    from: '2026-12-01',
    to: '2026-12-07',
    buckets: [bucket()],
    counterSales: [counterSale()],
    totals: [totals()],
    ...overrides,
  });

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Renders the screen over a mocked read that answers `answer`. */
  async function render(
    answer: Observable<SalesByCustomerReport>,
    options: { settled?: boolean; company?: { id: string } | null } = {},
  ): Promise<void> {
    const { settled = true, company = { id: COMPANY_ID } } = options;
    read = vi.fn(() => answer);

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [SalesByCustomer],
      providers: [
        provideRouter([]),
        { provide: SalesByCustomerService, useValue: { getByCustomer: read } },
        {
          provide: CompanyContextService,
          useValue: { currentCompany: () => company },
        },
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: convertToParamMap({}),
              queryParamMap: convertToParamMap({}),
            },
          },
        },
      ],
    });

    fixture = TestBed.createComponent(SalesByCustomer);

    if (settled) {
      await settle();
      return;
    }

    // A read that never answers keeps the resource pending forever, so `whenStable()` would never resolve:
    // the pending state is observed on the first render, not after it.
    fixture.detectChanges();
    await Promise.resolve();
    fixture.detectChanges();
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

  function allByTestId(testId: string): HTMLElement[] {
    return Array.from(host().querySelectorAll<HTMLElement>(`[data-testid="${testId}"]`));
  }

  /** The text of one cell of the row `rowTestId` at `rowIndex`, or `''` when the row does not exist. */
  function cell(rowTestId: string, rowIndex: number, testId: string): string {
    const rows = allByTestId(rowTestId);
    return rows[rowIndex]?.querySelector(`[data-testid="${testId}"]`)?.textContent ?? '';
  }

  it('should print every figure of a customer bucket in its own currency', async () => {
    await render(of(report()));

    expect(allByTestId('customer-row')).toHaveLength(1);
    // Every figure is the response's own field, rendered with the bucket's own currency.
    expect(cell('customer-row', 0, 'row-customer')).toContain('Aceros del Norte');
    expect(cell('customer-row', 0, 'row-orders')).toContain('4');
    expect(cell('customer-row', 0, 'row-deleted')).toContain('1');
    expect(cell('customer-row', 0, 'row-total')).toContain(money(11600, 'MXN'));
    expect(cell('customer-row', 0, 'row-average')).toContain(money(2900, 'MXN'));
  });

  it("should print each bucket's money in the bucket's own currency and never add two currencies", async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({ currency: 'MXN', customerId: 'customer-1', totalAmount: 11600 }),
            bucket({
              currency: 'USD',
              customerId: 'customer-2',
              customerName: 'Border Supply',
              orderCount: 1,
              deletedOrderCount: 0,
              totalAmount: 9000,
              averageTicket: 9000,
              returning: false,
              firstPurchase: '2026-12-03',
            }),
          ],
          counterSales: [
            counterSale({ currency: 'MXN' }),
            counterSale({ currency: 'USD', orderCount: 1, totalAmount: 2500, averageTicket: 2500 }),
          ],
          totals: [
            totals({ currency: 'MXN' }),
            totals({
              currency: 'USD',
              orderCount: 2,
              deletedOrderCount: 0,
              totalAmount: 11500,
              averageTicket: 5750,
            }),
          ],
        }),
      ),
    );

    expect(allByTestId('customer-row')).toHaveLength(2);
    // The USD row is in USD and never in the app's default currency.
    expect(cell('customer-row', 1, 'row-total')).toContain(money(9000, 'USD'));
    expect(cell('customer-row', 1, 'row-total')).not.toContain(money(9000, 'MXN'));
    expect(cell('customer-row', 0, 'row-total')).toContain(money(11600, 'MXN'));

    // Two totals, one per currency, and 11600 + 9000 is the sum the screen must never print.
    const cards = allByTestId('total-card');
    expect(cards).toHaveLength(2);
    expect(cards[0].textContent).toContain('MXN');
    expect(cards[1].textContent).toContain('USD');
    expect(text()).not.toContain(money(20600, 'MXN'));
    expect(text()).not.toContain(money(20600, 'USD'));
  });

  it('should print the new and returning label the API states instead of recomputing it from the range', async () => {
    await render(
      of(
        report({
          buckets: [
            // First purchase predates the range: the API says returning.
            bucket({
              customerId: 'customer-1',
              customerName: 'Aceros del Norte',
              firstPurchase: '2025-03-14',
              lastPurchase: '2026-12-05',
              returning: true,
            }),
            // Only purchase inside the range: the API says new.
            bucket({
              customerId: 'customer-2',
              customerName: 'Nueva Compañía',
              firstPurchase: '2026-12-03',
              lastPurchase: '2026-12-03',
              returning: false,
            }),
            // A first purchase inside the range that the API still calls returning: the flag is what the
            // screen prints, so a screen that recomputed it from the range would flip this row to new.
            bucket({
              customerId: 'customer-3',
              customerName: 'Bandera Manda',
              firstPurchase: '2026-12-04',
              lastPurchase: '2026-12-06',
              returning: true,
            }),
          ],
        }),
      ),
    );

    expect(allByTestId('customer-row')).toHaveLength(3);
    expect(cell('customer-row', 0, 'row-kind')).toContain('Recurrente');
    expect(cell('customer-row', 1, 'row-kind')).toContain('Nuevo');
    expect(cell('customer-row', 2, 'row-kind')).toContain('Recurrente');
  });

  it("should display the customer's lifetime first and last purchase, never the range's bounds", async () => {
    await render(
      of(
        report({
          from: '2026-12-01',
          to: '2026-12-07',
          buckets: [
            bucket({
              firstPurchase: '2025-03-14',
              lastPurchase: '2026-12-05',
            }),
          ],
        }),
      ),
    );

    // S8: the min and max across the whole tenant, as the API states them — not the range that was asked for.
    expect(cell('customer-row', 0, 'row-first-purchase')).toContain('2025-03-14');
    expect(cell('customer-row', 0, 'row-last-purchase')).toContain('2026-12-05');
    expect(cell('customer-row', 0, 'row-first-purchase')).not.toContain('2026-12-01');
    expect(cell('customer-row', 0, 'row-orders')).toContain('4');
  });

  it('should render the counter sales in their own table, apart and with no customer name', async () => {
    await render(
      of(
        report({
          buckets: [bucket({ customerName: 'Aceros del Norte', totalAmount: 11600 })],
          counterSales: [counterSale({ orderCount: 2, totalAmount: 1740, averageTicket: 870 })],
        }),
      ),
    );

    // The counter-sale table exists as its own section and states what it is.
    const counterSection = byTestId('counter-sales');
    expect(counterSection).not.toBeNull();
    expect(counterSection?.textContent).toMatch(/mostrador/i);
    expect(counterSection?.textContent).toMatch(/no es un cliente/i);

    // The counter sale is a row of its own table, with no customer name cell and no customer name in it.
    const counterRows = allByTestId('counter-sale-row');
    expect(counterRows).toHaveLength(1);
    expect(counterRows[0].querySelector('[data-testid="counter-customer"]')).toBeNull();
    expect(counterRows[0].querySelector('[data-testid="row-customer"]')).toBeNull();
    expect(counterRows[0].textContent).not.toContain('Aceros del Norte');
    expect(cell('counter-sale-row', 0, 'counter-orders')).toContain('2');
    expect(cell('counter-sale-row', 0, 'counter-total')).toContain(money(1740, 'MXN'));
    expect(cell('counter-sale-row', 0, 'counter-average')).toContain(money(870, 'MXN'));

    // The two tables are physically apart: neither row lives inside the other's section.
    const customerSection = byTestId('customer-buckets');
    expect(customerSection).not.toBeNull();
    expect(customerSection?.querySelector('[data-testid="counter-sale-row"]')).toBeNull();
    expect(counterSection?.querySelector('[data-testid="customer-row"]')).toBeNull();

    // And it is never folded into a customer row: the counter-sale money is nowhere in the customer table.
    const customerRows = allByTestId('customer-row');
    expect(customerRows).toHaveLength(1);
    expect(customerRows[0].textContent).not.toContain(money(1740, 'MXN'));
    expect(customerRows[0].textContent).not.toContain(money(13340, 'MXN'));
  });

  it('should render no figure at all while the read is pending', async () => {
    await render(NEVER, { settled: false });

    // The read was issued for the session company with no range, and nothing numeric is on screen yet:
    // not a zero, not a placeholder row, not a total card.
    expect(read).toHaveBeenCalledWith(COMPANY_ID, {});
    expect(byTestId('by-customer-loading')).not.toBeNull();
    expect(text()).toContain('Cargando');
    expect(text()).not.toContain('MXN');
    expect(text()).not.toContain('0.0000');
    expect(allByTestId('customer-row')).toHaveLength(0);
    expect(allByTestId('counter-sale-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
  });

  it("should render the endpoint's 400 as the error state and no figures", async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 400, statusText: 'Bad Request' })),
    );

    expect(byTestId('by-customer-error')).not.toBeNull();
    expect(text()).toContain('La solicitud es inválida');
    expect(allByTestId('customer-row')).toHaveLength(0);
    expect(allByTestId('counter-sale-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
    expect(byTestId('by-customer-empty')).toBeNull();
    expect(read).toHaveBeenCalledTimes(1);

    byTestId('retry-by-customer')?.click();
    await settle();

    expect(read).toHaveBeenCalledTimes(2);
  });

  it('should send an inverted range to the API instead of refusing it on the screen', async () => {
    // The endpoint answers 400 naming both dates, so the range rule lives in one place only: a second rule
    // here could drift from it, and this pins that the request still goes out.
    await render(
      throwError(() => new HttpErrorResponse({ status: 400, statusText: 'Bad Request' })),
    );

    const inputs = host().querySelectorAll<HTMLInputElement>('input[type="date"]');
    expect(inputs.length).toBe(2);

    inputs[0].value = '2026-12-31';
    inputs[0].dispatchEvent(new Event('input'));
    inputs[1].value = '2026-12-01';
    inputs[1].dispatchEvent(new Event('input'));
    await settle();

    expect(read).toHaveBeenLastCalledWith(COMPANY_ID, { from: '2026-12-31', to: '2026-12-01' });
    expect(byTestId('by-customer-error')).not.toBeNull();
    expect(allByTestId('customer-row')).toHaveLength(0);
  });

  it('should render an empty range as an empty report, with no row and no zero total', async () => {
    await render(of(report({ buckets: [], counterSales: [], totals: [] })));

    expect(byTestId('by-customer-empty')).not.toBeNull();
    expect(allByTestId('customer-row')).toHaveLength(0);
    expect(allByTestId('counter-sale-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
    expect(text()).not.toContain(money(0, 'MXN'));
    expect(text()).not.toContain('0.0000');
  });

  it('should render an unknown average ticket as an absence, never as zero', async () => {
    await render(
      of(
        report({
          buckets: [bucket({ averageTicket: null, orderCount: 0, totalAmount: 0 })],
          counterSales: [counterSale({ averageTicket: null, orderCount: 0, totalAmount: 0 })],
          totals: [totals({ averageTicket: null, orderCount: 0, totalAmount: 0 })],
        }),
      ),
    );

    expect(cell('customer-row', 0, 'row-average').trim()).toBe('—');
    expect(cell('customer-row', 0, 'row-average')).not.toContain('0.0000');
    expect(cell('counter-sale-row', 0, 'counter-average').trim()).toBe('—');
    expect(cell('counter-sale-row', 0, 'counter-average')).not.toContain('0.0000');
    expect(cell('total-card', 0, 'total-average').trim()).toBe('—');
  });

  it('should state in its own copy what a counter sale is and that first and last purchase are lifetime facts', async () => {
    await render(of(report()));

    const note = byTestId('scope-note')?.textContent ?? '';
    // S4/S5: a counter sale is a sale without a receiver, and it is not a customer.
    expect(note).toMatch(/mostrador/i);
    expect(note).toMatch(/sin receptor/i);
    expect(note).toMatch(/no es un cliente/i);
    // S8: first and last purchase are facts about the customer's lifetime, not the range's.
    expect(note).toMatch(/primera/i);
    expect(note).toMatch(/última/i);
    expect(note).toMatch(/de por vida/i);
    expect(note).toMatch(/no del rango/i);
  });

  it('should not issue the read and should ask for a company when there is none', async () => {
    await render(of(report()), { company: null });

    expect(read).not.toHaveBeenCalled();
    expect(byTestId('by-customer-no-company')).not.toBeNull();
    expect(allByTestId('customer-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
  });
});

/**
 * The route half of `T6`: the child is registered with no gate of its own, because the parent `/reports`
 * gate already admits the pair (`SALES_REPORT_ROLES` = `['lc-admin','lc-sales']`).
 */
describe('reportsRoutes — by-customer child', () => {
  it('should register the by-customer child with no gate of its own', async () => {
    const route = reportsRoutes.find((candidate) => candidate.path === 'by-customer');

    expect(route).toBeDefined();
    expect(route?.canActivate).toBeUndefined();
    expect(route?.canMatch).toBeUndefined();

    const loader = route?.loadComponent as unknown as () => Promise<unknown>;
    await expect(loader()).resolves.toBe(SalesByCustomer);
  });
});
