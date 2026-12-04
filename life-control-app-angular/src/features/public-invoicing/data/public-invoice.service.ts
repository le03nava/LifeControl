import { inject, Injectable } from '@angular/core';
import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { catchError, Observable, of, throwError } from 'rxjs';
import { ConfigService } from '@app/services/config.service';
import { SKIP_ERROR_NOTIFICATION } from '@shared/data/skip-error-notification';
import type {
  PublicInvoice,
  PublicReceiverFacts,
  PublicTicketSummary,
} from '../models/public-invoice.models';

/**
 * The two calls a printed ticket's QR makes, on the one path it encodes:
 * `/api/public/companies/{companyId}/tickets/{token}`.
 *
 * **Neither call raises the global toast, and that is a decision and not an omission.** `errorInterceptor` shows a
 * red notification for every `HttpErrorResponse`, and on this page the two most likely answers are not failures:
 * the read's `404` is the ticket's own state ("este ticket no es facturable") and the stamp's `404` is the same
 * state reached one step later. A toast for either would be the application shouting at a visitor about a fact
 * the page is about to state in its own words. So both requests set {@link SKIP_ERROR_NOTIFICATION} — the token
 * exists for exactly this shape, and it never suppresses the rethrow, so the page keeps every outcome.
 *
 * **The token is a path segment and never a query parameter.** It is a bearer secret: a query string is what ends
 * up in a log, in a referrer and in a screenshot.
 */
@Injectable({
  providedIn: 'root',
})
export class PublicInvoiceService {
  private readonly http = inject(HttpClient);
  private readonly configService = inject(ConfigService);

  /**
   * Reads the sale the ticket names.
   *
   * A `404` — an unknown token, a token of another company, a sale that is not `COMPLETED` — is **mapped to
   * `null`**: the endpoint answers one `404` for every cause of "not invoiceable" on purpose, so there is nothing
   * more to tell apart, and the page has a state to render instead of an error to explain. Every other failure is
   * rethrown unchanged for the page to decide about.
   */
  readTicket(companyId: string, claimToken: string): Observable<PublicTicketSummary | null> {
    return this.http
      .get<PublicTicketSummary>(this.ticketUrl(companyId, claimToken), {
        context: new HttpContext().set(SKIP_ERROR_NOTIFICATION, true),
      })
      .pipe(
        catchError((error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 404) {
            return of<PublicTicketSummary | null>(null);
          }
          return throwError(() => error);
        }),
      );
  }

  /**
   * Stamps the sale the ticket names, for whoever holds the paper.
   *
   * `facts` is the receiver stated inline (`S6`), or `null` when the sale already declares its own and there is
   * nothing to ask. The two answers that are not failures keep their own meaning: `200` is a replay of a document
   * this ticket already stamped, `201` a stamp this attempt caused.
   */
  stampTicket(
    companyId: string,
    claimToken: string,
    facts: PublicReceiverFacts | null,
  ): Observable<PublicInvoice> {
    return this.http.post<PublicInvoice>(this.ticketUrl(companyId, claimToken), facts, {
      context: new HttpContext().set(SKIP_ERROR_NOTIFICATION, true),
    });
  }

  /** The path the printed QR encodes, with the token as one encoded segment. */
  private ticketUrl(companyId: string, claimToken: string): string {
    return `${this.configService.apiUrl}/public/companies/${companyId}/tickets/${encodeURIComponent(claimToken)}`;
  }
}
