import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { DecimalPipe, PercentPipe } from '@angular/common';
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
import { SalesByItemService } from '../../data/sales-by-item.service';
import { SalesByItemBucket, SalesByItemFilters } from '../../models/sales-by-item.models';

/**
 * `Ventas por ítem`: the read-only sales report by item of a date range (`S1`, `S9`, `T6` of
 * `odd/tasks/sales-report-by-item.md`).
 *
 * The endpoint answers the whole range at once — a bucket per `(currency, store, variant)` plus one total per
 * currency — so this screen paginates nothing and **derives nothing**:
 *
 * - every figure on the page is a field of the answer, `marginRate` included, and each row prints its money
 *   through `MoneyPipe` with **its own** bucket currency;
 * - there is no cross-currency figure anywhere, because this ecosystem has no exchange rate and the API states
 *   one total per currency;
 * - an unknown cost is rendered as an **absence** (`—`) next to the quantity the ledger never costed, never as
 *   `0`: a zero cost would read as a 100% margin nobody earned;
 * - a `null` `marginRate` — the margin is unknown, or the net base was all discount — is an absence too;
 * - the cancelled lines of a bucket are rendered **beside** its money and never inside it, because a cancelled
 *   line did not sell: it keeps its amounts in the document's total, and stating the difference is what lets
 *   this report be reconciled with the document-based ones instead of quietly disagreeing with them;
 * - while the answer for the picked range is unknown, **no figure is rendered at all** — no zeros, no
 *   placeholders — and a failed read says so instead of showing an empty report.
 *
 * The company is the route's `?companyId=` when present and the session's selection otherwise — the same
 * resolution `SalesCut` uses — and the read is not issued at all without one.
 */
@Component({
  selector: 'app-sales-by-item',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    DecimalPipe,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MoneyPipe,
    PageHeader,
    PercentPipe,
  ],
  templateUrl: './sales-by-item.html',
  styleUrl: './sales-by-item.scss',
})
export class SalesByItem {
  private readonly route = inject(ActivatedRoute);
  private readonly companyContext = inject(CompanyContextService);
  private readonly byItemService = inject(SalesByItemService);

  /** The route's own company, captured once; it wins over the session's selection when it is there. */
  private readonly routeCompanyId = this.route.snapshot.queryParamMap.get('companyId');

  readonly companyId = computed(
    () => this.routeCompanyId ?? this.companyContext.currentCompany()?.id ?? null,
  );

  // The range: the only two filters the endpoint accepts.
  readonly fromDate = signal('');
  readonly toDate = signal('');

  /** The range as the query carries it: a blank bound is omitted so the end stays open. */
  readonly filters = computed<SalesByItemFilters>(() => {
    const filters: SalesByItemFilters = {};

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
    stream: ({ params }) => this.byItemService.getByItem(params.companyId, params.filters),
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

  /** The buckets to render, exactly as the answer states them. */
  readonly buckets = computed<SalesByItemBucket[]>(() => this.report()?.buckets ?? []);

  /** One total per currency, exactly as the answer states them; never folded into a cross-currency figure. */
  readonly totals = computed(() => this.report()?.totals ?? []);

  /** The variant as the line snapshotted it; a row without a snapshot is named by its id, never invented. */
  itemLabel(bucket: SalesByItemBucket): string {
    const product = bucket.productName ?? bucket.variantId;
    return bucket.variantName ? `${product} · ${bucket.variantName}` : product;
  }

  /** The store as the answer names it; an unnamed store is named by its id, never invented. */
  storeLabel(bucket: SalesByItemBucket): string {
    return bucket.storeName ?? bucket.storeId;
  }

  retry(): void {
    this.reportResource.reload();
  }
}
