import { Routes } from '@angular/router';

/**
 * Feature routes for `/reports`.
 *
 * Five children, all read-only reports: the audit trail (`''`, the activity log), the sales cut
 * (`sales-cut`, `S9` of `odd/tasks/sales-report-period-cut.md`), the sales report by item (`by-item`,
 * `S9` of `odd/tasks/sales-report-by-item.md`), the tax and discount report (`tax-discount`, `T7` of
 * `odd/tasks/sales-report-tax-discount.md`) and the sales report by customer (`by-customer`, `T6` of
 * `odd/tasks/sales-report-by-customer.md`).
 *
 * The gate lives on the parent `reports` entry in `app.routes.ts` — `keycloakRoleGuard` with
 * `roles: SALES_REPORT_ROLES` (`['lc-admin', 'lc-sales']`) and `clientId: 'life-control-client'`, the
 * client-role shape the activity log's `hasRole('lc-admin')` mirrors — so a direct URL is refused before this
 * lazy chunk is requested. The parent gate used to be `lc-admin` only while the sales-report endpoints admit
 * `lc-admin` **or** `lc-sales`; that gap (`L6` of the period-cut record, `S10` of the by-item record) is
 * closed since 2026-12-11, so both sales screens are reached by either role. The **activity log is the one
 * child narrower than the parent**: its endpoint is `hasRole('lc-admin')`, so a `lc-sales` caller reaches the
 * route and the read answers 403. No child route re-declares a gate of its own.
 *
 * No guard is re-declared here on purpose: the legacy `data: { role: 'admin' }` form this feature's
 * `users-admin` sibling carries is read against the **realm** roles, so it would refuse every holder
 * of the `lc-admin` client role — exactly the callers these endpoints admit.
 */
export const reportsRoutes: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./pages/activity-log-list/activity-log-list').then((m) => m.ActivityLogList),
  },
  {
    path: 'sales-cut',
    loadComponent: () => import('./pages/sales-cut/sales-cut').then((m) => m.SalesCut),
  },
  {
    path: 'by-item',
    loadComponent: () => import('./pages/by-item/sales-by-item').then((m) => m.SalesByItem),
  },
  {
    // Appended, so no sibling's path moved. Its endpoint is `hasAnyRole('lc-admin','lc-sales')`, the pair the
    // parent gate already names, so this child declares no gate of its own — exactly like the two above.
    path: 'tax-discount',
    loadComponent: () => import('./pages/tax-discount/tax-discount').then((m) => m.TaxDiscount),
  },
  {
    // Appended, so no sibling's path moved. Its endpoint is `hasAnyRole('lc-admin','lc-sales')`, the pair the
    // parent gate already names, so this child declares no gate of its own — exactly like the three above.
    path: 'by-customer',
    loadComponent: () =>
      import('./pages/by-customer/sales-by-customer').then((m) => m.SalesByCustomer),
  },
];
