import { inject, Injectable, signal } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { catchError, finalize, Observable, tap, throwError } from 'rxjs';
import { ConfigService } from '@app/services/config.service';
import { SalesCutFilters, SalesPeriodCutReport } from '../models/sales-report.models';

/** Copy shown when the read fails; the page maps its own resource error the same way. */
const LOAD_ERROR_MESSAGE = 'Error al cargar el corte de ventas';

/** The only two query params the endpoint accepts, exactly. */
const FILTER_KEYS = ['from', 'to'] as const;

/**
 * Read-only access to the sales cut (`GET /api/companies/{companyId}/sales-reports/period-cut`).
 *
 * The endpoint answers the **whole range in one payload** — a bucket per `(currency, store)`, the totals per
 * currency and the two count lists beside them — so there is no `page`/`size` here: pagination is not a
 * concept this report has, and slicing the answer would drop stores from a total that the API already stated.
 *
 * The company always comes from the path and never from a query param. `from`/`to` are optional business
 * dates and **only the non-blank ones are sent**, because an absent bound is an open end and a blank value
 * is not "no bound", it is a value the endpoint would have to reject.
 *
 * The shape mirrors `ActivityLogService`: `ConfigService.apiUrl` builds the base, the last report read is
 * exposed as a signal, and `loading`/`error` are signals of their own.
 */
@Injectable({
  providedIn: 'root',
})
export class SalesReportService {
  private readonly http = inject(HttpClient);
  private readonly configService = inject(ConfigService);

  private readonly _report = signal<SalesPeriodCutReport | null>(null);
  private readonly _loading = signal(false);
  private readonly _error = signal<string | null>(null);

  /** The last cut read, or `null` before the first successful read. */
  readonly report = this._report.asReadonly();
  readonly loading = this._loading.asReadonly();
  readonly error = this._error.asReadonly();

  private reportUrl(companyId: string): string {
    return `${this.configService.apiUrl}/companies/${companyId}/sales-reports/period-cut`;
  }

  /** The cut of `companyId` for the range, both bounds inclusive and both optional. */
  getPeriodCut(companyId: string, filters: SalesCutFilters = {}): Observable<SalesPeriodCutReport> {
    this._loading.set(true);
    this._error.set(null);

    return this.http
      .get<SalesPeriodCutReport>(this.reportUrl(companyId), { params: this.buildParams(filters) })
      .pipe(
        tap((result) => this._report.set(result)),
        catchError((err) => {
          this._error.set(LOAD_ERROR_MESSAGE);
          return throwError(() => err);
        }),
        finalize(() => this._loading.set(false)),
      );
  }

  private buildParams(filters: SalesCutFilters): HttpParams {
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
