import { inject, Injectable } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { ConfigService } from '@app/services/config.service';
import type {
  SalesOrder,
  SalesOrderItem,
  SalesOrderRequest,
  SalesOrderItemRequest,
  UpdateSalesOrderStatusRequest,
  ChargeSalesOrderRequest,
  SalePaymentRequest,
  Page,
} from '../models/sales-order.models';

/** HTTP service for the `/api/sales-orders` REST endpoints. */
@Injectable({
  providedIn: 'root',
})
export class SalesOrderService {
  private readonly configService = inject(ConfigService);
  private readonly http = inject(HttpClient);

  private get baseUrl(): string {
    return `${this.configService.apiUrl}/sales-orders`;
  }

  // ── Orders ────────────────────────────────────────────────────────

  /**
   * Fetch paginated sales orders with optional search filtering.
   * Search matches against `orderNumber` and `customerName` on the backend.
   */
  getSalesOrders(page = 0, size = 12, search?: string): Observable<Page<SalesOrder>> {
    let params = new HttpParams().set('page', page).set('size', size);
    if (search) {
      params = params.set('search', search);
    }
    return this.http.get<Page<SalesOrder>>(this.baseUrl, { params });
  }

  /** Fetch a single sales order by ID, including its line items. */
  getSalesOrder(id: string): Observable<SalesOrder> {
    return this.http.get<SalesOrder>(`${this.baseUrl}/${id}`);
  }

  /** Create a new sales order (status defaults to Draft on the backend). */
  create(request: SalesOrderRequest): Observable<SalesOrder> {
    return this.http.post<SalesOrder>(this.baseUrl, request);
  }

  /** Update the header fields of an existing sales order. */
  update(id: string, request: SalesOrderRequest): Observable<SalesOrder> {
    return this.http.put<SalesOrder>(`${this.baseUrl}/${id}`, request);
  }

  /** Advance or cancel the sales order status via PATCH. */
  updateStatus(id: string, request: UpdateSalesOrderStatusRequest): Observable<SalesOrder> {
    return this.http.patch<SalesOrder>(`${this.baseUrl}/${id}/status`, request);
  }

  /** Enable a previously disabled sales order. */
  enable(id: string): Observable<SalesOrder> {
    return this.http.patch<SalesOrder>(`${this.baseUrl}/${id}/enable`, null);
  }

  /**
   * Charge a sales order: Pending → Completed, the payment rows appended, the stock booked.
   *
   * The body states a list of payments (ADR-0002 decision 5, `T7b`): between them they add up to the document's
   * total exactly (M3), and only a cash payment may state a tender and its change (M4).
   */
  chargeSalesOrder(id: string, payments: SalePaymentRequest[]): Observable<SalesOrder> {
    return this.http.patch<SalesOrder>(`${this.baseUrl}/${id}/charge`, {
      payments,
    } satisfies ChargeSalesOrderRequest);
  }

  /**
   * Fetch the claim QR of a charged sale, as the API renders it (`T8`).
   *
   * **Why this is the one read on this service that asks for a blob.** The app authenticates with a bearer token,
   * which an `<img src>` cannot send, so the bytes are fetched here and the caller hands them to the browser
   * through an object URL — the same hand-off `FiscalDocumentService.reprintXml` uses for the XML.
   *
   * **Why it states no URL of its own.** What the QR encodes is the public page the API configured
   * (`app.ticket.public-base-url` + `/factura/{companyId}/{claimToken}`); the caller asks for the sale's QR and
   * never names the target, so a printed code cannot point somewhere the server did not choose.
   *
   * A `404` is an answer and not a failure of this method: it means the deployment has no public base URL, the
   * sale carries no claim token, or the sale was never charged — `T8` prints a ticket only for a completed sale —
   * and the caller (the ticket) decides that it prints the receipt without the claim block. A sale of another store
   * is not this case: the API answers `403`. `responseType: 'blob'` is load-bearing and is why this is not a plain
   * `get`: without it the SVG would arrive as text and a UTF-8 decode would be applied to bytes it does not own.
   */
  claimQr(id: string): Observable<Blob> {
    return this.http.get(`${this.baseUrl}/${id}/claim-qr`, { responseType: 'blob' });
  }

  /** Soft-delete (disable) a sales order. */
  delete(id: string): Observable<void> {
    return this.http.delete<void>(`${this.baseUrl}/${id}`);
  }

  // ── Items ─────────────────────────────────────────────────────────

  /** Fetch all line items for a given sales order. */
  getItems(orderId: string): Observable<SalesOrderItem[]> {
    return this.http.get<SalesOrderItem[]>(`${this.baseUrl}/${orderId}/items`);
  }

  /** Add a new line item to an existing sales order. */
  addItem(orderId: string, request: SalesOrderItemRequest): Observable<SalesOrderItem> {
    return this.http.post<SalesOrderItem>(`${this.baseUrl}/${orderId}/items`, request);
  }

  /** Update an existing line item. */
  updateItem(
    orderId: string,
    itemId: string,
    request: SalesOrderItemRequest,
  ): Observable<SalesOrderItem> {
    return this.http.put<SalesOrderItem>(`${this.baseUrl}/${orderId}/items/${itemId}`, request);
  }

  /**
   * Remove a line item from a sales order. The backend refuses it while the order is terminal and
   * for a line that no longer holds stock (Cancelled or already deleted); a settled line is removed
   * through the order `PUT`.
   */
  deleteItem(orderId: string, itemId: string): Observable<void> {
    return this.http.delete<void>(`${this.baseUrl}/${orderId}/items/${itemId}`);
  }

  /** Update the status of a single line item. */
  updateItemStatus(orderId: string, itemId: string, statusId: string): Observable<SalesOrderItem> {
    return this.http.patch<SalesOrderItem>(`${this.baseUrl}/${orderId}/items/${itemId}/status`, {
      statusId,
    });
  }
}
