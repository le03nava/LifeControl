import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { HttpErrorResponse, HttpClient } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, FormGroup, Validators, ReactiveFormsModule } from '@angular/forms';
import { SalesOrderService } from '../../data/sales-order.service';
import { ProfileService } from '@features/user/profile/data/profile.service';
import { CompanyStoreService } from '@features/companies/stores/data/company-store.service';
import { ConfigService } from '@app/services/config.service';
import { ApiError } from '@shared/models';
import {
  SalesOrderItemTable,
  type ItemTableRow,
} from '../../components/sales-order-item-table/sales-order-item-table';
import { ProductVariantSelector } from '../../components/product-variant-selector/product-variant-selector';
import { SalesOrderChargePanel } from '../../components/sales-order-charge-panel/sales-order-charge-panel';
import { SalesOrderTicket } from '../../components/sales-order-ticket/sales-order-ticket';
import { CustomerSelector } from '../../components/customer-selector/customer-selector';
import {
  FISCAL_ISSUABLE_STATUS,
  FiscalDocumentPanel,
} from '@features/fiscal/components/fiscal-document-panel/fiscal-document-panel';
import type {
  SalesOrder,
  SalesOrderRequest,
  SalesOrderItemRequest,
  SalePaymentRequest,
  PaymentMethodOption,
  CustomerOption,
} from '../../models/sales-order.models';
import type { ProductVariantOption } from '../../models/sales-order.models';
import { NotificationService } from '@shared/data/notification';
import type { SalesOrderHeaderControl } from '../../models/sales-order-control.models';
import {
  SO_STATUS_COLORS,
  SO_STATUS_LABELS,
  isTerminalSalesOrderStatus,
} from '../../data/status-config';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatChipsModule } from '@angular/material/chips';
import { ErrorBanner } from '@shared/ui';

