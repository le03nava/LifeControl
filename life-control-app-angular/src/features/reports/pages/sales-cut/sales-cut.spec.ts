import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, Observable, of, throwError } from 'rxjs';
import { CompanyContextService } from '@shared/data';
import { formatMoney } from '@shared/pipes/money.pipe';
import { SalesReportService } from '../../data/sales-report.service';
import {
  SalesCutBucket,
  SalesCutPaymentGroup,
  SalesCutTotal,
  SalesPeriodCutReport,
} from '../../models/sales-report.models';
import { SalesCut } from './sales-cut';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';

/**
 * The sales cut screen (`S9`, `T7`/`T8` of `odd/tasks/sales-report-period-cut.md`).
 *
 * What holds the screen to the record, in the order an operator meets it:
 *
 * 1. **No figure while the answer is unknown** — loading renders words, never a zero and never a total.
 * 2. **Every number comes from the response.** `averageTicket` is rendered as it arrives even when it is not
 *    `totalAmount / orderCount`, which is what proves the screen does not derive it.
 * 3. **Each bucket is rendered with its own currency** and there is no cross-currency total anywhere.
 * 4. **A `null` `averageTicket` is an absence**, never a `0` that would read as a real empty ticket.
 * 5. **The three anomaly counts are plain text and always visible**, so "0 sales" and "5 orders waiting for
 *    confirmation" never print the same report.
 */
