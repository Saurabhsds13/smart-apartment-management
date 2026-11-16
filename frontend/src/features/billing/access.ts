import { usePermissions } from '@/hooks';

/** UX affordances only (Req 17.1): the server authorizes every billing call. */
export function useBillingAccess() {
  const { has } = usePermissions();
  return {
    canConfigureRules: has('CHARGE_RULE_CONFIGURE'),
    canRunInvoices: has('INVOICE_GENERATE'),
    canViewDues: has('DUES_VIEW'),
  };
}
