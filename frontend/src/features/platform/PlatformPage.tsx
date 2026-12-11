import { useEffect, useState } from "react";
import { PageHeader } from "@/components/PageHeader";
import { useAuth } from "@/hooks";
import { TerminationSection } from "./TerminationSection";
import { Alert, Button, ErrorState, FormField, Input, SkeletonText, useToast } from "@/components/ui";
import { usePlatformAccess } from "./access";
import {
  type OnboardedSociety,
  type PlatformMetrics,
  type SocietySnapshot,
  usePlatformMetrics,
  useSocietyDrillDown,
  useSocietyLifecycle,
} from "./api";
import { societyIdSchema } from "./schemas";
import { OnboardSocietyDialog } from "./OnboardSocietyDialog";
import { SocietyActionDialog, type SocietyAction } from "./SocietyActionDialog";

/**
 * Platform-admin console (task 32.5; Req 13.1, 13.3, 13.6, 13.7). Aggregate metrics cards, society
 * onboarding, and lifecycle (suspend/reactivate) plus an audited drill-down addressed by society
 * id. There is no "list societies" endpoint - the platform area works by id: onboarding returns the
 * new id, and the admin pastes/selects an id to act on it. The whole area is gated on
 * session.platformAdmin (platform admins have no society), and the server authorizes every call
 * (Req 17.1).
 */
export function PlatformPage(): JSX.Element {
  const { isPlatformAdmin, canManageLifecycle, canViewMetrics } = usePlatformAccess();
  const { hasPermission } = useAuth();

  useEffect(() => {
    document.title = "Platform \u00B7 Societix";
  }, []);

  if (!isPlatformAdmin) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState
          title="No access to platform administration"
          description="This area is for platform administrators only."
        />
      </section>
    );
  }

  return (
    <section aria-labelledby="platform-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="platform-heading"
        title="Platform administration"
        description="Onboard societies, manage their lifecycle, and review aggregate platform metrics."
      />
      <div className="flex flex-col gap-10">
        {canViewMetrics && <MetricsSection />}
        {canManageLifecycle && <LifecycleSection />}
        {canManageLifecycle && hasPermission("PRIVACY_REQUEST_HANDLE") && <TerminationSection />}
      </div>
    </section>
  );
}

function MetricsSection(): JSX.Element {
  const query = usePlatformMetrics();
  return (
    <section aria-labelledby="metrics-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="metrics-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
          Platform metrics
        </h2>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Aggregate counts across all societies. No single society's data is shown here.
        </p>
      </div>

      {query.isLoading ? (
        <SkeletonText lines={3} label={"Loading platform metrics\u2026"} />
      ) : query.isError ? (
        <ErrorState description="We could not load platform metrics." onRetry={() => void query.refetch()} />
      ) : query.data ? (
        <MetricsCards metrics={query.data} />
      ) : null}
    </section>
  );
}

function MetricsCards({ metrics }: { metrics: PlatformMetrics }): JSX.Element {
  return (
    <dl aria-label="Society counts" className="grid gap-3 sm:grid-cols-3">
      <MetricCard term="Total societies" value={metrics.totalSocieties} />
      <MetricCard term="Active" value={metrics.activeSocieties} />
      <MetricCard term="Suspended" value={metrics.suspendedSocieties} />
    </dl>
  );
}

function MetricCard({ term, value }: { term: string; value: number }): JSX.Element {
  return (
    <div className="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4">
      <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">{term}</dt>
      <dd className="mt-1 text-2xl font-semibold tabular-nums text-[var(--color-text-primary)]">{value}</dd>
    </div>
  );
}

