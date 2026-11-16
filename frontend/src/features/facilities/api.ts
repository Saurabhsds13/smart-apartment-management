import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';

/** Mirrors the backend ApprovalPolicy enum (Req 12.1-12.3, RD7). Serialized by name. */
export type ApprovalPolicy = 'AUTO' | 'STAFF_APPROVAL';

/** Approval policy shown as text everywhere, so meaning never relies on colour alone (Req 19.1). */
export const APPROVAL_POLICY_LABELS: Readonly<Record<ApprovalPolicy, string>> = {
  AUTO: 'Auto-confirm',
  STAFF_APPROVAL: 'Needs staff approval',
};

/** Mirrors the backend BookingStatus enum (Req 12.2-12.5, 12.9-12.11). Serialized by name. */
export type BookingStatus = 'PENDING' | 'CONFIRMED' | 'REJECTED' | 'CANCELLED' | 'NO_SHOW';

/** Status names shown as text everywhere, so state never relies on colour alone (Req 19.1). */
export const BOOKING_STATUS_LABELS: Readonly<Record<BookingStatus, string>> = {
  PENDING: 'Pending',
  CONFIRMED: 'Confirmed',
  REJECTED: 'Rejected',
  CANCELLED: 'Cancelled',
  NO_SHOW: 'No-show',
};

/** Mirrors the backend BookableWindow JSON. Times are "HH:mm" IST; "24:00"/"00:00" close = midnight. */
export interface BookableWindow {
  openTime: string;
  closeTime: string;
  maxAdvanceDays: number;
  minDurationMinutes: number;
  maxDurationMinutes: number;
  slotMinutes: number;
}

/** Mirrors the backend FacilityView contract (Req 12.1). Carries no society id (BR1). */
export interface Facility {
  id: string;
  name: string;
  approvalPolicy: ApprovalPolicy;
  capacity: number;
  bookableWindow: BookableWindow;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

/** Body of POST /facilities and the shared half of PUT /facilities/{id}. */
export interface FacilityInput {
  name: string;
  approvalPolicy: ApprovalPolicy;
  capacity: number;
  bookableWindow: BookableWindow;
}

/** Mirrors the backend BookingView contract. Times are UTC instants; clients render them in IST. */
export interface Booking {
  id: string;
  facilityId: string;
  facilityName: string;
  flatId: string;
  flatIdentifier: string;
  buildingName: string;
  requestedByUserId: string;
  startAt: string;
  endAt: string;
  attendees: number;
  status: BookingStatus;
  decidedByUserId: string | null;
  decidedAt: string | null;
  cancelledByUserId: string | null;
  cancelledAt: string | null;
  noShowRecordedByUserId: string | null;
  noShowRecordedAt: string | null;
  createdAt: string;
  version: number;
}

/** Body of POST /bookings. Times are ISO offset datetimes in the business zone (+05:30). */
export interface BookingInput {
  facilityId: string;
  flatId: string;
  startAt: string;
  endAt: string;
  attendees: number;
}

/** Mirrors the backend TakenInterval contract: a held window with no flat or user reference. */
export interface TakenInterval {
  startAt: string;
  endAt: string;
  pending: boolean;
}

export type BookingFilter = BookingStatus | 'ALL';

export const PAGE_SIZE = 20;

// No society or user id in the keys: the server scopes lists to the session's society and,
// for residents, to their flats' and requested bookings (Req 1.2, BR1).
export const facilityKeys = {
  all: ['facilities'] as const,
  list: (q: string, activeOnly: boolean, page: number) =>
    ['facilities', 'list', q, activeOnly, page] as const,
  detail: (id: string) => ['facilities', 'detail', id] as const,
  availability: (id: string, date: string) => ['facilities', 'availability', id, date] as const,
};

export const bookingKeys = {
  all: ['bookings'] as const,
  list: (filter: BookingFilter, facilityId: string, page: number) =>
    ['bookings', 'list', filter, facilityId, page] as const,
  detail: (id: string) => ['bookings', 'detail', id] as const,
};

/** "06:00–22:00 IST", or "06:00–24:00 IST" when the window runs to midnight. */
export function dailyHoursText(w: BookableWindow): string {
  const close = w.closeTime === '00:00' || w.closeTime === '24:00' ? '24:00' : w.closeTime;
  return `${w.openTime}\u2013${close} IST`;
}

export function useFacilities(q: string, activeOnly: boolean, page: number, enabled = true) {
  return useQuery({
    queryKey: facilityKeys.list(q, activeOnly, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<Facility>>('/facilities', {
        query: { q: q || undefined, activeOnly: activeOnly || undefined, page, size: PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useFacility(id: string) {
  return useQuery({
    queryKey: facilityKeys.detail(id),
    queryFn: ({ signal }) => apiClient.get<Facility>(`/facilities/${encodeURIComponent(id)}`, { signal }),
  });
}

/** Windows of a facility held on an IST date (yyyy-MM-dd); reveals no flat or user. */
export function useAvailability(facilityId: string, date: string, enabled = true) {
  return useQuery({
    queryKey: facilityKeys.availability(facilityId, date),
    queryFn: ({ signal }) =>
      apiClient.get<TakenInterval[]>(`/facilities/${encodeURIComponent(facilityId)}/availability`, {
        query: { date },
        signal,
      }),
    enabled: enabled && Boolean(facilityId) && Boolean(date),
  });
}

export function useSaveFacility() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, input, active }: { id?: string | undefined; input: FacilityInput; active?: boolean | undefined }) =>
      id
        ? apiClient.put<Facility>(`/facilities/${encodeURIComponent(id)}`, { ...input, active: active ?? true })
        : apiClient.post<Facility>('/facilities', input),
    onSuccess: (facility) => {
      qc.setQueryData(facilityKeys.detail(facility.id), facility);
      void qc.invalidateQueries({ queryKey: facilityKeys.all });
    },
  });
}

export function useBookings(filter: BookingFilter, facilityId: string, page: number, enabled = true) {
  return useQuery({
    queryKey: bookingKeys.list(filter, facilityId, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<Booking>>('/bookings', {
        query: {
          status: filter === 'ALL' ? undefined : filter,
          facilityId: facilityId || undefined,
          page,
          size: PAGE_SIZE,
        },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useRequestBooking() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: BookingInput) => apiClient.post<Booking>('/bookings', input),
    onSuccess: (booking) => {
      qc.setQueryData(bookingKeys.detail(booking.id), booking);
      void qc.invalidateQueries({ queryKey: bookingKeys.all });
      void qc.invalidateQueries({ queryKey: facilityKeys.availability(booking.facilityId, '') });
      void qc.invalidateQueries({ queryKey: ['facilities', 'availability'] });
    },
  });
}

type BookingAction = 'approve' | 'reject' | 'cancel' | 'no-show';

export function useBookingAction() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: BookingAction }) =>
      apiClient.post<Booking>(`/bookings/${encodeURIComponent(id)}/${action}`),
    onSuccess: (booking) => {
      qc.setQueryData(bookingKeys.detail(booking.id), booking);
      void qc.invalidateQueries({ queryKey: bookingKeys.all });
      void qc.invalidateQueries({ queryKey: ['facilities', 'availability'] });
    },
  });
}
