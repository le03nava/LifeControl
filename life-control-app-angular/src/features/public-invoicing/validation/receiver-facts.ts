/**
 * The receiver's rule on the public page: **the five fiscal facts, all of them** (`S6` of
 * `odd/tasks/public-invoicing-page.md`).
 *
 * Not `features/customers/validation/fiscal-profile-complete.ts`, and the difference is the point. That module
 * implements the operator's rule, where a customer stating **none** of the four facts is a complete cash customer
 * and only a partial profile is refused. On a printed ticket the caller is stating a receiver *in order to be
 * invoiced*: a claim that states nothing has asked for nothing, and there is no such thing as a cash receiver of
 * a CFDI. So all five are required — and the fifth, the RFC, is the one the customer rule never asks for, because
 * `V109` makes `receptor_rfc` required on the document while `S2` keeps it optional in a customer's profile.
 *
 * Each refusal **names the fact** in the words the person filling the form reads, because "revisá los datos" in
 * front of five empty fields is the sentence that makes them guess.
 */

/** The five facts, in the order the public body carries them and the form shows them. */
export const RECEIVER_FACTS = [
  'rfc',
  'legalName',
  'regimenFiscal',
  'fiscalZipCode',
  'defaultUsoCfdi',
] as const;

/** One of the five facts, named the way the API's own property is named. */
export type ReceiverFact = (typeof RECEIVER_FACTS)[number];

/** The five strings the form holds; "not stated" is the empty string, which the page trims before sending. */
export type ReceiverFactsValue = Partial<Record<ReceiverFact, string | null>>;

/**
 * One sentence per fact, each naming it.
 *
 * The API's own `400` names the property (`regimenFiscal is required when …`); the page's sentence names the
 * field the visitor sees, because the person reading it is typing an RFC on a phone and not reading a log.
 */
export const RECEIVER_FACT_MESSAGES: Record<ReceiverFact, string> = {
  rfc: 'Falta el RFC del receptor.',
  legalName: 'Falta la razón social del receptor.',
  regimenFiscal: 'Falta el régimen fiscal del receptor.',
  fiscalZipCode: 'Falta el código postal fiscal del receptor.',
  defaultUsoCfdi: 'Falta el uso de CFDI del receptor.',
};

/**
 * Whether the value states one of the facts.
 *
 * Blank is not a declaration, for the same reason the API's canonical constructors collapse blank to `null`:
 * "stated" and "absent" are the only two honest answers a fiscal fact has.
 */
function isStated(value: string | null | undefined): boolean {
  return typeof value === 'string' && value.trim() !== '';
}

/**
 * The violations a receiver earns: **one per missing fact**, keyed by the API's own property name, or none when
 * all five are stated.
 *
 * There is no "none stated is fine" branch here — that branch is the operator's and it belongs to the customer
 * profile, not to a public claim.
 */
export function receiverFactsViolations(
  value: ReceiverFactsValue,
): Partial<Record<ReceiverFact, string>> {
  const violations: Partial<Record<ReceiverFact, string>> = {};

  for (const fact of RECEIVER_FACTS) {
    if (!isStated(value[fact])) {
      violations[fact] = RECEIVER_FACT_MESSAGES[fact];
    }
  }

  return violations;
}

/** Whether the receiver is complete, stated as one question so callers do not re-derive it from the map. */
export function receiverFactsComplete(value: ReceiverFactsValue): boolean {
  return Object.keys(receiverFactsViolations(value)).length === 0;
}