function LifecycleSection(): JSX.Element {
  const { toast } = useToast();
  const [onboardOpen, setOnboardOpen] = useState(false);
  const [lastOnboarded, setLastOnboarded] = useState<OnboardedSociety | null>(null);

  // The id the admin acts on (prefilled from the last onboarding result).
  const [societyId, setSocietyId] = useState("");
  const [idError, setIdError] = useState<string | undefined>(undefined);

  const [action, setAction] = useState<SocietyAction | null>(null);
  const [snapshot, setSnapshot] = useState<SocietySnapshot | null>(null);

  const lifecycle = useSocietyLifecycle();
  const drillDown = useSocietyDrillDown();

  const openAction = (next: SocietyAction): void => {
    const result = societyIdSchema.safeParse(societyId);
    if (!result.success) {
      setIdError(result.error.issues[0]?.message ?? "Enter a society id.");
      return;
    }
    setIdError(undefined);
    lifecycle.reset();
    drillDown.reset();
    setSnapshot(null);
    setAction(next);
  };

  const id = societyId.trim();
  const activeError = action === "view" ? drillDown.error : lifecycle.error;
  const activePending = action === "view" ? drillDown.isPending : lifecycle.isPending;

  const onConfirm = (reason: string): void => {
    if (action === "view") {
      drillDown.mutate(
        { id, reason },
        {
          onSuccess: (data) => {
            setSnapshot(data);
            setAction(null);
          },
        },
      );
      return;
    }
    if (action === "suspend" || action === "reactivate") {
      const verb = action === "suspend" ? "suspended" : "reactivated";
      lifecycle.mutate(
        { id, action, reason },
        {
          onSuccess: () => {
            toast({ tone: "success", description: `Society ${verb}.` });
            setAction(null);
          },
        },
      );
    }
  };

  return (
    <section aria-labelledby="lifecycle-heading" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 id="lifecycle-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
            Societies
          </h2>
          <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
            Onboard a society, or act on one by its id.
          </p>
        </div>
        <Button onClick={() => setOnboardOpen(true)}>Onboard society</Button>
      </div>

      {lastOnboarded && (
        <Alert tone="success" title="Society onboarded">
          <p>
            {lastOnboarded.name} was created with id{" "}
            <span className="font-mono">{lastOnboarded.societyId}</span>.
          </p>
          <p>
            {lastOnboarded.admin.newAccount
              ? `A new admin account was created for ${lastOnboarded.admin.email}.`
              : `The existing account ${lastOnboarded.admin.email} was made the admin.`}{" "}
            They set their password through the password-reset flow.
          </p>
        </Alert>
      )}

      <div className="flex flex-wrap items-end gap-3">
        <FormField label="Society id" description="Paste an id to act on it." error={idError} className="max-w-md flex-1">
          <Input
            value={societyId}
            onChange={(e) => setSocietyId(e.target.value)}
            placeholder="00000000-0000-0000-0000-000000000000"
          />
        </FormField>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={() => openAction("view")}>
            View society
          </Button>
          <Button variant="secondary" onClick={() => openAction("suspend")}>
            Suspend
          </Button>
          <Button variant="secondary" onClick={() => openAction("reactivate")}>
            Reactivate
          </Button>
        </div>
      </div>

      {snapshot && (
        <dl
          aria-label="Society details"
          className="grid gap-3 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-3"
        >
          <Detail term="Society id" value={snapshot.societyId} mono />
          <Detail term="Name" value={snapshot.name} />
          <Detail term="Status" value={snapshot.active ? "Active" : "Suspended"} />
        </dl>
      )}

      <OnboardSocietyDialog
        open={onboardOpen}
        onOpenChange={setOnboardOpen}
        onOnboarded={(society) => {
          setLastOnboarded(society);
          setSocietyId(society.societyId);
          setSnapshot(null);
          toast({ tone: "success", description: `Society "${society.name}" onboarded.` });
        }}
      />

      {action && (
        <SocietyActionDialog
          open={action !== null}
          onOpenChange={(next) => {
            if (!next) setAction(null);
          }}
          action={action}
          societyId={id}
          isPending={activePending}
          error={activeError}
          onConfirm={onConfirm}
        />
      )}
    </section>
  );
}

function Detail({ term, value, mono = false }: { term: string; value: string; mono?: boolean }): JSX.Element {
  return (
    <div>
      <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">{term}</dt>
      <dd className={`mt-1 text-base font-semibold text-[var(--color-text-primary)]${mono ? " font-mono text-sm" : ""}`}>
        {value}
      </dd>
    </div>
  );
}
