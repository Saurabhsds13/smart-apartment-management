import { z } from "zod";
import type { OnboardInput } from "./api";

export const SOCIETY_NAME_MAX = 100;
export const FULL_NAME_MAX = 200;
export const EMAIL_MAX = 320;
export const REASON_MAX = 500;

/**
 * Onboarding form. Mirrors the server bounds (society name <= 100, admin full name <= 200, a valid
 * email <= 320) so the obvious empties are caught before a round trip; the server stays
 * authoritative and its field errors are mapped back onto the form.
 */
export const onboardFields = z.object({
  name: z.string().trim().min(1, "Enter a society name.").max(SOCIETY_NAME_MAX, "Use 100 characters or fewer."),
  adminFullName: z
    .string()
    .trim()
    .min(1, "Enter the administrator's full name.")
    .max(FULL_NAME_MAX, "Use 200 characters or fewer."),
  adminEmail: z
    .string()
    .trim()
    .min(1, "Enter the administrator's email.")
    .max(EMAIL_MAX, "Use 320 characters or fewer.")
    .email("Enter a valid email address."),
});

export type OnboardFormValues = z.infer<typeof onboardFields>;

export const onboardSchema = onboardFields;

export const EMPTY_ONBOARD: OnboardFormValues = {
  name: "",
  adminFullName: "",
  adminEmail: "",
};

/** Maps validated onboarding form values to the POST body. */
export function toOnboardInput(v: OnboardFormValues): OnboardInput {
  return {
    name: v.name.trim(),
    admin: { email: v.adminEmail.trim(), fullName: v.adminFullName.trim() },
  };
}

/**
 * A lifecycle/drill-down reason. Required and non-blank, mirroring the server (which audits the
 * action and rejects a blank reason with 400). Bounded to the server max.
 */
export const reasonSchema = z
  .string()
  .trim()
  .min(1, "Enter a reason. It is recorded in the audit log.")
  .max(REASON_MAX, "Use 500 characters or fewer.");

/** A society id the admin pastes/selects to act on. There is no list endpoint, so it is entered. */
export const societyIdSchema = z.string().trim().min(1, "Enter a society id.");
