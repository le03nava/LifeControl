import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { NEVER, Observable, of, throwError } from 'rxjs';
import { CompanyContextService } from '@shared/data';
import { formatMoney } from '@shared/pipes/money.pipe';
import { SalesByItemService } from '../../data/sales-by-item.service';
import {
  SalesByItemBucket,
  SalesByItemCancelledLines,
  SalesByItemReport,
  SalesByItemTotal,
} from '../../models/sales-by-item.models';
import { SalesByItem } from './sales-by-item';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';

/**
 * The sales report by item screen (`S1`, `S9`, `T6` of `odd/tasks/sales-report-by-item.md`).
 *
 * What holds the screen to the record, in the order an operator meets it:
 *
 * 1. **No figure while the answer is unknown** — loading renders words, never a zero and never a row.
 * 2. **Every bucket prints its money in its own currency** and no figure ever mixes the two, because this
 *    ecosystem has no exchange rate.
 * 3. **An unknown cost is an absence.** `costAmount` and `marginAmount` `null` render `—`, never a formatted
 *    zero that would read as a 100% margin nobody earned.
 * 4. **The units the ledger never costed are stated**, because an absence without a size is not a fact an
 *    operator can act on.
 * 5. **A cancelled line is stated beside the money, never inside it**: the bucket's Total cell keeps
 *    `totalAmount` and the cancelled figures live in their own cell.
 * 6. **A `null` `marginRate` is an absence too** — the margin is unknown, or the net base was all discount.
 * 7. **A failed read says so** instead of rendering an empty report, and the retry re-issues the read.
 * 8. **An empty answer is an empty report**: the empty state is rendered and no row is invented.
 */
