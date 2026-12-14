/**
 * Wire shape of `GET /api/companies/{companyId}/sales-reports/by-customer`, the sales report by customer of a
 * range (`S1`-`S4`, `S8` of `odd/tasks/sales-report-by-customer.md`).
 *
 * The response is the **whole range in one payload**: one bucket per `(currency, customer)`, one counter-sale
 * bucket per currency and one total per currency — three statements over one predicate, so a defect in one grain
 * shows as a disagreement instead of becoming another's figure. The screen therefore never paginates and
 * **derives no number**: every figure it shows is a field of this document.
 *
 * Two facts of this report are not the range's and are carried as the API states them: `firstPurchase` and
 * `lastPurchase` are the customer's min and max `COMPLETED` `order_date` across the whole tenant (`S8`), and
 * `returning` is measured against that boundary outside the range (`S3`).
 *
 * Money is a JSON **number** because the API serializes `BigDecimal` like every other money field in this tree;
 * the columns behind it are `NUMERIC(19,4)`, which is the scale `MoneyPipe` prints.
 */

/** The two filters the read accepts — exactly these, no more. Blank bounds are omitted, never sent empty. */
export interface SalesByCustomerFilters {
  from?: string;
  to?: string;
}

/**
 * One `(currency, customer)` bucket: what the customer bought, what it left and whether the range is new
 * business or the same person coming back.
 *
 * A bucket exists only where the customer has at least one `COMPLETED` order in the range, so `firstPurchase`
 * and `lastPurchase` are always dates: the lifetime aggregate that states them is over the tenant and cannot be
 * empty for a customer the range holds.
 */
export interface SalesByCustomerBucket {
  currency: string;
  customerId: string;
  /**
   * The name joined from `customers`, because `sales_orders` carries no name snapshot. A disabled customer
   * still resolves its name (`S4`).
   */
  customerName: string;
  orderCount: number;
  /** How many of those orders are logically deleted (`enabled = false`); they are inside the money. */
  deletedOrderCount: number;
  totalAmount: number;
  /**
   * `totalAmount / orderCount` at the schema's scale, or `null` on zero orders — never `0`, which would read
   * as a real ticket of nothing.
   */
  averageTicket: number | null;
  /** The customer's min `COMPLETED` `order_date` **across the whole tenant**, not inside the range (`S8`). */
  firstPurchase: string;
  /** The customer's max `COMPLETED` `order_date` **across the whole tenant**, not inside the range (`S8`). */
  lastPurchase: string;
  /**
   * `firstPurchase < from`: the boundary lives **outside** the range (`S3`, `S8`), and it is `false` for every
   * bucket when `from` is open, because the range then starts at the beginning. The screen prints this flag
   * and never recomputes it.
   */
  returning: boolean;
}

/**
 * The counter-sale bucket of one currency: no name and no id, because a null receiver is a fact about the sale
 * and not a missing value (`S4`), and a counter-sale bucket is not a customer and is never given a name
 * (`S5`).
 *
 * It is its own list, never folded into `buckets`: `V105` deleted the seeded `'Cliente General'` on purpose,
 * so there is no fake customer row to lean on.
 */
export interface SalesByCustomerCounterSale {
  currency: string;
  orderCount: number;
  deletedOrderCount: number;
  totalAmount: number;
  averageTicket: number | null;
}

/**
 * The totals of one currency, from their own statement — never a fold of `buckets` or `counterSales` (`S7`).
 *
 * Two currencies are never added together, so there is one of these per currency and no cross-currency figure
 * anywhere: not in the payload and not on the screen. The sum of the customer buckets plus the counter-sale
 * bucket reconciles with the period cut at the `(currency)` grain.
 */
export interface SalesByCustomerTotals {
  currency: string;
  orderCount: number;
  deletedOrderCount: number;
  totalAmount: number;
  averageTicket: number | null;
}

/** The whole answer of one range. Both bounds are the ones applied, or `null` for an open end. */
export interface SalesByCustomerReport {
  companyId: string;
  from: string | null;
  to: string | null;
  buckets: SalesByCustomerBucket[];
  counterSales: SalesByCustomerCounterSale[];
  totals: SalesByCustomerTotals[];
}
