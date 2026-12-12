/**
 * Wire shape of `GET /api/companies/{companyId}/sales-reports/tax-discount`, the tax and discount report of a
 * range (`S1`, `S2` of `odd/tasks/sales-report-tax-discount.md`).
 *
 * The response is the **whole range in one payload**: a bucket per `(currency, store, tax code, rate)`, one
 * total per currency, and one discount bucket per `(currency, store)` — three statements over one predicate, so
 * a defect in one grain shows as a disagreement instead of becoming another's figure. The screen therefore
 * never paginates and **derives no number**: every figure it shows is a field of this document.
 *
 * Money is a JSON **number** because the API serializes `BigDecimal` like every other money field in this tree;
 * the columns behind it are `NUMERIC(19,4)`, which is the scale `MoneyPipe` prints.
 */

/** The two filters the read accepts — exactly these, no more. Blank bounds are omitted, never sent empty. */
export interface SalesTaxDiscountFilters {
  from?: string;
  to?: string;
}

/**
 * The cancelled lines of one bucket: their own figures, never folded into the bucket's money (`S7`).
 *
 * Cancelling a line writes only its `status`, so the row keeps `enabled = true`, keeps its derived
 * `tax_amount` and stays inside its document's `tax_total`. The report excludes them from the money and states
 * them here — positive, in the bucket's own currency — because a cancelled line did not sell and the difference
 * is the one fact that lets this report be reconciled against the document-based ones instead of quietly
 * disagreeing with them.
 */
export interface SalesTaxCancelledLines {
  lineCount: number;
  base: number;
  /**
   * The cancelled lines' own discount, stated beside the money they would have cost.
   *
   * Cancelling writes only `status`, so the line keeps its `discount_applied` inside the document's
   * `discount_total`. Without this figure the sold discount reads **below** the document with nothing a reader
   * could add back; with it, the sold half plus this one is what the document holds.
   */
  discountTotal: number;
  taxAmount: number;
  totalAmount: number;
}

/**
 * One `(currency, store, tax code, rate)` bucket: what was charged as tax, on which base, and what it cost in
 * discounts.
 *
 * The **rate is part of the identity**: the code says *what* was charged and the rate says *how much*, so two
 * lines of the same code under 8% and 16% are two answers and folding them would print a rate nobody applied.
 * `taxRate` is the **fraction** the line froze (`0.16`, never `16`); the screen converts it to a percentage from
 * the row, never from a constant.
 */
export interface SalesTaxBucket {
  currency: string;
  storeId: string;
  /** The store's name, `null` when its catalog row is odd (the API joins it `LEFT`). Named by its id then. */
  storeName: string | null;
  /** The code the line snapshotted (`IVA16`, `TASA_0`, `EXENTO`…). A zero-rate code is a bucket like any other. */
  taxCode: string;
  /** The frozen rate as a **fraction**: `0.16` is sixteen percent. */
  taxRate: number;
  lineCount: number;
  /** The taxable base, `subtotal - discountApplied` — not the line's subtotal, which the rate was never on. */
  base: number;
  taxAmount: number;
  /** `base + taxAmount`, the line's `final_price` summed. */
  totalAmount: number;
  discountTotal: number;
  /** The half of `discountTotal` that a `promotion_id` explains. */
  promotionDiscountTotal: number;
  /** The half it does not, so "what did promotions cost" cannot be inflated by a manual discount. */
  unexplainedDiscountTotal: number;
  cancelledLines: SalesTaxCancelledLines;
}

/**
 * The totals of one currency, from their own statement — never a fold of `taxBuckets`.
 *
 * Two currencies are never added together, so there is one of these per currency and no cross-currency figure
 * anywhere: not in the payload and not on the screen. `orderCount` counts **documents** while `lineCount` counts
 * lines, because one order can carry several tax codes: a bucket's `lineCount` sums to this one, an order count
 * cannot.
 */
export interface SalesTaxTotals {
  currency: string;
  orderCount: number;
  lineCount: number;
  base: number;
  taxAmount: number;
  totalAmount: number;
  discountTotal: number;
  promotionDiscountTotal: number;
  unexplainedDiscountTotal: number;
  cancelledLines: SalesTaxCancelledLines;
}

/**
 * What the discounts of one store cost in one currency, split between what a promotion explains and what it
 * does not (`S2`).
 *
 * Its own statement at the grain a promotion is asked about — `(currency, store)` — because folding the tax
 * buckets' discount figures by store would make a bucket-level defect invisible in that answer. `discountTotal`
 * is stated beside its two halves so their sum equalling it is an identity the reader can check, not an
 * assumption the API enforces by computing one from the other. The two line counts are what distinguishes a
 * large promotional spend from a single deeply discounted sale.
 */
export interface SalesDiscountBucket {
  currency: string;
  storeId: string;
  storeName: string | null;
  discountTotal: number;
  promotionDiscountTotal: number;
  unexplainedDiscountTotal: number;
  promotionLineCount: number;
  otherLineCount: number;
  /**
   * The lines of this store whose discount belongs to a cancelled line, and their discount.
   *
   * The discount figures above are what was given away **on what sold**; cancelling writes only `status`, so the
   * cancelled lines keep their own discount inside the document's `discount_total`. The two are stated apart and
   * never summed, because their sum is the document's figure and one number would hide which half is which.
   */
  cancelledLineCount: number;
  cancelledDiscountTotal: number;
}

/** The whole answer of one range. Both bounds are the ones applied, or `null` for an open end. */
export interface SalesTaxDiscountReport {
  companyId: string;
  from: string | null;
  to: string | null;
  taxBuckets: SalesTaxBucket[];
  taxTotals: SalesTaxTotals[];
  discounts: SalesDiscountBucket[];
}
