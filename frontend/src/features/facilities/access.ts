import { usePermissions } from '@/hooks';
import type { Permission } from '@/lib';
import type { Booking } from './api';

/** Permissions that open the facilities / bookings screens (any one of them). */
export const FACILITY_PERMISSIONS: ReadonlyArray<Permission> = [
  'FACILITY_CONFIGURE',
  'BOOKING_MANAGE',
  'BOOKING_VIEW',
];

export interface FacilityAccess {
  /** Sees the facilities and bookings screens at all. */
  canView: boolean;
  /** Add / edit / activate / deactivate facilities. */
  canConfigure: boolean;
  /** Request or cancel a booking. */
  canManageBookings: boolean;
  /** Approve, reject, or mark a booking as a no-show (Society_Admin / Facility_Manager). */
  canApprove: boolean;
  /** May cancel this booking: a holding status whose start is still in the future. */
  canCancel: (b: Pick<Booking, 'status' | 'startAt'>, now?: Date) => boolean;
  /** May mark this booking a no-show: confirmed and the end has passed. */
  canMarkNoShow: (b: Pick<Booking, 'status' | 'endAt'>, now?: Date) => boolean;
}

/**
 * UX affordances only (Req 17.1): the server authorizes every facility/booking call and
 * answers 403/404/409 when the client's guess is wrong.
 */
export function useFacilityAccess(): FacilityAccess {
  const { has, hasAny } = usePermissions();
  const canManageBookings = has('BOOKING_MANAGE');
  const canApprove = has('BOOKING_APPROVE');
  return {
    canView: hasAny(FACILITY_PERMISSIONS),
    canConfigure: has('FACILITY_CONFIGURE'),
    canManageBookings,
    canApprove,
    // A booking may be cancelled while it still holds the window and before it starts (Req 12.9).
    canCancel: (b, now = new Date()) =>
      canManageBookings &&
      (b.status === 'PENDING' || b.status === 'CONFIRMED') &&
      new Date(b.startAt).getTime() > now.getTime(),
    // A no-show is only meaningful once a confirmed booking's end has passed (Req 12.11).
    canMarkNoShow: (b, now = new Date()) =>
      canApprove && b.status === 'CONFIRMED' && new Date(b.endAt).getTime() <= now.getTime(),
  };
}
