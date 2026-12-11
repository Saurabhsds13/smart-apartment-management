# Roles and permissions

Summary of `PermissionMatrix.java`, the single source of truth. Scope: **P** platform, **S** own
society, **F** own flat, **A** assigned or granted subset. A dash means not permitted.

| Capability | Platform admin | Society admin | Facility mgr | Accountant | Security | Maint. staff | Owner | Tenant | Family | Auditor | Vendor |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Onboard/suspend society, platform metrics | P | - | - | - | - | - | - | - | - | - | - |
| Society config, resident management, assign roles | - | S | - | - | - | - | - | - | - | - | - |
| Buildings and flats | - | S | S | - | - | - | - | - | - | - | - |
| Family members | - | - | - | - | - | - | F | F | - | - | - |
| Publish announcements | - | S | S | - | - | - | - | - | - | - | - |
| View announcements | - | S | S | S | S | - | F | F | F | A | - |
| Raise maintenance request | - | S | S | - | - | - | F | F | F | - | - |
| Assign / update maintenance | - | S | S | - | - | A | - | - | - | - | - |
| Charge rules, generate invoices | - | S | - | S | - | - | - | - | - | - | - |
| Record payments, adjustments, refunds | - | S | - | S | - | - | - | - | - | - | - |
| View dues and invoices | - | S | - | S | - | - | F | F | - | A | - |
| Record visitor entry/exit | - | S | S | - | S | - | - | - | - | - | - |
| Approve/deny a visit | - | - | - | - | - | - | F | F | - | - | - |
| View visitor log | - | S | S | - | S | - | - | - | - | A | - |
| Configure facilities | - | S | S | - | - | - | - | - | - | - | - |
| Create/cancel booking | - | S | S | - | - | - | F | F | - | - | - |
| Approve/reject booking | - | S | S | - | - | - | - | - | - | - | - |
| View bookings | - | S | S | - | - | - | F | F | F | A | - |
| Generate reports | P (audited) | S | S | S | - | - | - | - | - | A | - |
| View audit trail | P (audited) | S | - | S | - | - | - | - | - | A | - |
| Manage own MFA | P | S | - | - | - | - | F | F | - | - | - |
| Privacy requests | P (audited) | S | - | - | - | - | - | - | - | - | - |
| Vendor task view | - | S | S | - | - | - | - | - | - | - | A |

Notes:

- The Auditor role is read-only. Platform-scope access to reports, audit and privacy data is audited.
- Hiding a menu item is a convenience. The server enforces permissions on every request.
- Data for one society is never visible to another society.
