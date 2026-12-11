/**
 * Wire shape of `GET /api/companies/{companyId}/sales-reports/period-cut`, the sales cut of a date range.
 *
 * The response is the **whole range in one payload**, not a page: a bucket per `(currency, store)` plus the
 * totals per currency, and the two count lists that sit outside the money. The screen therefore never
 * paginates, never sums two buckets and never derives an average — every number it shows is a field of this
 * document, and `averageTicket` arrives already computed.
 *
 * Money is a JSON **number** because the API serializes `BigDecimal` like every other money field in this
 * tree; the columns behind it are `NUMERIC(19,4)`, which is the scale `MoneyPipe` prints.
 */

/** Which way a payment moved money. A refund is its own direction, never a negative charge. */
export type SalePaymentDirection = 'CHARGE' | 'REFUND';

/**
 * The three filters the read accepts — exactly these, no more.
 *
 * `from`/`to` are ISO business dates (`yyyy-MM-dd`) compared against `sales_orders.order_date`, both
 * inclusive. An absent bound is an open end and is never sent as a blank value.
 */
export interface SalesCutFilters {
  from?: string;
  to?: string;
}

/** One `(currency, store)` bucket: what the store took, and how it was paid. */
export interface SalesCutBucket {
  currency: string;
  storeId: string;
  /**
   * The store's name, `null` when its catalog row is odd.
   *
   * The bucket is left-joined on purpose so a store whose catalog row is missing still shows its money; the
   * screen names such a bucket by its id instead of inventing a name for it.
   */
  storeName: string | null;
  /** How many `COMPLETED` orders the bucket holds. */
  orderCount: number;
  /** How many of those orders are logically deleted (`enabled = false`); they are inside the money. */
  deletedOrderCount: number;
  subtotal: number;
  discountTotal: number;
  taxTotal: number;
  roundingAdjustment: number;
  totalAmount: number;
  /**
   * `totalAmount / orderCount`, computed by the API.
   *
   * `null` when `orderCount` is 0: a zero would read as a real empty ticket, so the absence is stated as an
   * absence. It is rendered as it arrives and never recomputed here.
   */
  averageTicket: number | null;
  /** Payments of this bucket, grouped by method and direction, so a drawer can be counted per method. */
  payments: SalesCutPaymentGroup[];
}

/** One method-and-direction group of payments inside a bucket. */
export interface SalesCutPaymentGroup {
  methodId: string;
  methodName: string;
  direction: SalePaymentDirection;
  /** How many `sale_payment` rows the group holds. Voided ones are excluded by the API, never subtracted. */
  paymentCount: number;
  amount: number;
  /**
   * `null` when no payment of the group counted a tender — a non-cash method never hands money over. Never `0`,
   * which would report a customer who handed over nothing.
   */
  tenderedAmount: number | null;
  changeAmount: number | null;
}

/**
 * The totals of one currency over the range.
 *
 * Its own statement in the API, never a fold of `buckets`: two currencies are never added together, so there
 * is one of these per currency and no cross-currency figure — not in the payload and not on the screen.
 */
export interface SalesCutTotal {
  currency: string;
  orderCount: number;
  deletedOrderCount: number;
  subtotal: number;
  discountTotal: number;
  taxTotal: number;
  roundingAdjustment: number;
  totalAmount: number;
  averageTicket: number | null;
}

/** How many orders of one state the range holds. `COMPLETED` is excluded: those are the money. */
export interface SalesCutOrdersNotCompleted {
  status: string;
  count: number;
}

/**
 * Payments per currency whose order is **not** `COMPLETED`.
 *
 * Outside every bucket and never added to the totals, because a cancelled order that already recorded money
 * is a fact the report surfaces instead of hiding.
 */
export interface SalesCutPaymentsWithoutCompletedOrder {
  currency: string;
  paymentCount: number;
  amount: number;
}

/** The whole answer of one range. */
export interface SalesPeriodCutReport {
  companyId: string;
  /** The bound the answer applied, or `null` for an open end. */
  from: string | null;
  to: string | null;
  buckets: SalesCutBucket[];
  totals: SalesCutTotal[];
  ordersNotCompleted: SalesCutOrdersNotCompleted[];
  paymentsWithoutCompletedOrder: SalesCutPaymentsWithoutCompletedOrder[];
}