@Component({
  selector: 'app-sales-order-edit',
  standalone: true,
  imports: [
    RouterLink,
    ReactiveFormsModule,
    ErrorBanner,
    SalesOrderItemTable,
    ProductVariantSelector,
    SalesOrderChargePanel,
    SalesOrderTicket,
    CustomerSelector,
    FiscalDocumentPanel,
    MatButtonModule,
    MatIconModule,
    MatTooltipModule,
    MatChipsModule,
  ],
  templateUrl: './sales-order-edit.html',
  styleUrl: './sales-order-edit.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SalesOrderEdit implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);
  private readonly salesOrderService = inject(SalesOrderService);
  private readonly profileService = inject(ProfileService);
  private readonly companyStoreService = inject(CompanyStoreService);
  private readonly http = inject(HttpClient);
  private readonly configService = inject(ConfigService);
  private readonly notificationService = inject(NotificationService);
  private readonly destroyRef = inject(DestroyRef);

  // ─── Route data ────────────────────────────────────────
  readonly orderId = signal<string | null>(this.route.snapshot.paramMap.get('id'));
  readonly isEditMode = computed(() => this.orderId() !== null);

  // ─── Header form ───────────────────────────────────────
  readonly headerForm = signal<FormGroup<SalesOrderHeaderControl>>(this.createForm());
  readonly serverErrors = signal<Record<string, string>>({});
  readonly generalError = signal<string | null>(null);
  readonly saving = signal(false);

  // ─── Per-row write tracking ─────────────────────────────
  //
  // Keyed by row id, not by index. An index stops identifying the same row the
  // moment another row is removed, and a single index cannot represent two writes
  // in flight: it would re-enable a row whose own write is still open, and an
  // edit made from the stale local copy would send the pre-edit value back to the
  // server, silently reverting the write that was already accepted.
  private readonly _savingRowIds = signal<ReadonlySet<string>>(new Set());

  /** Row ids with a write in flight. Only these rows' controls are disabled. */
  readonly savingRowIds = this._savingRowIds.asReadonly();

  // ─── Store from user preferences ────────────────────────
  readonly userStoreName = signal<string | null>(null);

  // ─── Loading state for the bootstrap GET (edit mode) ─────
  //
  // Gates the whole page, and only the bootstrap load may set it. No mutation
  // path may set it again: a page-level gate torn down by a row mutation is what
  // made scanning a barcode blank the screen. Row mutations use `syncing`.
  readonly initialLoading = signal(false);

  /**
   * Background re-sync of the order header alongside a row mutation.
   *
   * Deliberately does NOT gate the template. The status chip and `isModifiable` must
   * follow the server (Draft → Active on the first item) without paying for a
   * page rebuild.
   */
  readonly syncing = signal(false);

  // ─── Loaded order data (edit mode) ─────────────────────
  readonly loadedOrder = signal<SalesOrder | null>(null);
  /**
   * Whether the order's lines may still be edited — the same rule the backend applies (F-3):
   * only a terminal status closes the order, `Pending` included in the open ones.
   *
   * It used to be `statusName === 'Draft'`. That froze the line table from the first scanned line
   * onward, because adding a line moves the order from Draft to Active, while the API accepted
   * exactly those writes — so a wrongly scanned line could not be corrected from the screen even
   * though nothing refused it.
   */
  readonly isModifiable = computed(() => {
    const order = this.loadedOrder();
    if (!order) return true;
    return !isTerminalSalesOrderStatus(order.statusName);
  });

  /** Store name fetched from the stores API using profile cascade IDs. */
  readonly displayStoreName = computed(() => this.userStoreName());

  /**
   * The document's currency, stated by the sale itself (`sales_orders.currency`, `V80`).
   *
   * Empty while no order is loaded: the money surfaces render «(no currency)» in that state rather than a
   * currency nobody chose, which is the whole point of T8.
   */
  readonly orderCurrency = computed(() => this.loadedOrder()?.currency ?? '');

  /**
   * The document total as the server stated it, or `null` while the order has none.
   *
   * The page never sums the lines for this: `sales_orders.total_amount` is the server's breakdown result and a
   * client sum of unit prices is exactly what `recalculateTotalAmount` used to be.
   */
  readonly orderTotal = computed(() => this.loadedOrder()?.totalAmount ?? null);

  /** Header title: [StoreName] - OrderNumber/No Order. */
  readonly pageTitle = computed(() => {
    const order = this.loadedOrder();
    const parts: string[] = [];

    const store = this.displayStoreName();
    if (store) parts.push(store);

    parts.push(order?.orderNumber ?? (this.creating() ? 'Creating...' : 'No Order'));

    return parts.join(' - ');
  });

  // ─── Status display ────────────────────────────────────
  readonly statusColors = SO_STATUS_COLORS;
  readonly statusLabels = SO_STATUS_LABELS;

  /** Whether the order is Pending (eligible for charge). */
  readonly isPending = computed(() => {
    const order = this.loadedOrder();
    if (!order) return false;
    return order.statusName === 'Pending';
  });

  /** The sale's status name, or `''` before an order is loaded (create mode). */
  readonly saleStatus = computed(() => this.loadedOrder()?.statusName ?? '');

  /** The receiver the sale states, or `null` — a counter sale, which the fiscal panel reports as a gap. */
  readonly saleCustomerId = computed(() => this.loadedOrder()?.customerId ?? null);

  /**
   * Whether the sale is closed — the one status its fiscal document may be issued for (`S1` of
   * `odd/tasks/fiscal-document-screens.md`).
   *
   * The name comes from the fiscal panel's constant, which reads it from `status-config.ts`: the page states
   * which sale is chargeable and the panel states which one is invoiceable, so neither keeps a second copy of
   * the vocabulary.
   */
  readonly isCompleted = computed(() => this.saleStatus() === FISCAL_ISSUABLE_STATUS);

  // ─── Receiver ──────────────────────────────────────────
  //
  // A sale states a receiver or none, and none is a counter sale: no receiver, no fiscal profile, nothing to
  // invoice (`S2` of `odd/tasks/customer-tenant-isolation.md`). The page used to fetch a *fixed* customer id
  // (`00000000-0000-0000-0000-000000000001`, 'Cliente General') before the order existed and pre-select it, so
  // every sale created here named a receiver nobody chose — and `V105` deleted that row. The id is the sale's
  // own statement now: empty means a counter sale, and the only fetch is the one for an id an existing order
  // already names (the scoped read, which answers 404 for a customer of another company).

  /** The receiver's id as the sale states it; empty means a counter sale. */
  readonly receiverId = signal('');

  /** The receiver's name, presentation only. Empty when the sale states an id the read could not name. */
  private readonly receiverName = signal('');

  /** The customer the selector displays, or `null` when the sale states none. */
  readonly selectedCustomer = computed<CustomerOption | null>(() => {
    const id = this.receiverId();
    const name = this.receiverName();
    return id && name ? { id, name } : null;
  });

  /** Whether this sale has no receiver: the selector's empty state, rendered as «Mostrador». */
  readonly isCounterSale = computed(() => this.receiverId() === '');

  /**
   * The sequence of the receiver write the page is waiting on.
   *
   * Two selections can be in flight at once, and an answer that arrives out of order would otherwise put back
   * the receiver the operator already replaced — the same defect the row writers avoid by keying on the row id
   * instead of the index.
   */
  private receiverWriteSeq = 0;

  // ─── Auto-creation on init (create mode) ─────────────────
  readonly creating = signal(false);
  private readonly _storeReady = signal(false);

  // ─── Profile step readiness (the store name is resolved once it finished) ───
  //
  // This used to be the profile's four tenancy ancestors. `T14` removed them from the wire, and what
  // the effect below actually needs is "the profile step finished": the chain it carried was never read
  // anywhere else, and the store name now comes from the order's own store id through the flat read
  // (`T20`) instead of from a path the profile no longer supplies.
  private readonly _profileStepDone = signal(false);

  // ─── Line items ────────────────────────────────────────
  readonly lineItems = signal<ItemTableRow[]>([]);

  // ─── Scan / Search mode toggle ──────────────────────────
  readonly scanMode = signal(true);

  toggleScanMode(): void {
    this.scanMode.update((v) => !v);
  }

  /**
   * Reference to the scan field.
   *
   * Used to restore focus after a row mutation: a scan that leaves the field
   * blurred forces the operator to reach for the mouse before the next barcode.
   */
  private readonly variantSelector = viewChild(ProductVariantSelector);

  // ─── Charge / Cobrar ─────────────────────────────────────
  readonly paymentMethods = signal<PaymentMethodOption[]>([]);
  readonly charging = signal(false);

  /**
   * The sale whose ticket is on screen, set by a successful charge and by nothing else (`T8`, `L11`).
   *
   * The trigger is the charge — «Automático al cobrar» — so this is not derived from `loadedOrder().statusName`:
   * that would print a ticket every time an already-charged sale is opened, which is a receipt nobody asked for.
   * The value is the charge's own answer, because the receipt has to state what the server recorded.
   */
  readonly ticketOrder = signal<SalesOrder | null>(null);

  constructor() {
    // When the store is known, auto-create the order. The receiver is not a precondition: a counter sale
    // states none, and waiting for one is what the deleted default fetch used to satisfy.
    effect(() => {
      if (this._storeReady()) {
        this.autoCreateOrder();
      }
    });

    // In edit mode: when the profile step finished and the order is loaded, fetch store name
    effect(() => {
      const profileStepDone = this._profileStepDone();
      const order = this.loadedOrder();
      if (profileStepDone && order?.companyStoreId && this.isEditMode() && !this.userStoreName()) {
        this.fetchStoreName(order.companyStoreId);
      }
    });
  }

  ngOnInit(): void {
    const id = this.orderId();
    if (id) {
      this.loadOrder(id);
      this.loadProfile();
      this.loadPaymentMethods();
    } else {
      this.loadProfile();
      this.loadPaymentMethods();
    }
  }

  // ══════════════════════════════════════════════════════════
  // DATA LOADING
  // ══════════════════════════════════════════════════════════

  /**
   * Load the user's profile to seed the store preference, then resolve the store itself.
   *
   * <p>The profile stopped carrying the four tenancy ancestors (`T14` of
   * {@code company-scope-local-fallback}); what it still carries is the store preference, and the chain
   * is resolved from that store id through the flat store read (`T20`) — the same source the profile's
   * own cascade uses, and one the caller cannot forge.</p>
   */
  private loadProfile(): void {
    this.profileService
      .getProfile()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (profile) => {
          const storeId = profile.companyStoreId;
          if (!storeId) {
            this._profileStepDone.set(true);
            if (!this.isEditMode()) {
              this._storeReady.set(true);
            }
            return;
          }
          this.companyStoreService
            .getStoreById(storeId)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
              next: (store) => {
                this._profileStepDone.set(true);
                if (!this.isEditMode()) {
                  // Create mode: patch form and take the name from the same read.
                  this.headerForm().patchValue({ companyStoreId: store.id });
                  this.userStoreName.set(store.storeName);
                  this._storeReady.set(true);
                }
              },
              error: () => {
                this._profileStepDone.set(true);
                if (!this.isEditMode()) {
                  this._storeReady.set(true);
                }
              },
            });
        },
        error: () => {
          this._profileStepDone.set(true);
          if (!this.isEditMode()) {
            this._storeReady.set(true);
          }
        },
      });
  }

  /**
   * Resolves the store's display name from the store id alone — the flat read (`T20`).
   *
   * <p>It used to compose the full company → country → region → zone path, which the profile no longer
   * carries (`T14`); the flat read answers the same question with the id the order already has.</p>
   */
  private fetchStoreName(storeId: string): void {
    this.companyStoreService
      .getStoreById(storeId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (store) => this.userStoreName.set(store.storeName),
        error: () => {
          // Store name not critical — leave as null
        },
      });
  }

  /**
   * States the receiver the order names, and loads its name for display.
   *
   * <p><b>Why it is a read and not a default.</b> The deleted fetch asked for a <b>fixed</b> id before any
   * order existed, which is how every counter sale acquired a fictitious receiver. This one asks for the id
   * <b>this document</b> states, through the same scoped endpoint (`/customers/{id}`), so a customer of another
   * company answers 404 and nothing is fabricated. A failed name read leaves the id as the sale's own
   * statement: the receiver exists, the page just cannot name it.</p>
   */
  private loadReceiverName(id: string): void {
    this.http
      .get<CustomerOption>(`${this.configService.apiUrl}/customers/${id}`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (customer) => this.receiverName.set(customer.name),
        error: () => this.receiverName.set(''),
      });
  }

  /**
   * Called by the customer selector when the operator picks a receiver.
   *
   * Picking it is what writes it. The template carries no save control, so a receiver that lived only in the
   * form was a receiver the server never held: the fiscal panel reads the sale, and it reported a counter sale
   * over a receiver the operator had already chosen. Nothing is written while the page is creating a sale —
   * there is none yet, and the auto-creation carries the receiver instead.
   */
  onCustomerSelected(customer: CustomerOption): void {
    this.receiverId.set(customer.id);
    this.receiverName.set(customer.name);
    this.headerForm().controls.customerId.setValue(customer.id);

    this.persistReceiver();
  }

  /**
   * Writes the header the operator changed, and holds the server's answer as the sale.
   *
   * The answer is what both screens read: the status chip, the totals and the fiscal panel's receiver all come
   * from `loadedOrder`, so a write that did not land there would leave the page describing a sale the server
   * does not have.
   */
  private persistReceiver(): void {
    const id = this.orderId();
    if (!id) return;

    const seq = ++this.receiverWriteSeq;

    this.salesOrderService
      .update(id, this.headerRequest())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (order) => {
          if (seq !== this.receiverWriteSeq) return;
          this.loadedOrder.set(order);
        },
        error: (err: HttpErrorResponse) => {
          if (seq !== this.receiverWriteSeq) return;
          this.restoreReceiver();
          const apiError = err.error as ApiError | undefined;
          this.notificationService.showError(
            apiError?.message ?? 'Could not save the receiver of the sales order.',
          );
        },
      });
  }

  /**
   * Puts the selector back on the receiver the sale states, after a write the server refused.
   *
   * A closed sale is the case that reaches here: its header is terminal, so the API answers `409` and the
   * screen must not keep showing a receiver that no sale holds.
   */
  private restoreReceiver(): void {
    const stated = this.loadedOrder()?.customerId ?? '';
    this.headerForm().controls.customerId.setValue(stated);
    this.receiverId.set(stated);
    if (stated) {
      this.loadReceiverName(stated);
    } else {
      this.receiverName.set('');
    }
  }

  /**
   * The header as the API's request states it.
   *
   * One builder for every header write — the save the template no longer offers (`T7` of
   * `sale-receiver-at-issue`), the auto-creation and the receiver's own write — because two builders is how the
   * paths start sending different fields.
   */
  private headerRequest(): SalesOrderRequest {
    const formValue = this.headerForm().getRawValue();

    return {
      customerId: formValue.customerId || undefined,
      companyStoreId: formValue.companyStoreId,
      shiftId: formValue.shiftId || undefined,
    };
  }

  /** Auto-create the sales order once the store is known. A counter sale states no receiver. */
  private autoCreateOrder(): void {
    if (this.isEditMode()) return;

    this.creating.set(true);

    const request: SalesOrderRequest = this.headerRequest();

    this.salesOrderService
      .create(request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (created) => {
          this.creating.set(false);
          this.router.navigate(['/sales/orders', created.id]);
        },
        error: (err: HttpErrorResponse) => {
          this.creating.set(false);
          const apiError = err.error as ApiError | undefined;
          if (apiError?.message) {
            this.generalError.set(apiError.message);
          } else {
            this.generalError.set('Unexpected error during auto-creation. Please try again.');
          }
        },
      });
  }

  /** Load available payment methods for the Cobrar charge. */
  private loadPaymentMethods(): void {
    this.http
      .get<PaymentMethodOption[]>(`${this.configService.apiUrl}/payment-methods`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (methods) => {
          this.paymentMethods.set(methods);
        },
        error: () => {
          // Payment methods are non-critical — Cobrar buttons won't appear
        },
      });
  }

  /** Bootstrap load (edit mode). The only setter of `initialLoading`. */
  private loadOrder(id: string): void {
    this.initialLoading.set(true);
    this.generalError.set(null);
    this.salesOrderService
      .getSalesOrder(id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (order) => {
          this.loadedOrder.set(order);
          this.initialLoading.set(false);
          this.populateForm(order);
          this.populateLineItems(order.items);
        },
        error: (err: HttpErrorResponse) => {
          this.initialLoading.set(false);
          this.generalError.set(
            err.status === 404 ? 'Order not found.' : 'Error loading sales order.',
          );
        },
      });
  }

  /**
   * Refresh the order after a row mutation, without gating the template.
   *
   * The mutation already applied its own local change, so this call exists only
   * to pick up server-derived state (order status, totals). A failure is
   * non-fatal: the local row is authoritative, and the next successful mutation
   * or a reload reconciles it.
   */
  private syncOrder(id: string): void {
    this.syncing.set(true);
    this.salesOrderService
      .getSalesOrder(id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (order) => {
          this.loadedOrder.set(order);
          this.mergeLineItems(order.items);
          this.syncing.set(false);
        },
        error: () => this.syncing.set(false),
      });
  }

  /**
   * Reconcile the server's line items into the local rows by server id.
   *
   * Unlike {@link populateLineItems}, this preserves the local values of the row
   * with an edit in flight, and never drops a row the operator just added. Rows
   * the server no longer returns are dropped, so a delete performed elsewhere
   * still lands.
   */
  private mergeLineItems(items: SalesOrder['items']): void {
    const saving = this.savingRowIds();
    const incoming = new Map(items.map((item) => [item.id, this.toItemTableRow(item)]));

    this.lineItems.update((rows) => {
      const merged: ItemTableRow[] = [];

      rows.forEach((row) => {
        if (!row.id) {
          merged.push(row);
          return;
        }
        const serverRow = incoming.get(row.id);
        if (!serverRow) return;
        incoming.delete(row.id);
        // A row with its own write open keeps its local values: the server has
        // not seen that write yet, so its copy of the row is the older one.
        merged.push(saving.has(row.id) ? row : serverRow);
      });

      return [...merged, ...incoming.values()];
    });
  }

  private populateForm(order: SalesOrder): void {
    this.headerForm().patchValue({
      customerId: order.customerId ?? '',
      companyStoreId: order.companyStoreId,
      shiftId: order.shiftId ?? undefined,
      comments: null,
    });
    this.receiverId.set(order.customerId ?? '');
    if (order.customerId) {
      this.loadReceiverName(order.customerId);
    }
  }

  private populateLineItems(items: SalesOrder['items']): void {
    this.lineItems.set(items.map((item) => this.toItemTableRow(item)));
  }

  // ══════════════════════════════════════════════════════════
  // CHILD EVENT HANDLERS
  // ══════════════════════════════════════════════════════════

  /** Called by `<app-product-variant-selector>` when a variant is selected. */
  onVariantSelected(variant: ProductVariantOption): void {
    const orderId = this.orderId();
    if (!orderId) return;

    // No row is marked in flight: the row does not exist until the server
    // answers, so there is nothing to disable. Scanning twice appends two rows,
    // which is what the operator asked for.

    const request: SalesOrderItemRequest = {
      productVariantId: variant.id,
      quantity: 1,
      listPrice: variant.listPrice,
      discountApplied: 0,
    };

    this.salesOrderService
      .addItem(orderId, request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (created) => {
          this.lineItems.update((rows) => [...rows, this.toItemTableRow(created)]);
          // Pick up server-derived state (e.g. Draft → Active on the first item)
          // without gating the page: the operator scans the next barcode immediately.
          this.syncOrder(orderId);
          this.variantSelector()?.focusInput();
        },
        error: (err: HttpErrorResponse) => {
          this.handleItemError(err);
          // The add failed, but the next scan must still land without a click.
          this.variantSelector()?.focusInput();
        },
      });
  }

  /** Called by `<app-sales-order-item-table>` when a row's remove button is clicked. */
  onItemRemoved(index: number): void {
    const row = this.lineItems()[index];
    const orderId = this.orderId();
    const rowId = row.id;
    if (!rowId || !orderId) return;

    this.markRowSaving(rowId);

    this.salesOrderService
      .deleteItem(orderId, rowId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.lineItems.update((items) => items.filter((_, i) => i !== index));
          this.clearRowSaving(rowId);
        },
        error: (err: HttpErrorResponse) => {
          this.clearRowSaving(rowId);
          this.handleItemError(err);
        },
      });
  }

  /** Called by `<app-sales-order-item-table>` when quantity is changed on a row. */
  onQuantityChanged(data: { index: number; value: number }): void {
    const row = this.lineItems()[data.index];
    const orderId = this.orderId();
    const rowId = row.id;
    if (!rowId || !orderId) return;
    const previousValue = row.quantity;

    this.markRowSaving(rowId);

    const request: SalesOrderItemRequest = {
      productVariantId: row.productVariantId,
      quantity: data.value,
      listPrice: row.listPrice,
      discountApplied: row.discountApplied,
    };

    this.salesOrderService
      .updateItem(orderId, rowId, request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (updated) => {
          this.lineItems.update((items) =>
            items.map((item, i) =>
              i === data.index
                ? {
                    ...item,
                    quantity: updated.quantity,
                    listPrice: updated.listPrice,
                    discountApplied: updated.discountApplied,
                  }
                : item,
            ),
          );
          this.clearRowSaving(rowId);
        },
        error: () => {
          this.lineItems.update((items) =>
            items.map((item, i) =>
              i === data.index ? { ...item, quantity: previousValue } : item,
            ),
          );
          this.clearRowSaving(rowId);
        },
      });
  }

  /** Called by `<app-sales-order-item-table>` when list price is changed on a row. */
  onListPriceChanged(data: { index: number; value: number }): void {
    const row = this.lineItems()[data.index];
    const orderId = this.orderId();
    const rowId = row.id;
    if (!rowId || !orderId) return;
    const previousValue = row.listPrice;

    this.markRowSaving(rowId);

    const request: SalesOrderItemRequest = {
      productVariantId: row.productVariantId,
      quantity: row.quantity,
      listPrice: data.value,
      discountApplied: row.discountApplied,
    };

    this.salesOrderService
      .updateItem(orderId, rowId, request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (updated) => {
          this.lineItems.update((items) =>
            items.map((item, i) =>
              i === data.index
                ? {
                    ...item,
                    listPrice: updated.listPrice,
                    quantity: updated.quantity,
                    discountApplied: updated.discountApplied,
                  }
                : item,
            ),
          );
          this.clearRowSaving(rowId);
        },
        error: () => {
          this.lineItems.update((items) =>
            items.map((item, i) =>
              i === data.index ? { ...item, listPrice: previousValue } : item,
            ),
          );
          this.clearRowSaving(rowId);
        },
      });
  }

  /** Called by `<app-sales-order-item-table>` when discount is changed on a row. */
  onDiscountChanged(data: { index: number; value: number }): void {
    const row = this.lineItems()[data.index];
    const orderId = this.orderId();
    const rowId = row.id;
    if (!rowId || !orderId) return;
    const previousValue = row.discountApplied;

    this.markRowSaving(rowId);

    const request: SalesOrderItemRequest = {
      productVariantId: row.productVariantId,
      quantity: row.quantity,
      listPrice: row.listPrice,
      discountApplied: data.value,
    };

    this.salesOrderService
      .updateItem(orderId, rowId, request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (updated) => {
          this.lineItems.update((items) =>
            items.map((item, i) =>
              i === data.index
                ? {
                    ...item,
                    discountApplied: updated.discountApplied,
                    quantity: updated.quantity,
                    listPrice: updated.listPrice,
                  }
                : item,
            ),
          );
          this.clearRowSaving(rowId);
        },
        error: () => {
          this.lineItems.update((items) =>
            items.map((item, i) =>
              i === data.index ? { ...item, discountApplied: previousValue } : item,
            ),
          );
          this.clearRowSaving(rowId);
        },
      });
  }

  /** Called by the charge panel with the payments the operator stated. */
  onCharge(payments: SalePaymentRequest[]): void {
    const id = this.orderId();
    if (!id) return;

    this.charging.set(true);
    this.generalError.set(null);

    this.salesOrderService
      .chargeSalesOrder(id, payments)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (charged) => {
          this.charging.set(false);
          this.notificationService.showSuccess('Sales order charged successfully.');
          // A background sync, not a bootstrap reload: charging is a mutation
          // path, and no mutation path may re-arm the page gate.
          this.syncOrder(id);
          // The ticket goes on paper from the charge's own answer: the customer takes the receipt at the counter,
          // so it may not wait for a re-read. A charge that was refused never reaches this line, and the state is
          // left untouched, so a failed charge prints nothing (`T8`).
          this.ticketOrder.set(charged);
        },
        error: (err: HttpErrorResponse) => {
          this.charging.set(false);
          const message =
            err.error?.message ||
            (err.status === 400
              ? 'Order is not in Pending status.'
              : err.status === 404
                ? 'Sales order or payment method not found.'
                : 'Error charging the sales order.');
          this.notificationService.showError(message);
        },
      });
  }

  // ══════════════════════════════════════════════════════════
  // SAVE
  // ══════════════════════════════════════════════════════════

  onSave(): void {
    const form = this.headerForm();
    if (form.invalid) {
      form.markAllAsTouched();
      return;
    }

    this.serverErrors.set({});
    this.generalError.set(null);
    this.saving.set(true);

    const request: SalesOrderRequest = this.headerRequest();

    if (this.isEditMode()) {
      const id = this.orderId()!;
      this.salesOrderService
        .update(id, request)
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe({
          next: () => {
            this.saving.set(false);
            this.router.navigate(['/sales/orders']);
          },
          error: (err: HttpErrorResponse) => {
            this.saving.set(false);
            this.handleServerError(err);
          },
        });
    } else {
      this.salesOrderService
        .create(request)
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe({
          next: (created) => {
            this.saving.set(false);
            this.router.navigate(['/sales/orders', created.id]);
          },
          error: (err: HttpErrorResponse) => {
            this.saving.set(false);
            this.handleServerError(err);
          },
        });
    }
  }

  private handleServerError(err: HttpErrorResponse): void {
    if (err.status === 409) {
      this.serverErrors.set({});
      this.generalError.set('The order was concurrently modified. Please reload and try again.');
      return;
    }

    const apiError = err.error as ApiError | undefined;
    if (apiError?.errors && Object.keys(apiError.errors).length > 0) {
      this.serverErrors.set(apiError.errors);
      this.generalError.set(null);
    } else if (apiError?.message) {
      this.serverErrors.set({});
      this.generalError.set(apiError.message);
    } else {
      this.serverErrors.set({});
      this.generalError.set('Unexpected error. Please try again later.');
    }
  }

  private handleItemError(err: HttpErrorResponse): void {
    const message =
      err.error?.message ||
      (err.status === 409
        ? 'Insufficient stock for the requested quantity.'
        : 'An error occurred while updating the item.');
    this.notificationService.showError(message);
    this.generalError.set(message);
  }

  /** Convert a `SalesOrderItem` from the server into an `ItemTableRow`.
   *
   * The four money fields of the row are the server's own parts (`V81`'s `subtotal`, `V82`'s `taxAmount`, `V85`'s
   * `finalPrice`) and they are carried through, not recomputed: they used to be dropped here, which is what left
   * the table showing a client estimate in place of the server's statement (T8 of `odd/tasks/money-first-class.md`).
   */
  private toItemTableRow(item: {
    id: string;
    productVariantId: string;
    productVariantName?: string;
    quantity: number;
    listPrice: number;
    discountApplied: number;
    subtotal?: number;
    taxAmount?: number;
    finalPrice?: number;
    taxCode?: string | null;
    taxRate?: number | null;
  }): ItemTableRow {
    return {
      id: item.id,
      productVariantId: item.productVariantId,
      productVariantName: item.productVariantName ?? '',
      quantity: item.quantity,
      listPrice: item.listPrice,
      discountApplied: item.discountApplied,
      subtotal: item.subtotal ?? null,
      taxAmount: item.taxAmount ?? null,
      finalPrice: item.finalPrice ?? null,
      taxCode: item.taxCode ?? null,
      taxRate: item.taxRate ?? null,
    };
  }

  // ══════════════════════════════════════════════════════════
  // PER-ROW WRITE TRACKING
  // ══════════════════════════════════════════════════════════

  private markRowSaving(rowId: string): void {
    this._savingRowIds.update((ids) => new Set(ids).add(rowId));
  }

  private clearRowSaving(rowId: string): void {
    this._savingRowIds.update((ids) => {
      const next = new Set(ids);
      next.delete(rowId);
      return next;
    });
  }

  // ══════════════════════════════════════════════════════════
  // FORM HELPERS
  // ══════════════════════════════════════════════════════════

  private createForm(): FormGroup<SalesOrderHeaderControl> {
    return this.fb.group({
      // Not required: empty is a counter sale (`S2`). The store is, because the API refuses a sale without
      // one and the sale number is allocated per tenant, which the store is what resolves.
      customerId: this.fb.control(''),
      companyStoreId: this.fb.control('', Validators.required),
      shiftId: this.fb.control(''),
      comments: this.fb.control<string | null>(null),
    });
  }
}
