import { api } from "./client";

export interface ResidentNotification {
  id: number;
  noticeId: number;
  titleFr: string;
  titleEn: string;
  titleZh: string;
  bodyFr: string;
  bodyEn: string;
  bodyZh: string;
  createdAt: string;
  readAt: string | null;
}

export function fetchNotifications() {
  return api.get<ResidentNotification[]>("/notifications");
}

/** Drives the badge without pulling the whole inbox to draw a number. */
export function fetchUnreadCount() {
  return api.get<{ unread: number }>("/notifications/unread-count");
}

export function markNotificationRead(id: number) {
  return api.post<{ unread: number }>(`/notifications/${id}/read`);
}

/** A notice as everybody can read it, signed in or not. */
export interface ActiveNotice {
  id: number;
  titleFr: string;
  titleEn: string;
  titleZh: string;
  bodyFr: string;
  bodyEn: string;
  bodyZh: string;
}

export function fetchActiveNotices() {
  return api.get<ActiveNotice[]>("/notices/active");
}

const dismissedKey = "tri-rive-nord.dismissedNotices";

/** Notices closed in this browser, for residents with no inbox to mark them read in. */
export function dismissedNotices(): number[] {
  try {
    const saved = JSON.parse(localStorage.getItem(dismissedKey) ?? "[]");
    return Array.isArray(saved) ? saved : [];
  } catch {
    return [];
  }
}

export function saveDismissedNotices(ids: number[]) {
  // The latest hundred: ids only grow, and old notices expire by themselves.
  localStorage.setItem(dismissedKey, JSON.stringify(ids.slice(-100)));
}
