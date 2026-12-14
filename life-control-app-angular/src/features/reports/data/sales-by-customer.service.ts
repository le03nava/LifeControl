import { inject, Injectable, signal } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { catchError, finalize, Observable, tap, throwError } from 'rxjs';
import { ConfigService } from '@app/services/config.service';
import { SalesByCustomerFilters, SalesByCustomerReport } from '../models/sales-by-customer.models';

/** Copy shown when the read fails; the page maps its own resource error the same way. */
const LOAD_ERROR_MESSAGE = 'Error al cargar el reporte de ventas por cliente';

/** The only two query params the endpoint accepts, exactly. */
const FILTER_KEYS = ['from', 'to'] as const;

/**
 * Read-only access to the sales report by customer
 * (`GET /api/companies/{companyId}/sales-reports/by-customer`).
 *
 * The endpoint answers the **whole range in one payload** — a bucket per `(currency, customer)`, one
 * counter-sale bucket per currency and one total per currency from its own statement — so there is no
 * `page`/`size` here: slicing the answer would drop customers from a total the API already stated.
 *
 * The company always comes from the path and never from a query param. `from`/`to` are optional business dates
 * and **only the non-blank ones are sent**, because an absent bound is an open end and a blank value is not
 * "no bound", it is a value the endpoint would have to reject. The end-before-start rule is **not** duplicated
 * here: the endpoint answers 400 naming both dates, and a second rule in the client could drift from it.
 *
 * The shape mirrors `SalesReportService`, `SalesByItemService` and `TaxDiscountService`: `ConfigService.apiUrl`
 * builds the base, the last read is exposed as a signal, and `loading`/`error` are signals of their own. It is a
 * service of its own and not a second method on any of them, for the reason `SalesByItemService` states: the
 * four reports answer different questions, and one of them showing another's last answer would be a screen
 * rendering money from a report nobody asked for.
 */
@Injectable({
  providedIn: 'root',
})
export class SalesByCustomerService {
  private readonly http = inject(HttpClient);
  private readonly configService = inject(ConfigService);

  private readonly _report = signal<SalesByCustomerReport | null>(null);
  private readonly _loading = signal(false);
  private readonly _error = signal<string | null>(null);

  /** The last report read, or `null` before the first successful read. */
  readonly report = this._report.asReadonly();
  readonly loading = this._loading.asReadonly();
  readonly error = this._error.asReadonly();

  private reportUrl(companyId: string): string {
    return `${this.configService.apiUrl}/companies/${companyId}/sales-reports/by-customer`;
  }

  /** The report by customer of `companyId` for the range, both bounds inclusive and both optional. */
  getByCustomer(
    companyId: string,
    filters: SalesByCustomerFilters = {},
  ): Observable<SalesByCustomerReport> {
    this._loading.set(true);
    this._error.set(null);

    return this.http
      .get<SalesByCustomerReport>(this.reportUrl(companyId), {
        params: this.buildParams(filters),
      })
      .pipe(
        tap((result) => this._report.set(result)),
        catchError((err) => {
          this._error.set(LOAD_ERROR_MESSAGE);
          return throwError(() => err);
        }),
        finalize(() => this._loading.set(false)),
      );
  }

  private buildParams(filters: SalesByCustomerFilters): HttpParams {
    let params = new HttpParams();

    for (const key of FILTER_KEYS) {
      const value = filters[key]?.trim();
      if (value) {
        params = params.set(key, value);
      }
    }

    return params;
  }
}
