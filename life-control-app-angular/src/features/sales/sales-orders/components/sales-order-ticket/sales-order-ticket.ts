import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  OnInit,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MoneyPipe } from '@shared/pipes/money.pipe';
import { SO_STATUS_LABELS } from '../../data/status-config';
import { SalesOrderService } from '../../data/sales-order.service';
import type { SalesOrder } from '../../models/sales-order.models';

/**
 * The printed ticket the operator hands over (`T8`, `S5`).
 *
 * **What it is.** A receipt: the store, the folio, the date, the lines, the total in the document's own currency
 * and — when this deployment has a public page — the QR the customer scans to invoice the ticket online before
 * the cut-off. Every value comes from the sale the server answered: the total is `sales_orders.total_amount` and
 * is never re-summed from the lines, for the same reason the item table stopped doing it (`T8` of
 * `odd/tasks/money-first-class.md`).
 *
 * **Why it prints itself.** `L11` decides «Automático al cobrar»: the page mounts this component only after a
 * charge succeeded, and the charge is the trigger. `window.print()` opens the browser's own dialog — a kiosk
 * browser prints without it, and that is a browser flag, not something this component can promise.
 *
 * **Why the print waits, and why it is once.** The receipt is printed once the claim block has settled: with the
 * QR decoded, or definitively without it. Printing on mount would hand over a ticket whose QR was still in
 * flight, which is a ticket nobody can claim. `printed` is a latch rather than a signal because a second print
 * would hand the customer a second receipt.
 *
 * **The claim block is a blob, never an `<img src>` to the API.** The app authenticates with a bearer token and an
 * `<img>` cannot send one, so the bytes are fetched with `responseType: 'blob'`, rendered through an object URL
 * and revoked when this component is destroyed — the same hand-off `fiscal-document-panel` uses for the XML
 * reprint. A QR this component cannot hand over is simply not rendered: no empty frame (requirement of `T8`) and
 * never the browser's broken-image icon on paper.
 *
 * **A `404` is the contract's one deliberate silence.** It means the deployment has no public base URL, the sale
 * carries no claim token, or the sale was never charged — `T8` prints a ticket only for a `Completed` sale — three
 * states in which a link would open nothing. The claim block is the part that goes; the receipt is the part that
 * stays. Any other failure is treated the same way, because a receipt printed without its QR is honest and one with
 * a broken frame is not. A sale of another store is not one of these: the API answers `403`, and the screen gets
 * here only after a charge it was allowed to make.
 */
@Component({
  selector: 'app-sales-order-ticket',
  standalone: true,
  imports: [DatePipe, MoneyPipe],
  templateUrl: './sales-order-ticket.html',
  styleUrl: './sales-order-ticket.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SalesOrderTicket implements OnInit {
  private readonly salesOrderService = inject(SalesOrderService);
  private readonly destroyRef = inject(DestroyRef);

  /** The charged sale the ticket states, exactly as the server answered it. */
  readonly order = input.required<SalesOrder>();

  /**
   * The store's display name.
   *
   * The sale states a store **id** and the page is the one that resolves the name, so this is an input instead of
   * a second read: the receipt has to say where the sale happened, not which UUID it happened at.
   */
  readonly storeName = input<string | null>(null);

  /**
   * Whether this sale has a ticket at all, read from the sale's own vocabulary (`S1`).
   *
   * Only a `Completed` sale was charged, and only a charged sale is something a customer takes away. The name
   * comes from `SO_STATUS_LABELS` so this component and the fiscal panel cannot end up naming two statuses.
   */
  readonly isCompleted = computed(() => this.order().statusName === SO_STATUS_LABELS['Completed']);

  /** The date format the receipt prints: the day and time the sale was rung up. */
  readonly dateFormat = 'dd/MM/yyyy HH:mm';

  private readonly _claimQrUrl = signal<string | null>(null);

  /** The claim block's object URL, or `null` while it is not ready and forever when it will not be. */
  readonly claimQrUrl = this._claimQrUrl.asReadonly();

  /** The object URL this component owns and must give back; `null` once it already did. */
  private objectUrl: string | null = null;

  /** One charge, one receipt: the latch that makes the automatic print exactly once. */
  private printed = false;

  constructor() {
    // An object URL is a handle the page owns until it gives it back: a destroyed ticket that kept it would leak
    // the QR for the life of the tab.
    this.destroyRef.onDestroy(() => this.releaseClaimQr());
  }

  ngOnInit(): void {
    if (!this.isCompleted()) {
      return;
    }

    this.readClaimQr();
  }

  /** The QR finished decoding: the one moment the receipt can be printed **with** it. */
  onClaimQrReady(): void {
    this.printOnce();
  }

  /**
   * The browser could not decode what the API answered.
   *
   * The claim block goes instead of being printed as a broken image, and the receipt still prints: the customer
   * can invoice at the counter, which is the state this ticket existed to make unnecessary, not impossible.
   */
  onClaimQrBroken(): void {
    this.releaseClaimQr();
    this.printOnce();
  }

  /**
   * Reads the claim QR as a blob for this sale's id (`T8`).
   *
   * The URL is the API's to state — the caller never names the public page — so this asks the sub-resource of the
   * sale and reads whatever bytes come back.
   */
  private readClaimQr(): void {
    this.salesOrderService
      .claimQr(this.order().id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (blob) => {
          // A 200 with no bytes is not a QR: handing it to an `<img>` is exactly the broken image the contract
          // refuses, so it is treated as a deployment without a claim block.
          if (blob.size === 0) {
            this.printOnce();
            return;
          }

          this.objectUrl = URL.createObjectURL(blob);
          this._claimQrUrl.set(this.objectUrl);
        },
        // A `404` is the contract's deliberate silence, and any other failure is the same silence for the page:
        // no claim block, and a receipt that still prints.
        error: () => this.printOnce(),
      });
  }

  /** Gives the object URL back and stops rendering it, exactly once per URL created. */
  private releaseClaimQr(): void {
    const url = this.objectUrl;
    this.objectUrl = null;
    this._claimQrUrl.set(null);

    if (url !== null) {
      URL.revokeObjectURL(url);
    }
  }

  private printOnce(): void {
    if (this.printed) {
      return;
    }

    this.printed = true;

    // The page and this component's own stylesheet can only reach what they own, and the application shell —
    // the sidebar and the toolbar — belongs to neither: without this class the receipt would be printed inside
    // the chrome that surrounds every routed page. `styles.scss` reads the class and hides everything it does
    // not name, and `afterprint` takes it off so a later screen is unaffected on screen as well as on paper.
    document.body.classList.add('printing-ticket');
    window.addEventListener('afterprint', this.clearPrintClass, { once: true });

    window.print();
  }

  private readonly clearPrintClass = (): void => {
    document.body.classList.remove('printing-ticket');
  };
}
