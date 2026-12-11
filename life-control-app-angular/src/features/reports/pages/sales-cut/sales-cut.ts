import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { CompanyContextService, httpErrorMessage } from '@shared/data';
import { MoneyPipe } from '@shared/pipes/money.pipe';
import { PageHeader } from '@shared/ui';
import { SalesReportService } from '../../data/sales-report.service';
import {
  SalesCutBucket,
  SalesCutFilters,
  SalesCutPaymentGroup,
} from '../../models/sales-report.models';

/** How each payment direction is labelled: a refund is never folded into the charges. */
const DIRECTION_LABELS: Record<string, string> = {
  CHARGE: 'Cobro',
  REFUND: 'Devolución',
};

/** One option of the store selector: the bucket's store, named as the answer names it. */
interface StoreOption {
  id: string;
  label: string;
}

/**
 * `Corte de ventas`: the read-only sales cut of a date range (`S9`, `T7` of
 * `odd/tasks/sales-report-period-cut.md`).
 *
 * The endpoint answers the whole range at once — a bucket per `(currency, store)`, the totals per currency and
 * the counts beside them — so this screen paginates nothing and **derives nothing**:
 *
 * - every number on the page is a field of the answer, `averageTicket` included, which arrives computed and is
 *   rendered exactly as it arrived;
 * - each bucket is rendered with **its own** currency through `MoneyPipe`, and no figure anywhere is a
 *   cross-currency sum, because this ecosystem has no exchange rate and the API states one total per currency;
 * - while the answer for the picked filters is unknown, **no figure is rendered at all** — no zeros and no
 *   placeholder totals. A failed read says so instead of showing an empty report, and a `null` `averageTicket`
 *   is an absence, never a `0` that would read as a real empty ticket.
 *
 * **The store selector is a view filter, not a query param.** The endpoint filters by range only, so choosing a
 * store narrows which buckets are shown while `totals` stays the company-wide statement the server sent. That
 * is why the options are the answer's own buckets instead of the store catalog: a catalog would list stores
 * that took no money, and it can only be read through the whole company → country → region → zone chain
 * (`CompanyStoreService.getStores`), while a report needs no such cascade. A store whose catalog row is odd
 * arrives with `storeName` `null` and is named by its id rather than by a name this screen would invent.
 *
 * The company is the route's `?companyId=` when present and the session's selection otherwise — the same
 * resolution `TaxRateList` uses — and the read is not issued at all without one.
 */
@Component({
  selector: 'app-sales-cut',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    MoneyPipe,
    PageHeader,
  ],
  templateUrl: './sales-cut.html',
  styleUrl: './sales-cut.scss',
})
export class SalesCut {
  private readonly route = inject(ActivatedRoute);
  private readonly companyContext = inject(CompanyContextService);
  private readonly salesReportService = inject(SalesReportService);

  /** The route's own company, captured once; it wins over the session's selection when it is there. */
  private readonly routeCompanyId = this.route.snapshot.queryParamMap.get('companyId');

  readonly companyId = computed(
    () => this.routeCompanyId ?? this.companyContext.currentCompany()?.id ?? null,
  );

  // The range: the only two filters the endpoint accepts.
  readonly fromDate = signal('');
  readonly toDate = signal('');

  /** The store whose buckets are shown; `null` means every store of the answer. */
  readonly selectedStoreId = signal<string | null>(null);

  /** The range as the query carries it: a blank bound is omitted so the end stays open. */
  readonly filters = computed<SalesCutFilters>(() => {
    const filters: SalesCutFilters = {};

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

  private readonly cutResource = rxResource({
    params: () => {
      const companyId = this.companyId();
      return companyId ? { companyId, filters: this.filters() } : undefined;
    },
    stream: ({ params }) => this.salesReportService.getPeriodCut(params.companyId, params.filters),
  });

  /** The answer for the current filters, or `null` while it is unknown. Nothing numeric renders without it. */
  readonly report = computed(() => (this.cutResource.hasValue() ? this.cutResource.value() : null));

  readonly loading = this.cutResource.isLoading;

  readonly error = computed(() => {
    const error = this.cutResource.error();
    return error ? httpErrorMessage(error) : null;
  });

  /**
   * The stores this answer holds, sorted by the name each bucket states.
   *
   * A store with no money in the range is not an option, because the report is the authority on that: offering
   * it would promise a bucket the server did not send.
   */
  readonly storeOptions = computed<StoreOption[]>(() => {
    const report = this.report();
    if (!report) {
      return [];
    }

    const labels = new Map<string, string>();
    for (const bucket of report.buckets) {
      if (!labels.has(bucket.storeId)) {
        labels.set(bucket.storeId, this.storeLabel(bucket));
      }
    }

    return [...labels]
      .map(([id, label]) => ({ id, label }))
      .sort((left, right) => left.label.localeCompare(right.label));
  });

  /** The buckets to render: the answer's own, narrowed to the selected store when there is one. */
  readonly buckets = computed<SalesCutBucket[]>(() => {
    const report = this.report();
    if (!report) {
      return [];
    }

    const storeId = this.selectedStoreId();
    return storeId === null
      ? report.buckets
      : report.buckets.filter((bucket) => bucket.storeId === storeId);
  });

  constructor() {
    // A filter change belongs to a new answer, so the store picked in the previous one is dropped rather than
    // silently filtering the new buckets with a store the operator no longer sees a reason for.
    effect(() => {
      this.companyId();
      this.filters();
      untracked(() => {
        if (this.selectedStoreId() !== null) {
          this.selectedStoreId.set(null);
        }
      });
    });
  }

  /** The bucket's store as the answer names it; an unnamed store is named by its id, never invented. */
  storeLabel(bucket: SalesCutBucket): string {
    return bucket.storeName ?? bucket.storeId;
  }

  /** A payment group's direction in words; an unknown direction is shown as it arrived. */
  directionLabel(direction: SalesCutPaymentGroup['direction']): string {
    return DIRECTION_LABELS[direction] ?? direction;
  }

  retry(): void {
    this.cutResource.reload();
  }
}
