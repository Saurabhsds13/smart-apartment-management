import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders, stubFetch, type RecordedRequest } from "@/features/property/test-utils";
import { PlatformPage } from "./PlatformPage";

const LIFECYCLE = "SOCIETY_LIFECYCLE_MANAGE";
const METRICS = "PLATFORM_METRICS_VIEW";
const ALL = [LIFECYCLE, METRICS];

const metrics = { totalSocieties: 12, activeSocieties: 10, suspendedSocieties: 2 };

const onboarded = {
  societyId: "soc-123",
  name: "Maple Residency",
  admin: { userId: "usr-1", email: "admin@maple.test", newAccount: true },
};

/** A stub covering the platform endpoints; callers override specific ones. */
function stub(overrides?: (req: RecordedRequest) => { status: number; body?: unknown } | undefined) {
  return stubFetch((req) => {
    const o = overrides?.(req);
    if (o) return o;
    if (req.url.startsWith("/api/v1/platform/metrics")) return { status: 200, body: metrics };
    return { status: 404 };
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("PlatformPage", () => {
  it("hides the whole area from non-platform-admins and makes no request (Req 13.1)", async () => {
    const calls = stub();
    // Society admin with the permission names but platformAdmin=false.
    renderWithProviders(<PlatformPage />, { permissions: ALL, society: { id: "s1", name: "A" } });

    expect(screen.getByText("No access to platform administration")).toBeInTheDocument();
    expect(screen.queryByText("Platform metrics")).not.toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });

  it("renders aggregate metrics cards from GET /platform/metrics (Req 13.6)", async () => {
    stub();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });

    // dl has no implicit role; assert via the labelled region content instead.
    const region = await screen.findByLabelText("Society counts");
    expect(within(region).getByText("Total societies")).toBeInTheDocument();
    expect(within(region).getByText("12")).toBeInTheDocument();
    expect(within(region).getByText("Active")).toBeInTheDocument();
    expect(within(region).getByText("10")).toBeInTheDocument();
    expect(within(region).getByText("Suspended")).toBeInTheDocument();
    expect(within(region).getByText("2")).toBeInTheDocument();
  });

  it("onboards a society: posts the body and shows the new id + new-account note (Req 13.1)", async () => {
    const calls = stub((req) =>
      req.url === "/api/v1/platform/societies" && req.method === "POST" ? { status: 201, body: onboarded } : undefined,
    );
    const user = userEvent.setup();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });

    await user.click(screen.getByRole("button", { name: "Onboard society" }));
    const dialog = await screen.findByRole("dialog", { name: "Onboard a society" });
    await user.type(within(dialog).getByLabelText(/Society name/i), "Maple Residency");
    await user.type(within(dialog).getByLabelText(/Full name/i), "Asha Rao");
    await user.type(within(dialog).getByLabelText(/Email/i), "admin@maple.test");
    await user.click(within(dialog).getByRole("button", { name: "Onboard society" }));

    await waitFor(() => expect(screen.queryByRole("dialog", { name: "Onboard a society" })).not.toBeInTheDocument());

    const post = calls.find((c) => c.method === "POST" && c.url === "/api/v1/platform/societies");
    expect(post?.body).toEqual({
      name: "Maple Residency",
      admin: { email: "admin@maple.test", fullName: "Asha Rao" },
    });
    expect(await screen.findByText("Society onboarded")).toBeInTheDocument();
    expect(screen.getByText("soc-123")).toBeInTheDocument();
    expect(screen.getByText(/A new admin account was created for admin@maple.test/)).toBeInTheDocument();
    expect(screen.getByText(/password-reset flow/i)).toBeInTheDocument();
  });

  it("maps a 409 (admin cannot be associated) to an alert in the onboarding dialog", async () => {
    stub((req) =>
      req.url === "/api/v1/platform/societies" && req.method === "POST"
        ? { status: 409, body: { status: 409, title: "Conflict", detail: "That admin cannot be associated." } }
        : undefined,
    );
    const user = userEvent.setup();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });

    await user.click(screen.getByRole("button", { name: "Onboard society" }));
    const dialog = await screen.findByRole("dialog", { name: "Onboard a society" });
    await user.type(within(dialog).getByLabelText(/Society name/i), "Maple Residency");
    await user.type(within(dialog).getByLabelText(/Full name/i), "Asha Rao");
    await user.type(within(dialog).getByLabelText(/Email/i), "taken@maple.test");
    await user.click(within(dialog).getByRole("button", { name: "Onboard society" }));

    expect(await within(dialog).findByText("That admin cannot be associated.")).toBeInTheDocument();
    // Dialog stays open on error.
    expect(screen.getByRole("dialog", { name: "Onboard a society" })).toBeInTheDocument();
  });

  it("requires an id before opening a lifecycle action", async () => {
    stub();
    const user = userEvent.setup();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });
    await screen.findByLabelText("Society counts");

    await user.click(screen.getByRole("button", { name: "Suspend" }));
    expect(await screen.findByText("Enter a society id.")).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("suspends a society: requires a reason, warns data is preserved, and sends it (Req 13.3)", async () => {
    const calls = stub((req) =>
      req.url.endsWith("/suspend") && req.method === "POST" ? { status: 204 } : undefined,
    );
    const user = userEvent.setup();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });
    await screen.findByLabelText("Society counts");

    await user.type(screen.getByLabelText(/Society id/i), "soc-123");
    await user.click(screen.getByRole("button", { name: "Suspend" }));

    const dialog = await screen.findByRole("dialog", { name: "Suspend society" });
    expect(within(dialog).getByText(/will not be able to sign in/i)).toBeInTheDocument();
    expect(within(dialog).getByText(/No data is deleted/i)).toBeInTheDocument();

    // Blank reason is blocked; no request yet.
    await user.click(within(dialog).getByRole("button", { name: "Suspend society" }));
    expect(await within(dialog).findByText(/Enter a reason/i)).toBeInTheDocument();
    expect(calls.some((c) => c.method === "POST")).toBe(false);

    await user.type(within(dialog).getByLabelText(/Reason/i), "Non-payment of fees");
    await user.click(within(dialog).getByRole("button", { name: "Suspend society" }));

    await waitFor(() => expect(calls.some((c) => c.url.endsWith("/suspend"))).toBe(true));
    const post = calls.find((c) => c.url.endsWith("/suspend"))!;
    expect(post.url).toBe("/api/v1/platform/societies/soc-123/suspend");
    expect(post.body).toEqual({ reason: "Non-payment of fees" });
    expect(await screen.findByText("Society suspended.")).toBeInTheDocument();
  });

  it("reactivates a society: requires a reason and sends it (Req 13.4)", async () => {
    const calls = stub((req) =>
      req.url.endsWith("/reactivate") && req.method === "POST" ? { status: 204 } : undefined,
    );
    const user = userEvent.setup();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });
    await screen.findByLabelText("Society counts");

    await user.type(screen.getByLabelText(/Society id/i), "soc-9");
    await user.click(screen.getByRole("button", { name: "Reactivate" }));
    const dialog = await screen.findByRole("dialog", { name: "Reactivate society" });

    await user.type(within(dialog).getByLabelText(/Reason/i), "Dispute resolved");
    await user.click(within(dialog).getByRole("button", { name: "Reactivate society" }));

    await waitFor(() => expect(calls.some((c) => c.url.endsWith("/reactivate"))).toBe(true));
    const post = calls.find((c) => c.url.endsWith("/reactivate"))!;
    expect(post.url).toBe("/api/v1/platform/societies/soc-9/reactivate");
    expect(post.body).toEqual({ reason: "Dispute resolved" });
    expect(await screen.findByText("Society reactivated.")).toBeInTheDocument();
  });

  it("drill-down requires a reason, tells the user access is recorded, and shows the snapshot (Req 13.6)", async () => {
    const snapshot = { societyId: "soc-7", name: "Birch Court", active: true };
    const calls = stub((req) =>
      req.url.startsWith("/api/v1/platform/societies/soc-7") && req.method === "GET"
        ? { status: 200, body: snapshot }
        : undefined,
    );
    const user = userEvent.setup();
    renderWithProviders(<PlatformPage />, { permissions: ALL, platformAdmin: true });
    await screen.findByLabelText("Society counts");

    await user.type(screen.getByLabelText(/Society id/i), "soc-7");
    await user.click(screen.getByRole("button", { name: "View society" }));
    const dialog = await screen.findByRole("dialog", { name: "View society" });
    expect(within(dialog).getByText(/This access is recorded/i)).toBeInTheDocument();

    await user.type(within(dialog).getByLabelText(/Reason/i), "Support investigation");
    await user.click(within(dialog).getByRole("button", { name: "View society" }));

    await waitFor(() => expect(screen.queryByRole("dialog", { name: "View society" })).not.toBeInTheDocument());

    const get = calls.find((c) => c.method === "GET" && c.url.includes("/platform/societies/soc-7"))!;
    expect(get.url).toContain("reason=Support+investigation");

    const details = await screen.findByLabelText("Society details");
    expect(within(details).getByText("Birch Court")).toBeInTheDocument();
    expect(within(details).getByText("Active")).toBeInTheDocument();
  });
});
