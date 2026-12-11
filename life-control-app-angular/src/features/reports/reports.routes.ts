import { Routes } from '@angular/router';

/**
 * Feature routes for `/reports`.
 *
 * Two children, both read-only reports: the audit trail (`''`, the activity log) and the sales cut
 * (`sales-cut`, `S9` of `odd/tasks/sales-report-period-cut.md`). The admin gate lives on the parent
 * `reports` entry in `app.routes.ts` — `keycloakRoleGuard` with `roles: [LC_ADMIN]` and
 * `clientId: 'life-control-client'`, the client-role shape the activity log's `hasRole('lc-admin')`
 * mirrors — so a direct URL is refused before this lazy chunk is requested. The sales-cut endpoint
 * itself admits `lc-sales` too; the screen is reached by `lc-admin` until the parent gate says
 * otherwise, and no child route re-declares a gate of its own.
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
];
