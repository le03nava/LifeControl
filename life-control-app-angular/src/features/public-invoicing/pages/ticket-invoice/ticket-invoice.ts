import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  inject,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { httpErrorMessage, unwrapHttpError } from '@shared/data';
import { REGIMEN_FISCAL_OPTIONS } from '@shared/fiscal/regimen-fiscal';
import { USO_CFDI_OPTIONS } from '@shared/fiscal/uso-cfdi';
import { MoneyPipe } from '@shared/pipes/money.pipe';
import { PublicInvoiceService } from '../../data/public-invoice.service';
import type {
  PublicInvoice,
  PublicReceiverFacts,
  PublicTicketSummary,
} from '../../models/public-invoice.models';
import {
  RECEIVER_FACTS,
  type ReceiverFact,
  receiverFactsViolations,
} from '../../validation/receiver-facts';

/** The page's own sentence for the one refusal that belongs to the sale's state rather than to the request. */
const ALREADY_INVOICED =
  'Esta venta ya fue facturada. El comprobante no lo emitió este ticket: pedíselo al negocio que la emitió.';

/** The sentence for a `400` that carries no body at all — the API's for a blank token segment answers exactly that. */
const UNREADABLE_BODY =
  'No se pudo emitir la factura: revisá los datos fiscales del receptor e intentá de nuevo.';

/** The sentence for the quota, because "error" in front of a retry button tells the visitor nothing. */
const TOO_MANY_REQUESTS =
  'Hicimos demasiados intentos seguidos. Esperá unos segundos y volvé a intentar.';

/**
 * The page `/factura/:companyId/:claimToken` renders — what the printed ticket's QR opens (`S4`–`S6`, `T3` of
 * `odd/tasks/public-invoicing-page.md`).
 *
 * **It is public by absence, and that absence is declared in `app.routes.ts`**: no `canActivate` on the route,
 * so nothing redirects the visitor to Keycloak, and the bearer interceptor already sends a tokenless request
 * untouched. The page itself has no notion of a session, a company selection or a store — the path names the
 * company and the token names the sale.
 *
 * **The receiver is either the sale's own or the five facts, never a customer id (`S6`).** When the summary says
 * `receiverDeclared`, the page asks nothing and posts no body: the API invoices the sale's customer. Otherwise it
 * asks the five facts and its own rule — all five, each one named when missing — decides whether a request is
 * worth sending.
 *
 * **The three answers that look like failures and are not.** A `404` on the read (mapped to `null` by the
 * service) and a `404` on the stamp are the ticket's state, stated as such; a `200` on the stamp is a replay,
 * said in its own sentence. Only `400`, `409`, `429` and transport failures are failures, and each of them gets
 * the page's own copy so a refusal never lands in an empty box.
 *
 * **The XML is a download and never a rendering.** The stamped bytes come back in the `xml` field and are handed
 * to the browser as a `Blob` through a temporary object URL: the document the customer files and the document the
 * authority stamped have to be the same bytes, which a page that re-renders them cannot promise.
 */
