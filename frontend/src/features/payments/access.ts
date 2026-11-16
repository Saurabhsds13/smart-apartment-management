import { usePermissions } from '@/hooks';
import type { Permission } from '@/lib';

/** Permissions that open the payments / credits screens (any one of them). */
export const PAYMENT_PERMISSIONS: ReadonlyArray<Permission> = ['PAYMENT_RECORD', 'DUES_VIEW'];

export interface PaymentsAccess {
  /** Sees the payments and credits screens at all. */
  canView: boolean;
  /** Record a manual payment (Society_Admin / Accountant). */
  canRecord: boolean;
  /** Read dues, receipts, and credit balances. */
  canViewDues: boolean;
  /** Allocate a flat's account credit to invoices (Req 9.6). */
  canAdjust: boolean;
}

/**
 * UX affordances only (Req 17.1): the server authorizes every payment/credit call and
 * answers 403/404/409 when the client's guess is wrong.
 */
export function usePaymentsAccess(): PaymentsAccess {
  const { has, hasAny } = usePermissions();
  return {
    canView: hasAny(PAYMENT_PERMISSIONS),
    canRecord: has('PAYMENT_RECORD'),
    canViewDues: has('DUES_VIEW'),
    canAdjust: has('PAYMENT_ADJUST'),
  };
}
