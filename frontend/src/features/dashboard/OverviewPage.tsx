import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useAuth, usePermissions } from '@/hooks';
import { ROLE_LABELS } from '@/lib';
import { MAINTENANCE_PERMISSIONS } from '@/features/maintenance/access';
import { FACILITY_PERMISSIONS } from '@/features/facilities/access';

interface DashboardCard {
  key: string;
  to: string;
  title: string;
  description: string;
}

/**
 * Role-aware overview. Cards only link to screens that exist and that the
 * actor's permissions unlock; the server still authorizes every call (Req 17.1).
 */
export function OverviewPage(): JSX.Element {
  const { session } = useAuth();
  const { has, hasAny } = usePermissions();
  const firstName = session?.user.displayName.split(' ')[0] ?? '';
  const inSociety = Boolean(session?.society);
  const roles = (session?.roles ?? []).map((r) => ROLE_LABELS[r] ?? r);

  useEffect(() => {
    document.title = 'Overview · Societix';
  }, []);

  const cards: DashboardCard[] = [];
  if (has('PROPERTY_STRUCTURE_MANAGE')) {
    cards.push({
      key: 'buildings',
      to: '/buildings',
      title: 'Buildings & flats',
      description: 'Set up the wings, blocks, and units of your society.',
    });
  }
  if (has('RESIDENT_MANAGE')) {
    cards.push({
      key: 'residents',
      to: '/residents',
      title: 'Residents',
      description: 'Search the resident directory and manage owners, tenants, and family members.',
    });
  }
  if (inSociety) {
    cards.push({
      key: 'notifications',
      to: '/notifications',
      title: 'Notifications',
      description: 'Announcements, reminders, and updates sent to you.',
    });
  }
  if (inSociety && has('ANNOUNCEMENT_VIEW')) {
    cards.push({
      key: 'announcements',
      to: '/announcements',
      title: 'Announcements',
      description: has('ANNOUNCEMENT_PUBLISH')
        ? 'Publish notices to the whole society, a building, or a flat.'
        : 'Official communications from your society.',
    });
  }
  if (inSociety && hasAny(MAINTENANCE_PERMISSIONS)) {
    cards.push({
      key: 'maintenance',
      to: '/maintenance',
      title: 'Maintenance',
      description: has('MAINTENANCE_REQUEST_RAISE')
        ? 'Raise a request for your flat or a common area and follow it to resolution.'
        : 'Work through the maintenance requests assigned to you.',
    });
  }

  if (inSociety && hasAny(['VISITOR_RECORD', 'VISITOR_LOG_VIEW'])) {
    cards.push({
      key: 'visitors',
      to: '/visitors',
      title: 'Visitors',
      description: has('VISITOR_RECORD')
        ? 'Record visitor entries and exits and review the visitor log.'
        : 'Review who has visited your society.',
    });
  }

  if (inSociety && hasAny(FACILITY_PERMISSIONS)) {
    cards.push({
      key: 'facilities',
      to: '/facilities',
      title: 'Facilities',
      description: has('BOOKING_MANAGE')
        ? 'Book the clubhouse and other facilities, and manage your bookings.'
        : 'See the facilities in your society and their booking rules.',
    });
    cards.push({
      key: 'bookings',
      to: '/bookings',
      title: 'Bookings',
      description: has('BOOKING_APPROVE')
        ? 'Approve, reject, cancel, or record no-shows for facility bookings.'
        : 'Track the status of your facility bookings.',
    });
  }

  if (inSociety && has('CHARGE_RULE_CONFIGURE')) {
    cards.push({
      key: 'charge-rules',
      to: '/billing/charge-rules',
      title: 'Charge rules',
      description: 'Set what each flat is billed, with dated versions and a kept history.',
    });
  }
  if (inSociety && hasAny(['DUES_VIEW', 'INVOICE_GENERATE'])) {
    cards.push(
      {
        key: 'invoices',
        to: '/billing/invoices',
        title: 'Invoicing',
        description: has('INVOICE_GENERATE')
          ? 'Generate invoices for a billing month and review those raised.'
          : 'Review the invoices raised for your society.',
      },
      {
        key: 'collection',
        to: '/billing/collection',
        title: 'Collection status',
        description: 'See what each flat has been invoiced, has paid, and still owes.',
      },
    );
  }
  if (inSociety && hasAny(['PAYMENT_RECORD', 'DUES_VIEW'])) {
    cards.push({
      key: 'payments',
      to: '/billing/payments',
      title: 'Payments',
      description: has('PAYMENT_RECORD')
        ? 'Record payments received outside the app and review their receipts.'
        : 'Review the receipts for payments recorded in your society.',
    });
  }
  if (inSociety && has('DUES_VIEW')) {
    cards.push({
      key: 'credits',
      to: '/billing/credits',
      title: 'Account credit',
      description: has('PAYMENT_ADJUST')
        ? 'See each flat\u2019s credit balance and allocate it to open invoices.'
        : 'See each flat\u2019s unallocated account-credit balance.',
    });
  }
  if (inSociety && has('REPORT_GENERATE')) {
    cards.push({
      key: 'reports',
      to: '/reports',
      title: 'Reports',
      description: 'Financial collection and operational activity, with CSV download.',
    });
  }

  return (
    <section aria-labelledby="overview-heading" className="mx-auto max-w-5xl">
      <h1 id="overview-heading" className="text-2xl font-semibold text-[var(--color-text-primary)]">
        Overview
      </h1>
      <p className="mt-1 text-[var(--color-text-secondary)]">
        Welcome{firstName ? `, ${firstName}` : ''}.{' '}
        {session?.society ? `You are signed in to ${session.society.name}.` : 'You are signed in at platform scope.'}
      </p>
      {roles.length > 0 && (
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">Your roles: {roles.join(', ')}</p>
      )}

      {cards.length > 0 ? (
        <ul className="mt-6 grid gap-4 sm:grid-cols-2" aria-label="Your shortcuts">
          {cards.map((c) => (
            <li key={c.key}>
              <Link
                to={c.to}
                className="block h-full rounded-xl border border-[var(--color-border)] bg-[var(--color-surface)] p-5 shadow-xs transition-colors hover:border-[var(--color-accent)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
              >
                <span className="block text-base font-semibold text-[var(--color-text-primary)]">{c.title}</span>
                <span className="mt-1 block text-sm text-[var(--color-text-secondary)]">{c.description}</span>
              </Link>
            </li>
          ))}
        </ul>
      ) : (
        <p className="mt-6 rounded-lg border border-dashed border-[var(--color-border-strong)] bg-[var(--color-surface)] px-5 py-4 text-sm text-[var(--color-text-secondary)]">
          More of your society&apos;s services will appear here as they are switched on.
        </p>
      )}
    </section>
  );
}
