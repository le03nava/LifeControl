import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { CompanyContextService, httpErrorMessage } from '@shared/data';
import { MoneyPipe } from '@shared/pipes/money.pipe';
import { PageHeader } from '@shared/ui';
import { SalesByCustomerService } from '../../data/sales-by-customer.service';
import {
  SalesByCustomerBucket,
  SalesByCustomerCounterSale,
  SalesByCustomerFilters,
} from '../../models/sales-by-customer.models';

/**
 * `Ventas por cliente`: the read-only sales report by customer of a date range (`S1`-`S5`, `S8`, `T5` of
 * `odd/tasks/sales-report-by-customer.md`).
 *
 * The endpoint answers the whole range at once — a bucket per `(currency, customer)`, one counter-sale bucket
 * per currency and one total per currency from its own statement — so this screen paginates nothing and
 * **derives nothing**:
 *
 * - every figure on the page is a field of the answer, and each row prints its money through `MoneyPipe` with
 *   **its own** currency; there is no cross-currency figure anywhere, because this ecosystem has no exchange
 *   rate and the API states one total per currency;
 * - the **counter sales have their own table**, physically apart from the customers and labelled so it reads as
 *   *not a customer* (`S4`, `S5`): a null receiver is a fact about the sale, `V105` deleted the seeded
 *   `'Cliente General'` on purpose, and a counter-sale bucket is never given a name and never merged into a
 *   customer row;
 * - the **new versus returning** label is the flag the API states and is never recomputed here: the boundary is
 *   the customer's first purchase *before the range* (`S3`, `S8`), which this screen does not hold;
 * - `firstPurchase` / `lastPurchase` are the customer's **lifetime** min and max `order_date` across the whole
 *   tenant (`S8`), so the screen prints them and never substitutes the range's bounds;
 * - an unknown `averageTicket` is rendered as an **absence** (`—`), never as `0`: the API states `null` on zero
 *   orders, and a zero ticket would read as a real sale of nothing;
 * - while the answer for the picked range is unknown, **no figure is rendered at all** — no zeros, no
 *   placeholders — and a failed read says so instead of showing an empty report;
 * - the range has **no client-side rule**: the endpoint answers 400 naming both dates, so a second rule here
 *   could only drift from it.
 *
 * The company is the route's `?companyId=` when present and the session's selection otherwise — the same
 * resolution `SalesCut`, `SalesByItem` and `TaxDiscount` use — and the read is not issued at all without one.
 */
@Component({
  selector: 'app-sales-by-customer',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MoneyPipe,
    PageHeader,
  ],
  templateUrl: './sales-by-customer.html',
  styleUrl: './sales-by-customer.scss',
})
export class SalesByCustomer {
  private readonly route = inject(ActivatedRoute);
  private readonly companyContext = inject(CompanyContextService);
  private readonly byCustomerService = inject(SalesByCustomerService);

  /** The route's own company, captured once; it wins over the session's selection when it is there. */
  private readonly routeCompanyId = this.route.snapshot.queryParamMap.get('companyId');

  readonly companyId = computed(
    () => this.routeCompanyId ?? this.companyContext.currentCompany()?.id ?? null,
  );

  // The range: the only two filters the endpoint accepts.
  readonly fromDate = signal('');
  readonly toDate = signal('');

  /** The range as the query carries it: a blank bound is omitted so the end stays open. */
  readonly filters = computed<SalesByCustomerFilters>(() => {
    const filters: SalesByCustomerFilters = {};

    const from = this.fromDate().trim();
    if (from) {
      filters.from = from;
    }
    const to = this.toDate().trim();
    if (to) {
      filters.to = to;
    }

    return filters;
  });

  private readonly reportResource = rxResource({
    params: () => {
      const companyId = this.companyId();
      return companyId ? { companyId, filters: this.filters() } : undefined;
    },
    stream: ({ params }) => this.byCustomerService.getByCustomer(params.companyId, params.filters),
  });

  /** The answer for the current range, or `null` while it is unknown. Nothing numeric renders without it. */
  readonly report = computed(() =>
    this.reportResource.hasValue() ? this.reportResource.value() : null,
  );

  readonly loading = this.reportResource.isLoading;

  readonly error = computed(() => {
    const error = this.reportResource.error();
    return error ? httpErrorMessage(error) : null;
  });

  /** One bucket per `(currency, customer)`, exactly as the answer states them. */
  readonly buckets = computed<SalesByCustomerBucket[]>(() => this.report()?.buckets ?? []);

  /**
   * The counter-sale buckets, kept in their own list and rendered in their own table: they are not customers
   * and are never folded into a customer row (`S4`, `S5`).
   */
  readonly counterSales = computed<SalesByCustomerCounterSale[]>(
    () => this.report()?.counterSales ?? [],
  );

  /** One total per currency, exactly as the answer states them; never folded into a cross-currency figure. */
  readonly totals = computed(() => this.report()?.totals ?? []);

  /**
   * The new/returning label, printed from the flag the API states (`S3`, `S8`).
   *
   * The boundary is the customer's first purchase *before the range*, which this screen does not hold, so
   * recomputing it from `firstPurchase` and `from` would flip a returning customer to new.
   */
  customerKind(bucket: SalesByCustomerBucket): string {
    return bucket.returning ? 'Recurrente' : 'Nuevo';
  }

  retry(): void {
    this.reportResource.reload();
  }
}
