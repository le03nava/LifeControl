import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { PercentPipe } from '@angular/common';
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
import { TaxDiscountService } from '../../data/tax-discount.service';
import {
  SalesDiscountBucket,
  SalesTaxBucket,
  SalesTaxDiscountFilters,
} from '../../models/tax-discount.models';

/**
 * `Impuestos y descuentos`: the read-only tax and discount report of a date range (`S1`, `S2`, `T6`, `T7` of
 * `odd/tasks/sales-report-tax-discount.md`).
 *
 * The endpoint answers the whole range at once — a bucket per `(currency, store, tax code, rate)`, one total per
 * currency and one discount bucket per `(currency, store)` — so this screen paginates nothing and **derives
 * nothing**:
 *
 * - every figure on the page is a field of the answer, and each row prints its money through `MoneyPipe` with
 *   **its own** currency;
 * - the rate is a **fraction on the wire** (`0.16`) and is rendered as a percentage **from the row**, because the
 *   rate is part of the bucket's identity: two rates of one code are two answers, and a constant would print a
 *   rate nobody applied;
 * - a zero-rate bucket (`NA`, `TASA_0`, `EXENTO`) is a row like any other — filtering it would make "nothing was
 *   exempt" and "exempt sales were not grouped" the same sentence;
 * - there is no cross-currency figure anywhere: the API states one total per currency and this ecosystem has no
 *   exchange rate;
 * - the cancelled lines of a bucket are rendered **beside** its money and never inside it (`S7`): cancelling
 *   writes only `status`, so the line keeps its amounts inside the document's total, and stating the difference
 *   is what lets this report be reconciled against the document-based ones instead of quietly disagreeing;
 * - while the answer for the picked range is unknown, **no figure is rendered at all** — no zeros, no
 *   placeholders — and a failed read says so instead of showing an empty report;
 * - the range has **no client-side rule**: the endpoint answers 400 naming both dates, so a second rule here
 *   could only drift from it.
 *
 * **The fiscal limit is stated on the page, not only in a comment** (`L3`): this report reads the sales side —
 * what was charged and discounted on the documents — and does not reconcile against fiscal documents, because
 * that comparison already runs in the database when a document is stamped.
 *
 * The company is the route's `?companyId=` when present and the session's selection otherwise — the same
 * resolution `SalesCut` and `SalesByItem` use — and the read is not issued at all without one.
 */
@Component({
  selector: 'app-tax-discount',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MoneyPipe,
    PageHeader,
    PercentPipe,
  ],
  templateUrl: './tax-discount.html',
  styleUrl: './tax-discount.scss',
})
export class TaxDiscount {
  private readonly route = inject(ActivatedRoute);
  private readonly companyContext = inject(CompanyContextService);
  private readonly taxDiscountService = inject(TaxDiscountService);

  /** The route's own company, captured once; it wins over the session's selection when it is there. */
  private readonly routeCompanyId = this.route.snapshot.queryParamMap.get('companyId');

  readonly companyId = computed(
    () => this.routeCompanyId ?? this.companyContext.currentCompany()?.id ?? null,
  );

  // The range: the only two filters the endpoint accepts.
  readonly fromDate = signal('');
  readonly toDate = signal('');

  /** The range as the query carries it: a blank bound is omitted so the end stays open. */
  readonly filters = computed<SalesTaxDiscountFilters>(() => {
    const filters: SalesTaxDiscountFilters = {};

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
    stream: ({ params }) =>
      this.taxDiscountService.getTaxDiscount(params.companyId, params.filters),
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

  /** The tax buckets, exactly as the answer states them — a zero-rate one included, never filtered. */
  readonly taxBuckets = computed<SalesTaxBucket[]>(() => this.report()?.taxBuckets ?? []);

  /** One total per currency, exactly as the answer states them; never folded into a cross-currency figure. */
  readonly taxTotals = computed(() => this.report()?.taxTotals ?? []);

  /** The discount cost per `(currency, store)`, from its own statement and never folded out of the buckets. */
  readonly discounts = computed<SalesDiscountBucket[]>(() => this.report()?.discounts ?? []);

  /** The store as the answer names it; an unnamed store is named by its id, never invented. */
  storeLabel(row: { storeId: string; storeName: string | null }): string {
    return row.storeName ?? row.storeId;
  }

  retry(): void {
    this.reportResource.reload();
  }
}
