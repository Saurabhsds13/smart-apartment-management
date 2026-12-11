# Societix administrator guide

For society administrators, accountants, facility managers, security guards and maintenance staff,
and for platform administrators. Residents should read [resident-guide.md](resident-guide.md).

What you see depends on your role. The menu only lists screens your role may use, and the server
re-checks every action. If a screen or button is missing, your role does not include it. See
[roles-and-permissions.md](roles-and-permissions.md).

## Signing in

1. Open the Societix address and enter your email and password on **Sign in**.
2. If two-step verification is on for your account, enter the 6-digit code from your authenticator
   app on the next step. A recovery code works if you lost the device.
3. **First sign-in for privileged roles:** if your role must use two-step verification and you have
   not set it up, you only see **Set up two-step verification**. Scan the secret into an authenticator
   app, confirm with a code, and **save the recovery codes**. They are shown once.
4. Password reset and email verification are done through links sent to your email.

If the server cannot be reached, the sign-in page says so. Try again shortly.

## Menu overview

| Menu item | Route | Who sees it |
|---|---|---|
| Overview | `/` | Everyone signed in |
| Buildings & flats | `/buildings` | Society admin, facility manager |
| Residents | `/residents` | Society admin |
| Notifications | `/notifications` | Every society member |
| Announcements | `/announcements` | Anyone who can view announcements |
| Maintenance | `/maintenance` | Residents, admins, facility managers, maintenance staff |
| Charge rules | `/billing/charge-rules` | Society admin, accountant |
| Invoicing | `/billing/invoices` | Admin, accountant, residents with dues access |
| Collection status | `/billing/collection` | Admin, accountant, auditor |
| Payments | `/billing/payments` | Admin, accountant, residents with dues access |
| Account credit | `/billing/credits` | Same as dues access |
| Visitors | `/visitors` | Admin, facility manager, security guard, auditor |
| Facilities | `/facilities` | Admin, facility manager, residents |
| Bookings | `/bookings` | Admin, facility manager, residents |
| Reports | `/reports` | Admin, facility manager, accountant, auditor |
| Platform | `/platform` | Platform administrators only |

Platform administrators have no society, so they only see Overview and Platform.

## Property structure (Buildings & flats)

- **Add building** creates a building (with an optional wing). Open a building to see its flats.
- **Add flat** inside a building creates a unit.
- Flats are the unit that residents, dues and visitors attach to, so set them up first.

## Residents

- **Residents** is the society directory. Search by name.
- Open a flat's residents page (`/flats/<flat>/residents`) to add a resident with a relation
  (owner, tenant, family member) and to **end** an occupancy.
- Ending an occupancy keeps the record as history. It is never deleted.

## Announcements

- **Publish announcement** takes a title, a body and a target: the whole **Society**, one
  **Building**, or one **Flat**.
- Residents only see announcements aimed at their own building or flat. Publishing notifies them.
- Published announcements cannot be edited. Publish a new one to correct a mistake.

## Maintenance

Statuses move **Open → Assigned → In progress → Resolved**.

- Admins and facility managers **assign** a request to staff and can update its status.
- Maintenance staff only see requests assigned to them and update the status as work proceeds.
- Residents raise requests against their flat or a common area.

## Billing

Work through these in order each month.

### 1. Charge rules

Open **Charge rules** and **Create charge rule**. A rule has versions. Each version has a
computation type:

- Equal per unit
- Area based
- Fixed per unit
- Recurring
- One time

A version can include a discount (percentage or fixed INR amount). **Add version** is how you change
terms. Existing versions are never edited, so past invoices stay reproducible. **Deactivate** stops
a rule from applying to future runs.

### 2. Run invoicing

On **Invoicing**, use **Run invoicing**, pick the billing month and run it.

- One run per billing month. A run cannot be undone or repeated for the same month.
- If no flat has an applicable rule, the run reports that nothing applied.
- Invoices are read-only once issued. Open one to see its lines (charge, discount, adjustment).
- Statuses: **Issued**, **Partially paid**, **Paid**, **Void**.

### 3. Collection status

**Collection status** shows, per period or for all periods, how much is billed, collected and
outstanding for the society.

### 4. Payments

Societix records payments you receive. It does **not** collect money online. Do not tell residents
they can pay inside the app.

- **Record payment**: choose the flat, amount and method (cash, cheque, bank transfer, UPI, other).
  UPI is recorded by hand and is not verified against any bank or gateway.
- A receipt is created. Open it from the list to view or print it.
- Money is applied to the oldest outstanding invoices. Any overpayment becomes **account credit**.
- Adjustments and refunds need a reason. An adjustment cannot push an invoice or credit below zero.
  A refund cannot exceed the available credit.

### 5. Account credit

**Account credit** shows each flat's unallocated credit. **Allocate** applies it to outstanding
invoices. It fails if there is no credit or nothing outstanding.

Every money movement appears in the flat's payment ledger (payment, credit created, receipt or credit
allocation, adjustment, refund).

## Visitors

- Guards and admins use **Record entry** (visitor name, contact, flat to visit) and later mark the
  **exit**.
- The visited flat's resident gets a notification and approves or denies the visit once.
- The log can be filtered by **Inside** or **Exited**.

## Facilities and bookings

- **Facilities**: **Add facility** (name, capacity, bookable window). Edit a facility or mark it
  inactive to stop new bookings.
- **Bookings**: statuses are Pending, Confirmed, Rejected, Cancelled and No-show.
- Admins and facility managers **approve** or **reject** pending bookings and can mark a **no-show**.
- Two bookings can never hold the same facility at overlapping times. A clash is refused.
- Anyone can check which time windows are taken on a date. It does not reveal who booked.

## Reports

**Reports** has a financial report (by billing period) and an operational report (by date range).
Both can be downloaded as CSV. Reports only cover your society.

## Notifications

The bell page lists your notifications. You can mark one or all as read and filter unread only.

## Platform administration

For platform administrators only, at `/platform`:

- **Onboard society** creates a society and its first administrator.
- **Suspend** blocks sign-in for the society and its users but keeps all data. **Reactivate**
  restores it. Both require a reason.
- Aggregate platform metrics are shown on the same screen.
- Opening a society's detail is an audited action and is recorded.

## Good practice

- Give each person the least role they need.
- Keep recovery codes for two-step verification somewhere safe.
- Run invoicing only after checking charge rules and flat details.
- Operational procedures (backup, release) are in [deployment.md](deployment.md),
  [backup-restore.md](backup-restore.md) and [release-rollback.md](release-rollback.md).
