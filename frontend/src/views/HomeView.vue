<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { RouterLink } from "vue-router";
import { useI18n } from "../useI18n";
import { usePreferenceStore } from "../stores/preferences";
import { useAccountStore } from "../stores/account";
import { useMunicipalityStore } from "../stores/municipality";
import { api } from "../api/client";
import { useAuthStore } from "../stores/auth";
import {
  dismissedNotices,
  fetchActiveNotices,
  fetchNotifications,
  markNotificationRead,
  saveDismissedNotices,
  type ActiveNotice,
  type ResidentNotification
} from "../api/notifications";
import type { MessageKey } from "../i18n/messages";

type BinColor = "brown" | "blue" | "black" | "grey" | "none";
type CollectionType = "organic" | "recycling" | "garbage" | "bulky" | "ecocentre" | "special";

type CollectionEvent = {
  id: number;
  collectionDate: string;
  sector: string;
  collectionType: CollectionType;
  binColor: BinColor;
  noteFr: string | null;
  noteEn: string | null;
  noteZh: string | null;
  sourceUrl: string | null;
};

const { t, language } = useI18n();
const preferences = usePreferenceStore();
const municipalities = useMunicipalityStore();

const auth = useAuthStore();

const notifications = ref<ResidentNotification[]>([]);
const activeNotices = ref<ActiveNotice[]>([]);
const dismissed = ref<number[]>(dismissedNotices());

let noticesRequest = 0;

/**
 * The town's notices: the public list for everybody, plus the inbox of a
 * signed-in resident, which remembers what was read on another device.
 *
 * <p>Only the inbox used to be shown, so a resident without an account, or
 * whose account is newer than the notice, never saw one.
 */
async function loadNotices() {
  const request = ++noticesRequest;
  // Emptied first: these are the town just left's.
  activeNotices.value = [];
  notifications.value = [];
  // Notices are an addition to this page, not its purpose. A failure here
  // must not stop a resident seeing their next collection.
  const [active, inbox] = await Promise.all([
    fetchActiveNotices().catch(() => []),
    auth.token ? fetchNotifications().catch(() => []) : Promise.resolve([])
  ]);
  if (request !== noticesRequest) return;
  activeNotices.value = active;
  notifications.value = inbox;
}

type NoticeCard = { key: string; notice: ActiveNotice | ResidentNotification; dismiss: () => void };

const noticeCards = computed<NoticeCard[]>(() => {
  const inbox = notifications.value
    .filter((n) => n.readAt === null)
    .map((n) => ({ key: `inbox-${n.id}`, notice: n, dismiss: () => void dismissNotification(n) }));
  // Turned off in the settings: whoever does not want notices gets none here either.
  if (!preferences.remindersEnabled) return inbox;
  // One in the inbox is shown from there, or not at all once read.
  const inInbox = new Set(notifications.value.map((n) => n.noticeId));
  const others = activeNotices.value
    .filter((n) => !inInbox.has(n.id) && !dismissed.value.includes(n.id))
    .map((n) => ({ key: `notice-${n.id}`, notice: n, dismiss: () => dismissHere(n.id) }));
  return [...inbox, ...others];
});

async function dismissNotification(notification: ResidentNotification) {
  try {
    await markNotificationRead(notification.id);
  } catch {
    // Already read elsewhere, most likely. Close it here either way.
  }
  notifications.value = notifications.value.map((n) =>
    n.id === notification.id ? { ...n, readAt: new Date().toISOString() } : n
  );
}

function dismissHere(id: number) {
  dismissed.value = [...dismissed.value, id];
  saveDismissedNotices(dismissed.value);
}

function noticeTitle(n: NoticeCard["notice"]) {
  return language.value === "en" ? n.titleEn : language.value === "zh" ? n.titleZh : n.titleFr;
}

function noticeBody(n: NoticeCard["notice"]) {
  return language.value === "en" ? n.bodyEn : language.value === "zh" ? n.bodyZh : n.bodyFr;
}

const events = ref<CollectionEvent[]>([]);
const loading = ref(true);
const error = ref("");

