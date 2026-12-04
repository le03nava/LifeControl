/**
 * The wire shapes of the surface a printed ticket's QR opens (`S4`–`S6` of `odd/tasks/public-invoicing-page.md`).
 *
 * They are the API's own answers, written once here so the page cannot invent a field the endpoint does not
 * send — and, more importantly, so it cannot *expect* one it deliberately withholds. The summary carries no line
 * items and no payments, and `receiverDeclared` is a fact and never an identity: the holder of one ticket must
 * not be able to learn anything about another customer.
 */

/**
 * One sale's minimal summary, as `GET /api/public/companies/{companyId}/tickets/{token}` answers it.
 *
 * Every money member is the document's own number (ADR-0002 decision 3): the parts are derived by the schema and
 * the total is their sum, so the page prints them and never recomputes them. `currency` is what they are
 * denominated in, and it is the code the amounts are rendered with — never the app's default.
 */
export interface PublicTicketSummary {
  /** The sale's printed number, the handle the customer already has on the paper. */
  orderNumber: string;
  /** The document date, as a local date-time string (`2026-12-04T10:15:00`). */
  orderDate: string;
  /** The sale's state code. Always `COMPLETED` on a `200`: any other state answers the same `404`. */
  status: string;
  /** The document's own currency code: what its money is denominated in. */
  currency: string;
  subtotal: number | null;
  discountTotal: number | null;
  taxTotal: number | null;
  roundingAdjustment: number | null;
  totalAmount: number | null;
  /** Whether the sale already names a receiver. **The fact, never the receiver.** */
  receiverDeclared: boolean;
}

/**
 * The five fiscal facts a public claim states about the receiver (`S6`), in the order the body carries them.
 *
 * There is no `customerId` here on purpose, and the omission is the rule: an id — or a search by RFC or name —
 * would let any holder of any ticket enumerate a company's customers, and the ticket is a bearer secret with no
 * second factor. The API refuses such a body with a `400` that names the field.
 */
export interface PublicReceiverFacts {
  rfc: string;
  legalName: string;
  regimenFiscal: string;
  fiscalZipCode: string;
  defaultUsoCfdi: string;
}

/**
 * The stamped document, as `POST` on the same path answers it.
 *
 * `stampedByThisAttempt` is what tells a first stamp from a replay: `true` means this request called the
 * authority, `false` means this ticket had already stamped the document and nothing was sent. `xml` is `null`
 * only for a replay of a stamped row that kept no artefact, which is why the download is offered per document
 * and never per page.
 */
export interface PublicInvoice {
  documentId: string;
  status: string;
  uuidFiscal: string;
  stampedAt: string;
  xml: string | null;
  stampedByThisAttempt: boolean;
}
