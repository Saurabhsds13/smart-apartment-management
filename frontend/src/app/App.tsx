import { Route, Routes, Link } from 'react-router-dom';
import { SkeletonText } from '@/components/ui';
import { AuthLayout } from '@/components/AuthLayout';
import { useAuth } from '@/hooks';
import { LoginPage } from '@/features/auth/LoginPage';
import { MfaEnrollmentPage } from '@/features/auth/MfaEnrollmentPage';
import { BuildingsPage } from '@/features/property/BuildingsPage';
import { BuildingFlatsPage } from '@/features/property/BuildingFlatsPage';
import { NotificationsPage } from '@/features/notifications/NotificationsPage';
import { OnboardingPage } from '@/features/onboarding/OnboardingPage';
import { OverviewPage } from '@/features/dashboard/OverviewPage';
import { ResidentsPage } from '@/features/residents/ResidentsPage';
import { FlatResidentsPage } from '@/features/residents/FlatResidentsPage';
import { AnnouncementsPage } from '@/features/announcements/AnnouncementsPage';
import { AnnouncementDetailPage } from '@/features/announcements/AnnouncementDetailPage';
import { MaintenancePage } from '@/features/maintenance/MaintenancePage';
import { MaintenanceDetailPage } from '@/features/maintenance/MaintenanceDetailPage';
import { ChargeRulesPage } from '@/features/billing/ChargeRulesPage';
import { ChargeRuleDetailPage } from '@/features/billing/ChargeRuleDetailPage';
import { InvoicingPage } from '@/features/billing/InvoicingPage';
import { InvoiceDetailPage } from '@/features/billing/InvoiceDetailPage';
import { CollectionStatusPage } from '@/features/billing/CollectionStatusPage';
import { PaymentsPage } from '@/features/payments/PaymentsPage';
import { ReceiptViewPage } from '@/features/payments/ReceiptViewPage';
import { CreditsPage } from '@/features/payments/CreditsPage';
import { VisitorLogPage } from '@/features/visitors/VisitorLogPage';
import { VisitorDetailPage } from '@/features/visitors/VisitorDetailPage';
import { FacilitiesPage } from '@/features/facilities/FacilitiesPage';
import { BookingsPage } from '@/features/facilities/BookingsPage';
import { ReportsPage } from '@/features/reports/ReportsPage';
import { PlatformPage } from '@/features/platform/PlatformPage';
import { MyHomePage } from '@/features/residents/MyHomePage';
import { PrivacyPage } from '@/features/privacy/PrivacyPage';
import { PrivacyRequestsPage } from '@/features/privacy/PrivacyRequestsPage';
import { GrievancesPage } from '@/features/grievances/GrievancesPage';
import { CompliancePage } from '@/features/compliance/CompliancePage';
import { AppShell } from './AppShell';

/**
 * Top-level routing. Signed-out visitors see the sign-in screen; a privileged
 * user who still has to enroll MFA sees only the enrollment screen (the server
 * enforces the same restriction); everyone else gets the role-aware shell.
 */
export function App(): JSX.Element {
  const { session, isLoading, isError } = useAuth();

  if (isLoading) {
    return (
      <AuthLayout>
        <SkeletonText lines={4} label="Loading Societix…" />
      </AuthLayout>
    );
  }
  if (!session) {
    // A failed session check (server unreachable) still lands on sign-in, with a notice.
    return <LoginPage serverUnavailable={isError} />;
  }
  if (session.mfaEnrollmentRequired) {
    return <MfaEnrollmentPage />;
  }

  return (
    <AppShell>
      <Routes>
        <Route path="/" element={<OverviewPage />} />
        <Route path="/buildings" element={<BuildingsPage />} />
        <Route path="/buildings/:buildingId" element={<BuildingFlatsPage />} />
        <Route path="/residents" element={<ResidentsPage />} />
        <Route path="/flats/:flatId/residents" element={<FlatResidentsPage />} />
        {session.society && <Route path="/onboarding" element={<OnboardingPage />} />}
        {session.society && <Route path="/notifications" element={<NotificationsPage />} />}
        {session.society && <Route path="/announcements" element={<AnnouncementsPage />} />}
        {session.society && <Route path="/announcements/:announcementId" element={<AnnouncementDetailPage />} />}
        {session.society && <Route path="/maintenance" element={<MaintenancePage />} />}
        {session.society && <Route path="/maintenance/:requestId" element={<MaintenanceDetailPage />} />}
        {session.society && <Route path="/billing/charge-rules" element={<ChargeRulesPage />} />}
        {session.society && <Route path="/billing/charge-rules/:ruleId" element={<ChargeRuleDetailPage />} />}
        {session.society && <Route path="/billing/invoices" element={<InvoicingPage />} />}
        {session.society && <Route path="/billing/invoices/:invoiceId" element={<InvoiceDetailPage />} />}
        {session.society && <Route path="/billing/collection" element={<CollectionStatusPage />} />}
        {session.society && <Route path="/billing/payments" element={<PaymentsPage />} />}
        {session.society && <Route path="/billing/payments/:receiptId" element={<ReceiptViewPage />} />}
        {session.society && <Route path="/billing/credits" element={<CreditsPage />} />}
        {session.society && <Route path="/visitors" element={<VisitorLogPage />} />}
        {session.society && <Route path="/visitors/:visitorId" element={<VisitorDetailPage />} />}
        {session.society && <Route path="/facilities" element={<FacilitiesPage />} />}
        {session.society && <Route path="/bookings" element={<BookingsPage />} />}
        {session.society && <Route path="/reports" element={<ReportsPage />} />}
        {session.society && <Route path="/my-household" element={<MyHomePage />} />}
        {session.society && <Route path="/privacy" element={<PrivacyPage />} />}
        {session.society && <Route path="/privacy/requests" element={<PrivacyRequestsPage />} />}
        {session.society && <Route path="/grievances" element={<GrievancesPage />} />}
        {(session.society || session.platformAdmin) && <Route path="/compliance" element={<CompliancePage />} />}
        {/* Platform administration is reachable at platform scope: platform admins have no society. */}
        {session.platformAdmin && <Route path="/platform" element={<PlatformPage />} />}
        <Route path="*" element={<NotFound />} />
      </Routes>
    </AppShell>
  );
}

function NotFound(): JSX.Element {
  return (
    <section aria-labelledby="nf-heading" className="mx-auto max-w-xl">
      <h1 id="nf-heading" className="text-2xl font-semibold text-[var(--color-text-primary)]">
        Page not found
      </h1>
      <p className="mt-2 text-[var(--color-text-secondary)]">
        That page does not exist or has moved.{' '}
        <Link to="/" className="font-medium text-[var(--color-accent)] underline">
          Go to the overview
        </Link>
        .
      </p>
    </section>
  );
}
