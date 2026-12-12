/**
 * Wire shape of `GET /api/companies/{companyId}/sales-reports/by-item`, the sales report by item of a range.
 *
 * The response is the **whole range in one payload**: a bucket per `(currency, store, variant)` plus one total
 * per currency, with the cancelled lines of every bucket stated as their own figures. The screen therefore
 * never paginates and never derives a number — every figure it shows is a field of this document.
 *
 * Money is a JSON **number** because the API serializes `BigDecimal` like every other money field in this tree;
 * the columns behind it are `NUMERIC(19,4)`, which is the scale `MoneyPipe` prints.
 */

/** The two filters the read accepts — exactly these, no more. Blank bounds are omitted, never sent empty. */
export interface SalesByItemFilters {
  from?: string;
  to?: string;
}

/**
 * The cancelled lines of one bucket: their own figures, never folded into the bucket's money.
 *
 * Cancelling a line writes only its `status`, so the row keeps its amounts and stays inside its document's
 * total. The report excludes them from the money and states them here, because a cancelled line did not sell and
 * the difference is the one fact that lets this report be reconciled against the document-based ones.
 */
export interface SalesByItemCancelledLines {
  count: number;
  subtotal: number;
  taxTotal: number;
  totalAmount: number;
}

/** One `(currency, store, variant)` bucket: what that variant sold, and what it made. */
export interface SalesByItemBucket {
  currency: string;
  storeId: string;
  /** The store's name, `null` when its catalog row is odd. The screen names it by its id, never invents one. */
  storeName: string | null;
  variantId: string;
  /** The name the line snapshotted at sale time; `null` only for a row written before the snapshot landed. */
  productName: string | null;
  variantName: string | null;
  orderCount: number;
  lineCount: number;
  quantity: number;
  subtotal: number;
  discountTotal: number;
  taxTotal: number;
  totalAmount: number;
  /** The quantity whose cost the ledger froze. `0` when it froze none — never `null`, which is the cost's shape. */
  costedQuantity: number;
  /** `quantity - costedQuantity`: the units sold without a frozen cost, so an unknown margin is sized. */
  uncostedQuantity: number;
  /**
   * What the ledger froze for the costed quantity, or `null` where it never costed the line.
   *
   * `null` and never `0`: a zero cost would print a 100% margin that nobody earned.
   */
  costAmount: number | null;
  /** `costAmount / costedQuantity`, already computed by the API, or `null` when nothing was costed. */
  unitCost: number | null;
  /** `subtotal - discountTotal - costAmount`. Tax never enters it: it is collected for somebody else. */
  marginAmount: number | null;
  /**
   * `marginAmount / (subtotal - discountTotal)` as a **fraction**, or `null` when the margin is unknown or the
   * net base is zero — a zero rate on money that was all discount would read as a margin of nothing.
   */
  marginRate: number | null;
  cancelledLines: SalesByItemCancelledLines;
}

/**
 * The totals of one currency over the range, over the same buckets and with their own statement.
 *
 * Its own statement in the API, never a fold of `buckets`: two currencies are never added together, so there is
 * one of these per currency and no cross-currency figure — not in the payload and not on the screen.
 */
export interface SalesByItemTotal {
  currency: string;
  orderCount: number;
  lineCount: number;
  quantity: number;
  subtotal: number;
  discountTotal: number;
  taxTotal: number;
  totalAmount: number;
  costedQuantity: number;
  uncostedQuantity: number;
  costAmount: number | null;
  unitCost: number | null;
  marginAmount: number | null;
  marginRate: number | null;
  cancelledLines: SalesByItemCancelledLines;
}

/** The whole answer of one range. Both bounds are the ones applied, or `null` for an open end. */
export interface SalesByItemReport {
  companyId: string;
  from: string | null;
  to: string | null;
  buckets: SalesByItemBucket[];
  totals: SalesByItemTotal[];
}
