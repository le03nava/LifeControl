import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, Observable, of, throwError } from 'rxjs';
import { CompanyContextService } from '@shared/data';
import { formatMoney } from '@shared/pipes/money.pipe';
import { TaxDiscountService } from '../../data/tax-discount.service';
import {
  SalesDiscountBucket,
  SalesTaxBucket,
  SalesTaxCancelledLines,
  SalesTaxDiscountReport,
  SalesTaxTotals,
} from '../../models/tax-discount.models';
import { TaxDiscount } from './tax-discount';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';

/**
 * The tax and discount report screen (`S1`, `S2`, `T6`, `T7` of
 * `odd/tasks/sales-report-tax-discount.md`).
 *
 * What holds the screen to the record, in the order an operator meets it:
 *
 * 1. **No figure while the answer is unknown** — loading renders words, never a zero and never a row.
 * 2. **Every bucket prints its money in its own currency**, and the rate is printed from the row, because the
 *    bucket is `(currency, store, tax_code, tax_rate)` and folding two rates would print one nobody applied.
 * 3. **No cross-currency figure**: two currencies are two totals, never one sum, because this ecosystem has no
 *    exchange rate.
 * 4. **A cancelled line is stated beside the money, never inside it** (`S7`): cancelling writes only `status`,
 *    so the line keeps its amounts — and its discount — inside the document's totals, and the difference is the
 *    one fact that lets this report be reconciled against the document-based ones. The sold discount and the
 *    cancelled discount are printed as two figures, never summed: their sum is the document's `discount_total`,
 *    and a reader has to see which half sold and which half was cancelled.
 * 5. **A failed read says so** instead of rendering an empty report, and an inverted range is the endpoint's
 *    400 — the screen has no range rule of its own that could drift from the API's.
 * 6. **An empty range is an empty report**: no row, no zero total.
 * 7. **A zero-rate bucket is a row like any other** (`NA`, `TASA_0`, `EXENTO`): filtering it out would make
 *    "nothing was exempt" and "exempt sales were not grouped" the same sentence.
 * 8. **The fiscal limit is stated on the page** (`L3`): the report reads the sales side and does not reconcile
 *    against fiscal documents.
 */
