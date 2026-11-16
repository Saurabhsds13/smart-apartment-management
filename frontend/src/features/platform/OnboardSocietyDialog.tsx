import { useEffect, useState } from "react";
import { useForm } from "react-hook-form";
import { Alert, Button, Dialog, DialogContent, DialogFooter, FormField, Input } from "@/components/ui";
import { describeApiError, serverFieldErrors, zodResolver } from "@/lib";
import { type OnboardedSociety, useOnboardSociety } from "./api";
import { type OnboardFormValues, EMPTY_ONBOARD, onboardSchema, toOnboardInput } from "./schemas";

/**
 * Onboard a new society and its sole initial administrator (Req 13.1). On success the dialog hands
 * the created society back to the caller (so the id can be reused for drill-down / suspend) and
 * reports whether a new admin account was created. The admin never gets a password here: they set
 * one through the password-reset flow. Server field errors (400) map onto the fields; an admin
 * that cannot be associated (409) shows as an alert. Only shown to lifecycle managers (UX only;
 * Req 17.1).
 */
export function OnboardSocietyDialog({
  open,
  onOpenChange,
  onOnboarded,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onOnboarded?: ((society: OnboardedSociety) => void) | undefined;
}): JSX.Element {
  const onboard = useOnboardSociety();
  const [fieldErrorShown, setFieldErrorShown] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors },
  } = useForm<OnboardFormValues>({ resolver: zodResolver(onboardSchema), defaultValues: EMPTY_ONBOARD });

  useEffect(() => {
    if (open) {
      reset(EMPTY_ONBOARD);
      onboard.reset();
      setFieldErrorShown(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const onSubmit = handleSubmit(async (values) => {
    setFieldErrorShown(false);
    try {
      const created = await onboard.mutateAsync(toOnboardInput(values));
      onOpenChange(false);
      onOnboarded?.(created);
    } catch (error) {
      const fields = serverFieldErrors(error);
      let shown = false;
      if (fields.name) {
        setError("name", { message: fields.name });
        shown = true;
      }
      // The server names the admin block "admin.email" / "admin.fullName".
      const emailMessage = fields["admin.email"] ?? fields.email;
      if (emailMessage) {
        setError("adminEmail", { message: emailMessage });
        shown = true;
      }
      const nameMessage = fields["admin.fullName"] ?? fields.fullName;
      if (nameMessage) {
        setError("adminFullName", { message: nameMessage });
        shown = true;
      }
      setFieldErrorShown(shown);
    }
  });

  // A 409 (admin cannot be associated) carries no field, so surface it as an alert.
  const otherError = onboard.isError && !fieldErrorShown;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Onboard a society"
        description="Creates the society, its tenant boundary, and its first Society Admin. The admin sets their password through the reset flow."
      >
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
          {otherError && <Alert tone="danger">{describeApiError(onboard.error)}</Alert>}

          <FormField label="Society name" error={errors.name?.message} required>
            <Input autoFocus autoComplete="off" {...register("name")} />
          </FormField>

          <fieldset className="grid gap-4 rounded-md border border-[var(--color-border)] p-4">
            <legend className="px-1 text-sm font-medium text-[var(--color-text-primary)]">Initial administrator</legend>
            <FormField label="Full name" error={errors.adminFullName?.message} required>
              <Input autoComplete="off" {...register("adminFullName")} />
            </FormField>
            <FormField
              label="Email"
              description="The admin receives a password-reset link to activate their account."
              error={errors.adminEmail?.message}
              required
            >
              <Input type="email" autoComplete="off" {...register("adminEmail")} />
            </FormField>
          </fieldset>

          <DialogFooter>
            <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={onboard.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={onboard.isPending}>
              Onboard society
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