function toDateKey(date: Date) {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

const todayKey = ref(toDateKey(new Date()));
const tomorrowKey = computed(() => {
  const date = new Date(`${todayKey.value}T00:00:00`);
  date.setDate(date.getDate() + 1);
  return toDateKey(date);
});

/**
 * A page left open overnight still said "tomorrow" on the morning of the
 * collection. Checked every minute, and at once when the tab is looked at
 * again, because a sleeping phone runs no timers.
 */
function followTheDay() {
  const now = toDateKey(new Date());
  if (now === todayKey.value) return;
  todayKey.value = now;
  void loadCollections();
  void loadNotices();
}
let dayTimer: ReturnType<typeof setInterval> | undefined;

let collectionsRequest = 0;

async function loadCollections() {
  // Only the newest request may write the page: a slow answer for the town
  // just left must not appear under the name of the one just chosen.
  const request = ++collectionsRequest;
  loading.value = true;
  error.value = "";
  events.value = [];

  // A city whose calendar has not been read has nothing to ask for, and
  // asking anyway produced the server's own 404 text on screen -- in English,
  // naming a sector, for what is not an error at all. The panel below says
  // what is actually true.
  if (municipalities.loaded && !municipalities.current?.calendarVerified) {
    loading.value = false;
    return;
  }

  try {
    const found = await api.get<CollectionEvent[]>(
      `/collections/upcoming?sector=${preferences.sector}&days=30`
    );
    if (request === collectionsRequest) events.value = found;
  } catch (err) {
    if (request !== collectionsRequest) return;
    error.value = err instanceof Error ? err.message : "Failed to load collections";
  } finally {
    if (request === collectionsRequest) loading.value = false;
  }
}

onMounted(() => {
  loadCollections();
  loadNotices();
  dayTimer = setInterval(followTheDay, 60_000);
  document.addEventListener("visibilitychange", followTheDay);
});

onBeforeUnmount(() => {
  clearInterval(dayTimer);
  document.removeEventListener("visibilitychange", followTheDay);
});

// A resident who signs in mid-visit should not have to reload to see their
// notices.
// The town's own notices, so another town means another list.
watch(() => [auth.token, preferences.municipality], loadNotices);
// Switching city changes every date and every bin below, so the page reloads
// rather than leaving the previous city's schedule on screen under a new name.
// One watcher for both, because switching town changes the sector as well.
watch(() => [preferences.municipality, preferences.sector], loadCollections);

const city = computed(() => municipalities.current);

/** "20 h", "8:00 PM", "8 点": a time of day as a resident reads it. */
function clock(hhmm: string): string {
  const [h, m] = hhmm.split(":").map(Number);
  if (language.value === "fr") {
    return m ? `${h} h ${String(m).padStart(2, "0")}` : `${h} h`;
  }
  const h12 = h % 12 === 0 ? 12 : h % 12;
  if (language.value === "en") {
    return `${h12}:${String(m).padStart(2, "0")} ${h < 12 ? "AM" : "PM"}`;
  }
  return m ? `${h12} 点 ${m} 分` : `${h12} 点`;
}

/**
 * When to put the bin out or bring it back, in the town's own hours.
 * "Tonight" only when the collection is tomorrow; further off, "the evening
 * before". Nothing for a town that prints no rule.
 */
const binHours = computed(() => {
  const town = city.value;
  if (!town || !nextEvent.value) {
    return null;
  }
  const several = nextEvents.value.length > 1;
  if (isToday.value) {
    return town.binsInBy ? t(several ? "home.bringBackAll" : "home.bringBack").replace("{in}", clock(town.binsInBy)) : null;
  }
  if (!town.binsOutFrom || !town.binsOutBy) {
    return null;
  }
  const key: MessageKey = isTomorrow.value
    ? several ? "home.putOutTonightAll" : "home.putOutTonight"
    : several ? "home.putOutEveAll" : "home.putOutEve";
  return t(key)
    .replace("{from}", clock(town.binsOutFrom))
    .replace("{by}", clock(town.binsOutBy));
});

/**
 * True when this city is offered but its calendar has not been read from its
 * own published document yet. Kept separate from "no collection this week",
 * because a resident cannot tell those apart from an empty page and the two
 * mean opposite things.
 */
const calendarMissing = computed(() => city.value !== null && !city.value.calendarVerified);

/** The chosen sector's own name, which arrives with the city. */
const sectorName = computed(() => {
  const sector = city.value?.sectors.find((s) => s.code === preferences.sector);
  if (!sector) return preferences.sector;
  return language.value === "en" ? sector.nameEn : language.value === "zh" ? sector.nameZh : sector.nameFr;
});

function confirmSector() {
  preferences.setSector(preferences.sector);
  void useAccountStore().push();
}

const nextEvent = computed(() => events.value[0] ?? null);
/** Every collection on the next date. Two bins on one day is ordinary, and naming one leaves the other inside. */
const nextEvents = computed(() =>
  events.value.filter((event) => event.collectionDate === nextEvent.value?.collectionDate)
);
const upcomingEvents = computed(() =>
  events.value.filter((event) => event.collectionDate !== nextEvent.value?.collectionDate).slice(0, 4)
);

const isToday = computed(() => nextEvent.value?.collectionDate === todayKey.value);
const isTomorrow = computed(() => nextEvent.value?.collectionDate === tomorrowKey.value);

function binLabel(binColor: BinColor) {
  return t(`bin.${binColor}` as MessageKey);
}

function typeLabel(collectionType: CollectionType) {
  return t(`collection.${collectionType}` as MessageKey);
}

function noteFor(event: CollectionEvent) {
  return { fr: event.noteFr, en: event.noteEn, zh: event.noteZh }[language.value];
}

function formatDate(dateKey: string) {
  const date = new Date(`${dateKey}T00:00:00`);
  return date.toLocaleDateString(language.value, { weekday: "long", month: "long", day: "numeric" });
}

/**
 * The short form the schedule column uses.
 *
 * <p>The long one wrapped to two lines in every row, which doubled the height
 * of the list and broke the thing a timetable is for: dates lining up down
 * the page so the eye can run past them.
 */
function formatDateShort(dateKey: string) {
  const date = new Date(`${dateKey}T00:00:00`);
  return date.toLocaleDateString(language.value, { weekday: "short", month: "short", day: "numeric" });
}
</script>

<template>
  <section class="page">
    <!--
      The town's current notices. Above the schedule because a storm delay
      changes what the schedule below means.
    -->
    <section v-if="noticeCards.length" class="notice-inbox">
      <h2>{{ t("notifications.title") }}</h2>
      <article v-for="card in noticeCards" :key="card.key">
        <div>
          <strong>{{ noticeTitle(card.notice) }}</strong>
          <p>{{ noticeBody(card.notice) }}</p>
        </div>
        <button type="button" @click="card.dismiss()">
          {{ t("notifications.markRead") }}
        </button>
      </article>
    </section>

    <p v-if="loading" class="admin-note">{{ t("home.loading") }}</p>

    <!--
      Ahead of the error branch on purpose. A city with no calendar loaded can
      still have produced a failed request on the way here, and reporting that
      instead of this panel shows a stack of server text where the honest
      answer is "we have not read this city's calendar yet".
    -->
    <section v-else-if="calendarMissing" class="not-loaded">
      <p class="eyebrow">{{ city?.name }}</p>
      <h1>{{ t("city.notLoaded") }}</h1>
      <p>{{ t("city.notLoadedBody") }}</p>
    </section>

    <p v-else-if="error" class="auth-error">{{ error }}</p>

    <template v-else-if="nextEvent">
      <p class="sector-line">
        {{ t("home.sectorNote") }}: <strong>{{ sectorName }}</strong>
        <template v-if="!preferences.sectorAssumed">
          · <RouterLink to="/parametres">{{ t("home.changeSector") }}</RouterLink>
        </template>
      </p>
      <!-- A guess has to look like one: these dates may be another street's. -->
      <div v-if="preferences.sectorAssumed" class="sector-assumed" role="status">
        <p>{{ t("home.sectorAssumed") }}</p>
        <RouterLink to="/parametres">{{ t("home.chooseSector") }}</RouterLink>
        <button type="button" class="link-button" @click="confirmSector">{{ t("home.confirmSector") }}</button>
      </div>

      <div class="notice" :class="nextEvent.binColor">
        <p class="eyebrow">
          {{ isToday ? t("home.today") : isTomorrow ? t("home.tomorrow") : formatDate(nextEvent.collectionDate) }}
        </p>
        <div v-for="event in nextEvents" :key="event.id" class="notice-bin" :class="event.binColor">
          <h1>{{ binLabel(event.binColor) }}</h1>
          <p>{{ typeLabel(event.collectionType) }}</p>
          <p v-if="noteFor(event)">{{ noteFor(event) }}</p>
        </div>
        <p v-if="binHours">{{ binHours }}</p>
      </div>

      <section class="panel" v-if="upcomingEvents.length">
        <h2>{{ t("home.upcoming") }}</h2>
        <div class="bin-list">
          <article
            v-for="event in upcomingEvents"
            :key="event.id"
            class="bin-card"
            :class="event.binColor"
          >
            <span>{{ formatDateShort(event.collectionDate) }}</span>
            <strong>{{ binLabel(event.binColor) }} - {{ typeLabel(event.collectionType) }}</strong>
          </article>
        </div>
      </section>
    </template>

    <div v-else class="notice none">
      <p class="eyebrow">{{ t("home.sectorNote") }}: {{ sectorName }}</p>
      <h1>{{ t("home.noCollection") }}</h1>
      <p><RouterLink to="/parametres">{{ t("home.changeSector") }}</RouterLink></p>
    </div>
  </section>
</template>
