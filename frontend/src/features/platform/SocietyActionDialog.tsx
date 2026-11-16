import { useEffect, useState } from "react";
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Textarea } from "@/components/ui";
import { describeApiError } from "@/lib";
import { reasonSchema } from "./schemas";

export type SocietyAction = "suspend" | "reactivate" | "view";

const COPY: Readonly<
  Record<
    SocietyAction,
    { title: string; description: string; confirmLabel: string; tone: "danger" | "primary"; warning?: string }
  >
> = {
  suspend: {
    title: "Suspend society",
    description: "Suspending blocks sign-in for this society's users. All of its data is preserved and can be restored by reactivating.",
    confirmLabel: "Suspend society",
    tone: "danger",
    warning: "Users of this society will not be able to sign in until it is reactivated. No data is deleted.",
  },
  reactivate: {
    title: "Reactivate society",
    description: "Reactivating restores sign-in access for this society's users.",
    confirmLabel: "Reactivate society",
    tone: "primary",
  },
  view: {
    title: "View society",
    description: "Open an audited drill-down into this society.",
    confirmLabel: "View society",
    tone: "primary",
    warning: "This access is recorded. An audit entry naming you, this society, and your reason is written before any data is shown.",
  },
};

/**
 * Collects a required, non-blank reason for a platform lifecycle action or an audited drill-down,
 * then runs it. For suspend/view the dialog shows an explicit warning: suspension blocks sign-in
 * but keeps data (Req 13.3), and a drill-down is recorded before data is returned (Req 13.6, 13.7).
 * The reason field is required and validated client-side; the server re-checks it.
 */
export function SocietyActionDialog({
  open,
  onOpenChange,
  action,
  societyId,
  isPending,
  error,
  onConfirm,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  action: SocietyAction;
  societyId: string;
  isPending: boolean;
  error: unknown;
  onConfirm: (reason: string) => void;
}): JSX.Element {
  const copy = COPY[action];
  const [reason, setReason] = useState("");
  const [reasonError, setReasonError] = useState<string | undefined>(undefined);

  useEffect(() => {
    if (open) {
      setReason("");
      setReasonError(undefined);
    }
  }, [open, action, societyId]);

  const submit = (): void => {
    const result = reasonSchema.safeParse(reason);
    if (!result.success) {
      setReasonError(result.error.issues[0]?.message ?? "Enter a reason.");
      return;
    }
    setReasonError(undefined);
    onConfirm(result.data);
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent title={copy.title} description={copy.description}>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(e) => {
            e.preventDefault();
            submit();
          }}
        >
          {copy.warning && <Alert tone={action === "suspend" ? "warning" : "info"}>{copy.warning}</Alert>}
          {error ? <Alert tone="danger">{describeApiError(error)}</Alert> : null}

          <p className="text-sm text-[var(--color-text-secondary)]">
            Society id: <span className="font-mono text-[var(--color-text-primary)]">{societyId}</span>
          </p>

          <FormField
            label="Reason"
            description="Recorded in the audit log with your name and the time."
            error={reasonError}
            required
          >
            <Textarea
              autoFocus
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder="Why are you taking this action?"
            />
          </FormField>

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={isPending}>
              Cancel
            </Button>
            <Button type="submit" variant={copy.tone} isLoading={isPending}>
              {copy.confirmLabel}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