describe('TaxDiscount', () => {
  let fixture: ComponentFixture<TaxDiscount>;
  let read: ReturnType<typeof vi.fn>;

  /** Money as the app's `MoneyPipe` renders it in the spec's locale, so the expectation is the same rule. */
  const money = (amount: number, currency: string): string =>
    formatMoney(amount, currency, 'en-US') ?? '';

  const cancelled = (overrides: Partial<SalesTaxCancelledLines> = {}): SalesTaxCancelledLines => ({
    lineCount: 0,
    base: 0,
    taxAmount: 0,
    totalAmount: 0,
    discountTotal: 0,
    ...overrides,
  });

  const bucket = (overrides: Partial<SalesTaxBucket> = {}): SalesTaxBucket => ({
    currency: 'MXN',
    storeId: 'store-centro',
    storeName: 'Centro',
    taxCode: 'IVA16',
    taxRate: 0.16,
    lineCount: 6,
    base: 10000,
    taxAmount: 1600,
    totalAmount: 11600,
    discountTotal: 500,
    promotionDiscountTotal: 300,
    unexplainedDiscountTotal: 200,
    cancelledLines: cancelled(),
    ...overrides,
  });

  const totals = (overrides: Partial<SalesTaxTotals> = {}): SalesTaxTotals => ({
    currency: 'MXN',
    orderCount: 4,
    lineCount: 6,
    base: 10000,
    taxAmount: 1600,
    totalAmount: 11600,
    discountTotal: 500,
    promotionDiscountTotal: 300,
    unexplainedDiscountTotal: 200,
    cancelledLines: cancelled(),
    ...overrides,
  });

  const discount = (overrides: Partial<SalesDiscountBucket> = {}): SalesDiscountBucket => ({
    currency: 'MXN',
    storeId: 'store-centro',
    storeName: 'Centro',
    discountTotal: 500,
    promotionDiscountTotal: 300,
    unexplainedDiscountTotal: 200,
    promotionLineCount: 2,
    otherLineCount: 4,
    cancelledLineCount: 0,
    cancelledDiscountTotal: 0,
    ...overrides,
  });

  const report = (overrides: Partial<SalesTaxDiscountReport> = {}): SalesTaxDiscountReport => ({
    companyId: COMPANY_ID,
    from: '2026-12-01',
    to: '2026-12-07',
    taxBuckets: [bucket()],
    taxTotals: [totals()],
    discounts: [discount()],
    ...overrides,
  });

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Renders the screen over a mocked read that answers `answer`. */
  async function render(answer: Observable<SalesTaxDiscountReport>, settled = true): Promise<void> {
    read = vi.fn(() => answer);

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [TaxDiscount],
      providers: [
        provideRouter([]),
        { provide: TaxDiscountService, useValue: { getTaxDiscount: read } },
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

    fixture = TestBed.createComponent(TaxDiscount);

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

  /** The text of one cell of the bucket row at `index`, or `''` when the row does not exist. */
  function cell(rowIndex: number, testId: string): string {
    const rows = allByTestId('tax-bucket-row');
    return rows[rowIndex]?.querySelector(`[data-testid="${testId}"]`)?.textContent ?? '';
  }

  it('should print every figure the API returns, each in its bucket currency', async () => {
    await render(of(report()));

    expect(allByTestId('tax-bucket-row')).toHaveLength(1);
    // Every money cell is the response's own field, rendered in the bucket's own currency.
    expect(cell(0, 'row-base')).toContain(money(10000, 'MXN'));
    expect(cell(0, 'row-tax')).toContain(money(1600, 'MXN'));
    expect(cell(0, 'row-total')).toContain(money(11600, 'MXN'));
    expect(cell(0, 'row-discount')).toContain(money(500, 'MXN'));
    expect(cell(0, 'row-promotion-discount')).toContain(money(300, 'MXN'));
    expect(cell(0, 'row-unexplained-discount')).toContain(money(200, 'MXN'));
    // The bucket's identity is on the row: the code it charged under and the store that charged it.
    expect(cell(0, 'row-code')).toContain('IVA16');
    expect(cell(0, 'row-store')).toContain('Centro');
  });

  it('should print the rate as a percentage read from the row, never from a constant', async () => {
    await render(
      of(
        report({
          taxBuckets: [
            bucket({ taxCode: 'IVA16', taxRate: 0.16, storeId: 'store-centro' }),
            bucket({ taxCode: 'IVA8', taxRate: 0.08, storeId: 'store-frontera' }),
          ],
        }),
      ),
    );

    // Two rows, two rates: the percentage comes from `taxRate`, so a constant would print 16% twice.
    expect(allByTestId('tax-bucket-row')).toHaveLength(2);
    expect(cell(0, 'row-rate')).toContain('16%');
    expect(cell(1, 'row-rate')).toContain('8%');
    expect(cell(1, 'row-code')).toContain('IVA8');
  });

  it('should keep a zero-rate bucket as a row of its own', async () => {
    await render(
      of(
        report({
          taxBuckets: [
            bucket({
              taxCode: 'TASA_0',
              taxRate: 0,
              taxAmount: 0,
              totalAmount: 10000,
            }),
          ],
        }),
      ),
    );

    // `NA`, `TASA_0` and `EXENTO` charged nothing and are exactly what a reader must see: not grouped away.
    expect(allByTestId('tax-bucket-row')).toHaveLength(1);
    expect(cell(0, 'row-code')).toContain('TASA_0');
    expect(cell(0, 'row-rate')).toContain('0%');
    expect(cell(0, 'row-base')).toContain(money(10000, 'MXN'));
  });

  it('should print one total per currency and never add the two', async () => {
    await render(
      of(
        report({
          taxBuckets: [
            bucket({
              currency: 'MXN',
              storeId: 'store-centro',
              taxAmount: 1600,
              totalAmount: 11600,
            }),
            bucket({
              currency: 'USD',
              storeId: 'store-frontera',
              taxAmount: 900,
              totalAmount: 9000,
              base: 8000,
            }),
          ],
          taxTotals: [
            totals({ currency: 'MXN', taxAmount: 1600, totalAmount: 11600 }),
            totals({
              currency: 'USD',
              orderCount: 1,
              lineCount: 2,
              base: 8000,
              taxAmount: 900,
              totalAmount: 9000,
            }),
          ],
          discounts: [
            discount({ currency: 'MXN', storeId: 'store-centro' }),
            discount({
              currency: 'USD',
              storeId: 'store-frontera',
              discountTotal: 0,
              promotionDiscountTotal: 0,
              unexplainedDiscountTotal: 0,
              promotionLineCount: 0,
              otherLineCount: 2,
            }),
          ],
        }),
      ),
    );

    const cards = allByTestId('total-card');
    expect(cards).toHaveLength(2);
    expect(cards[0].textContent).toContain('MXN');
    expect(cards[1].textContent).toContain('USD');

    // Each row prints its money in its own currency.
    expect(cell(0, 'row-tax')).toContain(money(1600, 'MXN'));
    expect(cell(1, 'row-tax')).toContain(money(900, 'USD'));
    expect(cell(1, 'row-tax')).not.toContain(money(900, 'MXN'));

    // 11600 + 9000 is the sum the screen must never print: there is no exchange rate in this ecosystem.
    expect(text()).not.toContain(money(2500, 'MXN'));
    expect(text()).not.toContain(money(20600, 'MXN'));
    expect(text()).not.toContain(money(20600, 'USD'));
  });

  it('should state a cancelled line apart and never add it to the money', async () => {
    await render(
      of(
        report({
          taxBuckets: [
            bucket({
              taxAmount: 1600,
              totalAmount: 11600,
              cancelledLines: cancelled({
                lineCount: 3,
                base: 600,
                taxAmount: 96,
                totalAmount: 696,
                discountTotal: 80,
              }),
            }),
          ],
          taxTotals: [
            totals({
              cancelledLines: cancelled({ lineCount: 3, totalAmount: 696, discountTotal: 80 }),
            }),
          ],
          discounts: [discount({ cancelledLineCount: 3, cancelledDiscountTotal: 80 })],
        }),
      ),
    );

    // The cancelled lines are their own cell, with their count and their money — the cancelled **discount**
    // included, because the sold discount alone would read below the document's own `discount_total`.
    const cancelledCell = cell(0, 'row-cancelled');
    expect(cancelledCell).toContain('3');
    expect(cancelledCell).toContain(money(696, 'MXN'));
    expect(cancelledCell).toContain(money(80, 'MXN'));

    // The same half is stated on the discount row of the store, beside its sold discount.
    const discountCancelled =
      allByTestId('discount-row')[0]?.querySelector('[data-testid="discount-cancelled"]')
        ?.textContent ?? '';
    expect(discountCancelled).toContain(money(80, 'MXN'));
    expect(discountCancelled).toContain('3');

    // The bucket's money is still exactly what it sold: the cancelled lines are not added to it.
    expect(cell(0, 'row-tax').trim()).toBe(money(1600, 'MXN'));
    expect(cell(0, 'row-total').trim()).toBe(money(11600, 'MXN'));
    expect(text()).not.toContain(money(1696, 'MXN'));
    expect(text()).not.toContain(money(12296, 'MXN'));
  });

  it('should print the sold discount and the cancelled discount as two figures and never sum them', async () => {
    await render(
      of(
        report({
          taxBuckets: [
            bucket({
              discountTotal: 500,
              cancelledLines: cancelled({ lineCount: 3, totalAmount: 696, discountTotal: 80 }),
            }),
          ],
          discounts: [
            discount({
              discountTotal: 500,
              promotionDiscountTotal: 300,
              unexplainedDiscountTotal: 200,
              cancelledLineCount: 3,
              cancelledDiscountTotal: 80,
            }),
          ],
        }),
      ),
    );

    // Two cells, two figures: the bucket prints what sold, and the cancelled half lives in its own cell.
    expect(cell(0, 'row-discount').trim()).toBe(money(500, 'MXN'));
    expect(cell(0, 'row-cancelled')).toContain(money(80, 'MXN'));

    // And the same on the discount row: `discountTotal` is what sold, the cancelled half is stated apart.
    const row = allByTestId('discount-row')[0];
    expect(row.querySelector('[data-testid="discount-total"]')?.textContent?.trim()).toBe(
      money(500, 'MXN'),
    );
    expect(row.querySelector('[data-testid="discount-cancelled"]')?.textContent).toContain(
      money(80, 'MXN'),
    );

    // 500 + 80 is the document's `discount_total`, and 580 is the one figure the screen must never print:
    // a reader has to be able to see which half sold and which half was cancelled.
    expect(text()).not.toContain(money(580, 'MXN'));
  });

  it('should render no figure at all while the read is pending', async () => {
    await render(NEVER, false);

    // The read was issued for the session company with no range, and nothing numeric is on screen yet:
    // not a zero, not a placeholder row, not a total card.
    expect(read).toHaveBeenCalledWith(COMPANY_ID, {});
    expect(byTestId('tax-discount-loading')).not.toBeNull();
    expect(text()).toContain('Cargando');
    expect(text()).not.toContain('MXN');
    expect(text()).not.toContain('0.0000');
    expect(allByTestId('tax-bucket-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
  });

  it("should render the endpoint's 400 as the error state and no figures", async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 400, statusText: 'Bad Request' })),
    );

    expect(byTestId('tax-discount-error')).not.toBeNull();
    expect(text()).toContain('La solicitud es inválida');
    expect(allByTestId('tax-bucket-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
    expect(byTestId('tax-discount-empty')).toBeNull();
    expect(read).toHaveBeenCalledTimes(1);

    byTestId('retry-tax-discount')?.click();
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
    expect(byTestId('tax-discount-error')).not.toBeNull();
    expect(allByTestId('tax-bucket-row')).toHaveLength(0);
  });

  it('should render an empty range as an empty report, with no row and no zero total', async () => {
    await render(of(report({ taxBuckets: [], taxTotals: [], discounts: [] })));

    expect(byTestId('tax-discount-empty')).not.toBeNull();
    expect(allByTestId('tax-bucket-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
    expect(allByTestId('discount-row')).toHaveLength(0);
    expect(text()).not.toContain(money(0, 'MXN'));
    expect(text()).not.toContain('0.0000');
  });

  it('should state the fiscal limit of the report on the page', async () => {
    await render(of(report()));

    // `L3`: the report stays on the sales side, and the page has to say so instead of letting a reader
    // assume it reconciles the fiscal documents.
    const limit = byTestId('fiscal-limit')?.textContent ?? '';
    expect(limit).toMatch(/ventas/i);
    expect(limit).toMatch(/fiscal/i);
    expect(limit).toMatch(/no reconcilia/i);
  });

  it('should split the discount cost per store with the line counts of each half', async () => {
    await render(
      of(
        report({
          discounts: [
            discount({
              promotionDiscountTotal: 300,
              promotionLineCount: 2,
              unexplainedDiscountTotal: 200,
              otherLineCount: 4,
            }),
          ],
        }),
      ),
    );

    const row = allByTestId('discount-row')[0];
    expect(row).toBeDefined();
    expect(row.textContent).toContain('Centro');
    // A big promotional spend and one deeply discounted sale look the same without the counts.
    expect(row.querySelector('[data-testid="discount-promotion"]')?.textContent).toContain(
      money(300, 'MXN'),
    );
    expect(row.querySelector('[data-testid="discount-promotion"]')?.textContent).toContain('2');
    expect(row.querySelector('[data-testid="discount-unexplained"]')?.textContent).toContain(
      money(200, 'MXN'),
    );
    expect(row.querySelector('[data-testid="discount-unexplained"]')?.textContent).toContain('4');
    expect(row.querySelector('[data-testid="discount-total"]')?.textContent).toContain(
      money(500, 'MXN'),
    );
  });
});