@Component({
  selector: 'app-ticket-invoice',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ReactiveFormsModule,
    DatePipe,
    MoneyPipe,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
  ],
  templateUrl: './ticket-invoice.html',
  styleUrl: './ticket-invoice.scss',
})
export class TicketInvoice {
  private readonly route = inject(ActivatedRoute);
  private readonly publicInvoiceService = inject(PublicInvoiceService);
  private readonly formBuilder = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);

  /** The tenant the printed URL names, and the credential it carries. Both are path segments only. */
  private readonly companyId = this.route.snapshot.paramMap.get('companyId') ?? '';
  private readonly claimToken = this.route.snapshot.paramMap.get('claimToken') ?? '';

  private readonly ticketResource = rxResource({
    stream: () => this.publicInvoiceService.readTicket(this.companyId, this.claimToken),
  });

  /** The summary, `null` when the ticket is not invoiceable, `undefined` while there is no answer yet. */
  readonly ticket = computed<PublicTicketSummary | null | undefined>(() =>
    this.ticketResource.hasValue() ? this.ticketResource.value() : undefined,
  );

  readonly loading = computed(() => this.ticketResource.isLoading());

  /**
   * The read failure that is a failure — anything but the `404` the service already turned into `null`.
   *
   * The quota is the one status the page owns words for on **both** of its calls: a visitor who hit it while the
   * ticket was still loading is waiting on the same limit the stamp's sentence explains, so the read answers with
   * that same sentence instead of the shared "unexpected error" fallback.
   */
  readonly readFailure = computed<string | null>(() => {
    const failure = this.ticketResource.error();
    if (failure === undefined) {
      return null;
    }

    return failure instanceof HttpErrorResponse && failure.status === 429
      ? TOO_MANY_REQUESTS
      : httpErrorMessage(failure);
  });

  /** The ticket's own state: the read said there is nothing to invoice, or the stamp said it too late. */
  readonly notInvoiceable = computed(() => this._stampRefusedTheTicket() || this.ticket() === null);

  readonly regimenFiscalOptions = REGIMEN_FISCAL_OPTIONS;
  readonly usoCfdiOptions = USO_CFDI_OPTIONS;

  /** The five facts, all as non-nullable strings: "not stated" is the empty string and the rule names it. */
  readonly form = this.formBuilder.nonNullable.group({
    rfc: '',
    legalName: '',
    regimenFiscal: '',
    fiscalZipCode: '',
    defaultUsoCfdi: '',
  });

  private readonly _violations = signal<Partial<Record<ReceiverFact, string>>>({});
  private readonly _submitting = signal(false);
  private readonly _stampFailure = signal<string | null>(null);
  private readonly _stampRefusedTheTicket = signal(false);
  private readonly _invoice = signal<PublicInvoice | null>(null);
  private readonly _downloadFailure = signal<string | null>(null);

  /** The facts the last submit found missing, one sentence each, keyed by the API's property name. */
  readonly violations = this._violations.asReadonly();

  /** The same refusals as a list, which is what the banner renders. */
  readonly violationMessages = computed<string[]>(() =>
    RECEIVER_FACTS.filter((fact) => this._violations()[fact] !== undefined).map(
      (fact) => this._violations()[fact] as string,
    ),
  );

  readonly submitting = this._submitting.asReadonly();

  /** The refusal of the write, in the page's words. Never the API's sentence for `409`, which names the document. */
  readonly stampFailure = this._stampFailure.asReadonly();

  /** The stamped document, or `null` until this ticket stamps one. */
  readonly invoice = this._invoice.asReadonly();

  /** `true` when this ticket had already stamped the document: a success with its own sentence. */
  readonly replay = computed(() => this._invoice()?.stampedByThisAttempt === false);

  readonly downloadFailure = this._downloadFailure.asReadonly();

  /**
   * Asks for the document: the five facts when the sale declares no receiver, no body at all when it does.
   *
   * The five-fact rule runs **here**, before the request, so a missing fact costs the visitor nothing and the page
   * never posts a half profile the API would refuse with a `400`. Everything else about the receiver is the API's
   * rule and keeps its own sentence.
   */
  submit(): void {
    const sale = this.ticket();
    if (sale === null || sale === undefined || this._submitting() || this._invoice() !== null) {
      return;
    }

    this._stampFailure.set(null);

    const facts = sale.receiverDeclared ? null : this.receiverFacts();
    if (facts !== null) {
      const violations = receiverFactsViolations(facts);
      this._violations.set(violations);
      if (Object.keys(violations).length > 0) {
        return;
      }
    }

    this._submitting.set(true);
    this.publicInvoiceService
      .stampTicket(this.companyId, this.claimToken, facts)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (invoice) => {
          this._submitting.set(false);
          this._invoice.set(invoice);
        },
        error: (error: unknown) => {
          this._submitting.set(false);
          this.refuse(error);
        },
      });
  }

  /**
   * Reads the ticket again after a read failure, so the visitor's only recovery is a button and not a reload.
   */
  retryRead(): void {
    this.ticketResource.reload();
  }

  /**
   * Hands the stamped XML to the browser: one object URL, one synthetic anchor, and the revoke afterwards.
   *
   * The token is not part of the file name and neither is anything the API did not send: the name is the sale's
   * printed number, which is what the customer already has on the paper.
   */
  downloadXml(): void {
    const invoice = this._invoice();
    const sale = this.ticket();
    if (invoice === null || invoice.xml === null || sale === null || sale === undefined) {
      return;
    }

    this._downloadFailure.set(null);
    let objectUrl: string | null = null;

    try {
      objectUrl = URL.createObjectURL(new Blob([invoice.xml], { type: 'application/xml' }));
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = `factura-${sale.orderNumber}.xml`;
      anchor.rel = 'noopener';
      // In the tree only for the click: some browsers ignore an anchor that was never attached, and one left
      // behind is a link nobody asked for.
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
    } catch {
      this._downloadFailure.set(
        'No se pudo entregar el archivo al navegador. Volvé a intentar la descarga.',
      );
    } finally {
      // WebKit has aborted downloads whose object URL was revoked in the same task as the click, so the handle is
      // given back only once the current task — and everything the click scheduled in it — is over.
      const created = objectUrl;
      if (created !== null) {
        setTimeout(() => URL.revokeObjectURL(created), 0);
      }
    }
  }

  /** The five facts as the body carries them: trimmed, and named exactly as the API's properties are. */
  private receiverFacts(): PublicReceiverFacts {
    const value = this.form.getRawValue();
    return {
      rfc: value.rfc.trim(),
      legalName: value.legalName.trim(),
      regimenFiscal: value.regimenFiscal.trim(),
      fiscalZipCode: value.fiscalZipCode.trim(),
      defaultUsoCfdi: value.defaultUsoCfdi.trim(),
    };
  }

  /**
   * Turns one refused stamp into the sentence the visitor reads.
   *
   * `404` is the ticket's state and not a failure, so it is recorded as the state and shows no error at all.
   * `409` restates the sale's state in the page's words: the counter endpoint's sentence names the existing
   * document and its fiscal UUID, and a holder of the paper was not issued that document by this request.
   */
  private refuse(error: unknown): void {
    const status = error instanceof HttpErrorResponse ? error.status : null;

    if (status === 404) {
      this._stampRefusedTheTicket.set(true);
      return;
    }

    if (status === 409) {
      this._stampFailure.set(ALREADY_INVOICED);
      return;
    }

    if (status === 429) {
      this._stampFailure.set(TOO_MANY_REQUESTS);
      return;
    }

    if (status === 400) {
      // A body with no sentence is a refusal all the same — the API answers an empty `400` for a blank token
      // segment — so the page states the correction instead of showing an empty box.
      this._stampFailure.set(this.apiSentenceOf(error) ?? UNREADABLE_BODY);
      return;
    }

    this._stampFailure.set(httpErrorMessage(error));
  }

  /** The server's own sentence for an answer, when the answer carries one. */
  private apiSentenceOf(error: unknown): string | null {
    const body = unwrapHttpError(error)?.error as { message?: unknown } | null | undefined;
    const message = body?.message;

    return typeof message === 'string' && message.trim() !== '' ? message : null;
  }
}