describe('SalesCut', () => {
  let fixture: ComponentFixture<SalesCut>;
  let component: SalesCut;
  let read: ReturnType<typeof vi.fn>;

  /** Money as the app's `MoneyPipe` renders it in the spec's locale, so the expectation is the same rule. */
  const money = (amount: number, currency: string): string =>
    formatMoney(amount, currency, 'en-US') ?? '';

  const payment = (overrides: Partial<SalesCutPaymentGroup> = {}): SalesCutPaymentGroup => ({
    methodId: 'method-cash',
    methodName: 'Efectivo',
    direction: 'CHARGE',
    paymentCount: 100,
    amount: 10000,
    tenderedAmount: 10500,
    changeAmount: 500,
    ...overrides,
  });

  const bucket = (overrides: Partial<SalesCutBucket> = {}): SalesCutBucket => ({
    currency: 'MXN',
    storeId: 'store-centro',
    storeName: 'Centro',
    orderCount: 128,
    deletedOrderCount: 1,
    subtotal: 12500,
    discountTotal: 250,
    taxTotal: 2000,
    roundingAdjustment: 0,
    totalAmount: 14250,
    averageTicket: 111.3281,
    payments: [payment()],
    ...overrides,
  });

  const total = (overrides: Partial<SalesCutTotal> = {}): SalesCutTotal => ({
    currency: 'MXN',
    orderCount: 128,
    deletedOrderCount: 1,
    subtotal: 12500,
    discountTotal: 250,
    taxTotal: 2000,
    roundingAdjustment: 0,
    totalAmount: 14250,
    averageTicket: 111.3281,
    ...overrides,
  });

  const report = (overrides: Partial<SalesPeriodCutReport> = {}): SalesPeriodCutReport => ({
    companyId: COMPANY_ID,
    from: '2026-12-01',
    to: '2026-12-07',
    buckets: [bucket()],
    totals: [total()],
    ordersNotCompleted: [
      { status: 'PENDING', count: 5 },
      { status: 'CANCELLED', count: 2 },
    ],
    paymentsWithoutCompletedOrder: [{ currency: 'MXN', paymentCount: 2, amount: 300 }],
    ...overrides,
  });

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Renders the screen over a mocked read that answers `answer`. */
  async function render(answer: Observable<SalesPeriodCutReport>, settled = true): Promise<void> {
    read = vi.fn(() => answer);

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [SalesCut],
      providers: [
        provideRouter([]),
        { provide: SalesReportService, useValue: { getPeriodCut: read } },
        {
          provide: CompanyContextService,
          useValue: { currentCompany: () => ({ id: COMPANY_ID }) },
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

    fixture = TestBed.createComponent(SalesCut);
    component = fixture.componentInstance;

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

  it('should read the session company cut with no range on creation', async () => {
    await render(of(report()));

    expect(read).toHaveBeenCalledWith(COMPANY_ID, {});
  });

  it('should offer the range and the store selector the record names', async () => {
    await render(of(report()));

    expect(host().querySelectorAll('input[type="date"]').length).toBe(2);
    expect(byTestId('store-filter')).not.toBeNull();
    for (const label of ['Desde', 'Hasta', 'Tienda']) {
      expect(text()).toContain(label);
    }
  });

  it('should render no figure at all while the answer of the current filters is unknown', async () => {
    await render(NEVER, false);

    // Not a zero, not a placeholder total: nothing numeric is on screen before the answer is.
    expect(text()).toContain('Cargando el corte de ventas');
    expect(text()).not.toContain('MXN');
    expect(text()).not.toContain('0.0000');
    expect(allByTestId('bucket-card')).toHaveLength(0);
    expect(allByTestId('totals-row')).toHaveLength(0);
  });

  it('should state the read failed instead of rendering an empty report', async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 500, statusText: 'Server Error' })),
    );

    expect(text()).toContain('Ocurrió un error en el servidor. Intentá de nuevo más tarde.');
    expect(text()).not.toContain('No hay ventas completadas');
    expect(allByTestId('bucket-card')).toHaveLength(0);
    expect(allByTestId('totals-row')).toHaveLength(0);
  });

  it('should read again when the operator asks to retry a failed read', async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 500, statusText: 'Server Error' })),
    );
    expect(read).toHaveBeenCalledTimes(1);

    byTestId('retry-cut')?.click();
    await settle();

    expect(read).toHaveBeenCalledTimes(2);
  });

  it('should render each bucket with its own currency and never a cross-currency total', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({ currency: 'MXN', storeId: 'store-centro', storeName: 'Centro' }),
            bucket({
              currency: 'USD',
              storeId: 'store-frontera',
              storeName: 'Frontera',
              subtotal: 9000,
              discountTotal: 0,
              taxTotal: 0,
              totalAmount: 9000,
              averageTicket: 90,
              payments: [],
            }),
          ],
          totals: [
            total({ currency: 'MXN' }),
            total({
              currency: 'USD',
              subtotal: 9000,
              discountTotal: 0,
              taxTotal: 0,
              totalAmount: 9000,
              averageTicket: 90,
            }),
          ],
        }),
      ),
    );

    const buckets = allByTestId('bucket-card');
    expect(buckets).toHaveLength(2);
    // The MXN bucket renders its own money in MXN, the USD bucket in USD.
    expect(buckets[0].textContent).toContain(money(14250, 'MXN'));
    expect(buckets[1].textContent).toContain(money(9000, 'USD'));
    expect(buckets[0].textContent).not.toContain(money(14250, 'USD'));

    const totals = allByTestId('totals-row');
    expect(totals).toHaveLength(2);
    expect(totals[0].textContent).toContain('MXN');
    expect(totals[1].textContent).toContain('USD');
    // 14250 + 9000 is the sum the screen must never print: no exchange rate exists in this ecosystem.
    expect(text()).not.toContain(money(23250, 'MXN'));
    expect(text()).not.toContain(money(23250, 'USD'));
  });

  it('should render averageTicket as the answer states it instead of deriving it', async () => {
    await render(
      of(report({ buckets: [bucket({ orderCount: 2, totalAmount: 100, averageTicket: 49.5 })] })),
    );

    // 100 / 2 would be 50: the screen prints 49.5 because that is what arrived.
    expect(byTestId('bucket-average-ticket')?.textContent).toContain(money(49.5, 'MXN'));
    expect(text()).not.toContain(money(50, 'MXN'));
  });

  it('should render a null averageTicket as an absence, never as zero', async () => {
    await render(
      of(
        report({
          buckets: [bucket({ orderCount: 0, averageTicket: null, totalAmount: 0, payments: [] })],
          totals: [total({ orderCount: 0, averageTicket: null, totalAmount: 0 })],
        }),
      ),
    );

    expect(byTestId('bucket-average-ticket')?.textContent).toContain('—');
    expect(byTestId('bucket-average-ticket')?.textContent).not.toContain('0.0000');
    expect(byTestId('totals-average-ticket')?.textContent).toContain('—');
    expect(byTestId('totals-average-ticket')?.textContent).not.toContain('0.0000');
  });

  it('should render the money parts and the ticket count of a bucket', async () => {
    await render(of(report()));

    const card = byTestId('bucket-card')?.textContent ?? '';
    for (const part of [
      money(12500, 'MXN'),
      money(250, 'MXN'),
      money(2000, 'MXN'),
      money(0, 'MXN'),
      money(14250, 'MXN'),
    ]) {
      expect(card).toContain(part);
    }
    expect(card).toContain('128');
  });

  it('should render the payments grouped by method and by direction, with tender and change', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({
              payments: [
                payment(),
                payment({
                  methodId: 'method-card',
                  methodName: 'Tarjeta',
                  direction: 'REFUND',
                  paymentCount: 3,
                  amount: 1200,
                  tenderedAmount: 1200,
                  changeAmount: 0,
                }),
              ],
            }),
          ],
        }),
      ),
    );

    const card = byTestId('bucket-card')?.textContent ?? '';
    expect(card).toContain('Efectivo');
    expect(card).toContain('Tarjeta');
    // A refund is labelled as its own direction instead of being folded into the charges.
    expect(card).toContain('Cobro');
    expect(card).toContain('Devolución');
    for (const amount of [
      money(10000, 'MXN'),
      money(10500, 'MXN'),
      money(500, 'MXN'),
      money(1200, 'MXN'),
    ]) {
      expect(card).toContain(amount);
    }
  });

  it('should render the empty range as an empty report and still state the orders left out', async () => {
    await render(
      of(
        report({
          buckets: [],
          totals: [],
          paymentsWithoutCompletedOrder: [],
        }),
      ),
    );

    expect(text()).toContain('No hay ventas completadas');
    expect(allByTestId('bucket-card')).toHaveLength(0);
    // An empty range prints no figure at all — and it is not the same report as "5 orders waiting".
    expect(text()).not.toContain('0.0000');
    expect(byTestId('orders-not-completed')?.textContent).toContain('PENDING');
    expect(byTestId('orders-not-completed')?.textContent).toContain('5');
  });

  it('should render the three anomaly counts as plain text, outside the money', async () => {
    await render(of(report()));

    const notCompleted = byTestId('orders-not-completed')?.textContent ?? '';
    expect(notCompleted).toContain('PENDING');
    expect(notCompleted).toContain('CANCELLED');
    expect(notCompleted).toContain('2');

    const paymentsOutside = byTestId('payments-without-completed')?.textContent ?? '';
    expect(paymentsOutside).toContain('MXN');
    expect(paymentsOutside).toContain(money(300, 'MXN'));

    expect(byTestId('deleted-orders')?.textContent).toContain('1');
  });

  it('should filter the rendered buckets to the selected store without re-reading', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({ storeId: 'store-centro', storeName: 'Centro' }),
            bucket({
              storeId: 'store-norte',
              storeName: 'Norte',
              totalAmount: 900,
              averageTicket: 9,
            }),
          ],
          totals: [total()],
        }),
      ),
    );

    component.selectedStoreId.set('store-norte');
    await settle();

    const buckets = allByTestId('bucket-card');
    expect(buckets).toHaveLength(1);
    expect(buckets[0].textContent).toContain('Norte');
    expect(buckets[0].textContent).not.toContain('Centro');
    // The store choice is a view filter: the totals are the report's own, and no request was issued for it.
    expect(read).toHaveBeenCalledTimes(1);
    expect(allByTestId('totals-row')).toHaveLength(1);
  });

  it('should name an unnamed store by its id instead of inventing a name', async () => {
    await render(of(report({ buckets: [bucket({ storeId: 'store-huerfana', storeName: null })] })));

    expect(component.storeOptions()).toEqual([{ id: 'store-huerfana', label: 'store-huerfana' }]);
    expect(byTestId('bucket-card')?.textContent).toContain('store-huerfana');
  });

  it('should re-read with the range the operator picks', async () => {
    await render(of(report()));

    component.fromDate.set('2026-12-01');
    component.toDate.set('2026-12-07');
    await settle();

    expect(read).toHaveBeenLastCalledWith(COMPANY_ID, { from: '2026-12-01', to: '2026-12-07' });
  });

  it('should keep the store options of the report, sorted by the name of each store', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({ storeId: 'store-norte', storeName: 'Norte' }),
            bucket({ storeId: 'store-centro', storeName: 'Centro' }),
          ],
        }),
      ),
    );

    expect(component.storeOptions()).toEqual([
      { id: 'store-centro', label: 'Centro' },
      { id: 'store-norte', label: 'Norte' },
    ]);
  });
});