describe('SalesByItem', () => {
  let fixture: ComponentFixture<SalesByItem>;
  let read: ReturnType<typeof vi.fn>;

  /** Money as the app's `MoneyPipe` renders it in the spec's locale, so the expectation is the same rule. */
  const money = (amount: number, currency: string): string =>
    formatMoney(amount, currency, 'en-US') ?? '';

  const cancelled = (
    overrides: Partial<SalesByItemCancelledLines> = {},
  ): SalesByItemCancelledLines => ({
    count: 0,
    subtotal: 0,
    taxTotal: 0,
    totalAmount: 0,
    ...overrides,
  });

  const bucket = (overrides: Partial<SalesByItemBucket> = {}): SalesByItemBucket => ({
    currency: 'MXN',
    storeId: 'store-centro',
    storeName: 'Centro',
    variantId: 'variant-piel-rojo',
    productName: 'Piel vacuno',
    variantName: 'Rojo',
    orderCount: 4,
    lineCount: 6,
    quantity: 12.5,
    subtotal: 12500,
    discountTotal: 250,
    taxTotal: 2000,
    totalAmount: 14250,
    costedQuantity: 12.5,
    uncostedQuantity: 0,
    costAmount: 8000,
    unitCost: 640,
    marginAmount: 4250,
    marginRate: 0.3469,
    cancelledLines: cancelled(),
    ...overrides,
  });

  const total = (overrides: Partial<SalesByItemTotal> = {}): SalesByItemTotal => ({
    currency: 'MXN',
    orderCount: 4,
    lineCount: 6,
    quantity: 12.5,
    subtotal: 12500,
    discountTotal: 250,
    taxTotal: 2000,
    totalAmount: 14250,
    costedQuantity: 12.5,
    uncostedQuantity: 0,
    costAmount: 8000,
    unitCost: 640,
    marginAmount: 4250,
    marginRate: 0.3469,
    cancelledLines: cancelled(),
    ...overrides,
  });

  const report = (overrides: Partial<SalesByItemReport> = {}): SalesByItemReport => ({
    companyId: COMPANY_ID,
    from: '2026-12-01',
    to: '2026-12-07',
    buckets: [bucket()],
    totals: [total()],
    ...overrides,
  });

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Renders the screen over a mocked read that answers `answer`. */
  async function render(answer: Observable<SalesByItemReport>, settled = true): Promise<void> {
    read = vi.fn(() => answer);

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [SalesByItem],
      providers: [
        provideRouter([]),
        { provide: SalesByItemService, useValue: { getByItem: read } },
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

    fixture = TestBed.createComponent(SalesByItem);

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

  it('should render no figure at all while the read is pending', async () => {
    await render(NEVER, false);

    // The read was issued for the session company with no range, and nothing numeric is on screen yet:
    // not a zero, not a placeholder row.
    expect(read).toHaveBeenCalledWith(COMPANY_ID, {});
    expect(byTestId('by-item-loading')).not.toBeNull();
    expect(text()).toContain('Cargando');
    expect(text()).not.toContain('MXN');
    expect(text()).not.toContain('0.0000');
    expect(allByTestId('by-item-row')).toHaveLength(0);
  });

  it('should render one row per bucket, each with its own currency and no cross-currency total', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({ currency: 'MXN', storeId: 'store-centro', storeName: 'Centro' }),
            bucket({
              currency: 'USD',
              storeId: 'store-frontera',
              storeName: 'Frontera',
              quantity: 9,
              subtotal: 8000,
              discountTotal: 0,
              taxTotal: 1000,
              totalAmount: 9000,
              costAmount: 5000,
              marginAmount: 3000,
              marginRate: 0.375,
            }),
          ],
          totals: [
            total({ currency: 'MXN' }),
            total({
              currency: 'USD',
              quantity: 9,
              subtotal: 8000,
              discountTotal: 0,
              taxTotal: 1000,
              totalAmount: 9000,
              costAmount: 5000,
              marginAmount: 3000,
              marginRate: 0.375,
            }),
          ],
        }),
      ),
    );

    const rows = allByTestId('by-item-row');
    expect(rows).toHaveLength(2);
    // The MXN bucket prints its money in MXN and the USD bucket in USD, each from its own field.
    expect(rows[0].querySelector('[data-testid="row-total"]')?.textContent).toContain(
      money(14250, 'MXN'),
    );
    expect(rows[1].querySelector('[data-testid="row-total"]')?.textContent).toContain(
      money(9000, 'USD'),
    );
    expect(rows[0].textContent).not.toContain(money(14250, 'USD'));
    expect(rows[1].textContent).not.toContain(money(9000, 'MXN'));

    const cards = allByTestId('total-card');
    expect(cards).toHaveLength(2);
    expect(cards[0].textContent).toContain('MXN');
    expect(cards[1].textContent).toContain('USD');
    // 14250 + 9000 is the sum the screen must never print: no exchange rate exists in this ecosystem.
    expect(text()).not.toContain(money(23250, 'MXN'));
    expect(text()).not.toContain(money(23250, 'USD'));
  });

  it('should render an unknown cost and margin as an absence, never as a formatted zero', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({
              costedQuantity: 0,
              uncostedQuantity: 12.5,
              costAmount: null,
              unitCost: null,
              marginAmount: null,
              marginRate: null,
            }),
          ],
          totals: [total({ costAmount: null, marginAmount: null, marginRate: null })],
        }),
      ),
    );

    // A zero cost would print a 100% margin nobody earned, so the cell says nothing is known.
    expect(byTestId('row-cost')?.textContent).toContain('—');
    expect(byTestId('row-cost')?.textContent).not.toContain(money(0, 'MXN'));
    expect(byTestId('row-margin')?.textContent).toContain('—');
    expect(byTestId('row-margin')?.textContent).not.toContain(money(0, 'MXN'));
  });

  it('should state the units the ledger never costed, and stay silent when there are none', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({
              quantity: 12.5,
              costedQuantity: 10.5,
              uncostedQuantity: 2,
              costAmount: 7000,
              marginAmount: 5250,
              marginRate: 0.4285,
            }),
          ],
        }),
      ),
    );

    const note = byTestId('row-uncosted');
    expect(note).not.toBeNull();
    expect(note?.textContent).toContain('2');
    expect(note?.textContent).toMatch(/margen/i);

    await render(of(report({ buckets: [bucket({ uncostedQuantity: 0 })] })));

    // Nothing was left uncosted: the note is not rendered at all, instead of a zero row.
    expect(byTestId('row-uncosted')).toBeNull();
  });

  it('should render the cancelled lines beside the money and leave the total untouched', async () => {
    await render(
      of(
        report({
          buckets: [
            bucket({
              totalAmount: 14250,
              cancelledLines: cancelled({
                count: 3,
                subtotal: 600,
                taxTotal: 96,
                totalAmount: 696,
              }),
            }),
          ],
        }),
      ),
    );

    // The cancelled figures are their own cell, and the bucket's total is still exactly `totalAmount`.
    const cancelledCell = byTestId('row-cancelled')?.textContent ?? '';
    expect(cancelledCell).toContain('3');
    expect(cancelledCell).toContain(money(696, 'MXN'));
    expect(byTestId('row-total')?.textContent?.trim()).toBe(money(14250, 'MXN'));
    expect(text()).not.toContain(money(14946, 'MXN'));
  });

  it('should render a null margin rate as an absence and a fraction as a percentage', async () => {
    await render(
      of(
        report({
          buckets: [bucket({ marginRate: null })],
          totals: [total({ marginRate: null })],
        }),
      ),
    );

    expect(byTestId('row-margin-rate')?.textContent).toContain('—');
    expect(byTestId('row-margin-rate')?.textContent).not.toContain('%');

    await render(of(report({ buckets: [bucket({ marginRate: 0.25 })] })));

    expect(byTestId('row-margin-rate')?.textContent).toContain('25%');
  });

  it('should state the read failed and read again when the operator retries', async () => {
    await render(
      throwError(() => new HttpErrorResponse({ status: 500, statusText: 'Server Error' })),
    );

    expect(byTestId('by-item-error')).not.toBeNull();
    expect(text()).toContain('Ocurrió un error en el servidor. Intentá de nuevo más tarde.');
    expect(byTestId('by-item-empty')).toBeNull();
    expect(allByTestId('by-item-row')).toHaveLength(0);
    expect(read).toHaveBeenCalledTimes(1);

    byTestId('retry-by-item')?.click();
    await settle();

    expect(read).toHaveBeenCalledTimes(2);
  });

  it('should render an empty answer as an empty report instead of inventing a row', async () => {
    await render(of(report({ buckets: [], totals: [] })));

    expect(byTestId('by-item-empty')).not.toBeNull();
    expect(allByTestId('by-item-row')).toHaveLength(0);
    expect(allByTestId('total-card')).toHaveLength(0);
    expect(text()).not.toContain('0.0000');
  });
});
