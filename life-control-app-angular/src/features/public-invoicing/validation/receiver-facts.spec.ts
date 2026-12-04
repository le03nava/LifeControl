import {
  RECEIVER_FACTS,
  RECEIVER_FACT_MESSAGES,
  receiverFactsComplete,
  receiverFactsViolations,
} from './receiver-facts';

/**
 * The rule the public page states about the receiver (`S6` of `odd/tasks/public-invoicing-page.md`): **the five
 * fiscal facts, all of them**.
 *
 * It is deliberately not `features/customers/validation/fiscal-profile-complete.ts`. That module's "none stated
 * is a cash customer" carve-out is correct for an operator filling a customer's optional profile and wrong for a
 * public claim, where a ticket holder who states nothing has asked for nothing. Here the fifth fact — the RFC —
 * is required too, because `V109` makes `receptor_rfc` required on the document and the customer rule never asks
 * for it.
 */
describe('receiver facts', () => {
  const complete = {
    rfc: 'XAXX010101000',
    legalName: 'Cliente de Prueba SA de CV',
    regimenFiscal: '601',
    fiscalZipCode: '06600',
    defaultUsoCfdi: 'G03',
  };

  it('asks for exactly the five facts the public body carries, and nothing else', () => {
    expect(RECEIVER_FACTS).toEqual([
      'rfc',
      'legalName',
      'regimenFiscal',
      'fiscalZipCode',
      'defaultUsoCfdi',
    ]);
  });

  it('accepts a complete receiver', () => {
    expect(receiverFactsViolations(complete)).toEqual({});
    expect(receiverFactsComplete(complete)).toBe(true);
  });

  it('refuses an empty receiver and names every fact, including the RFC the customer rule omits', () => {
    const violations = receiverFactsViolations({});

    expect(Object.keys(violations).sort()).toEqual([...RECEIVER_FACTS].sort());
    expect(violations.rfc).toBe(RECEIVER_FACT_MESSAGES.rfc);
    expect(receiverFactsComplete({})).toBe(false);
  });

  it('names the one fact that is missing instead of a generic refusal', () => {
    const violations = receiverFactsViolations({ ...complete, fiscalZipCode: '' });

    expect(violations).toEqual({ fiscalZipCode: RECEIVER_FACT_MESSAGES.fiscalZipCode });
    expect(RECEIVER_FACT_MESSAGES.fiscalZipCode).toContain('código postal');
  });

  it('treats a blank or white-space-only value as not stated, the way the API collapses blank', () => {
    const violations = receiverFactsViolations({ ...complete, rfc: '   ', legalName: null });

    expect(Object.keys(violations).sort()).toEqual(['legalName', 'rfc']);
  });
});
