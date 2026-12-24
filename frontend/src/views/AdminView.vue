<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from "vue";
import { useI18n } from "../useI18n";
import { api, ApiError } from "../api/client";
import { executeAgentPlan, planWithAgent, type AgentExecution, type AgentPlan } from "../api/agent";
import { useMunicipalityStore } from "../stores/municipality";

type Notice = {
  id: number;
  startsOn: string;
  endsOn: string;
  titleFr: string;
  titleEn: string;
  titleZh: string;
  bodyFr: string;
  bodyEn: string;
  bodyZh: string;
  sourceUrl: string | null;
  active: boolean;
};

type CollectionEvent = {
  id: number;
  collectionDate: string;
  sector: string;
  collectionType: string;
  binColor: string;
  noteFr: string | null;
  noteEn: string | null;
  noteZh: string | null;
  sourceUrl: string | null;
};

// availability and examples moved into the database in V10/V11. They are part
// of the payload the API round-trips, so a form that does not carry them would
// erase them on the first edit — which is exactly the split those migrations
// existed to end.
type Translation = {
  name: string;
  instruction: string;
  location: string | null;
  availability: string | null;
  examples: string[];
};

type SortingItem = {
  id: number;
  destinationType: string;
  binColor: string;
  sourceUrl: string | null;
  fr: Translation;
  en: Translation;
  zh: Translation;
  keywordsFr: string[];
  keywordsEn: string[];
  keywordsZh: string[];
};

const { t, language } = useI18n();

// Sectors are the selected city's, not Blainville's. This page offered
// north/south/all in every city, and the server saved whatever came back: a
// collection in a sector the city does not have, which none of its residents
// can see. The server now refuses those too.
const municipalities = useMunicipalityStore();
const sectors = computed(() => municipalities.current?.sectors ?? []);

const agentInstruction = ref("");
const agentPlan = ref<AgentPlan | null>(null);
const agentExecution = ref<AgentExecution | null>(null);
const agentError = ref("");
const agentPlanning = ref(false);
const agentApplying = ref(false);
let planRequest = 0;

async function proposePlan() {
  const instruction = agentInstruction.value.trim();
  if (!instruction || agentPlanning.value) {
    return;
  }

  // A plan belongs to the town it was asked for. One that comes back after a
  // switch is dropped: under another town's name it invites approving it.
  const request = ++planRequest;
  agentPlanning.value = true;
  agentError.value = "";
  agentPlan.value = null;
  agentExecution.value = null;

  try {
    const plan = await planWithAgent(instruction);
    if (request === planRequest) agentPlan.value = plan;
  } catch (error) {
    if (request !== planRequest) return;
    // 503 means no API key is configured. That is not a failure to apologise
    // for - it is a setup step, and the forms below already do the job.
    agentError.value =
      error instanceof ApiError && error.status === 503
        ? t("agent.unavailable")
        : error instanceof ApiError
          ? error.message
          : t("agent.error");
  } finally {
    if (request === planRequest) agentPlanning.value = false;
  }
}

async function approvePlan() {
  const planId = agentPlan.value?.planId;
  if (!planId || agentApplying.value) {
    return;
  }

  agentApplying.value = true;
  agentError.value = "";

  try {
    agentExecution.value = await executeAgentPlan(planId);
    // The plan is single-use on the server, so it must not stay approvable here.
    agentPlan.value = null;
    await Promise.all([loadNotices(), loadEvents()]);
  } catch (error) {
    agentError.value = error instanceof ApiError ? error.message : t("agent.error");
  } finally {
    agentApplying.value = false;
  }
}

function discardPlan() {
  agentPlan.value = null;
  agentExecution.value = null;
  agentError.value = "";
}

const notices = ref<Notice[]>([]);
const noticeError = ref("");

const events = ref<CollectionEvent[]>([]);
const eventError = ref("");

// The schedule is the one list that grows without an administrator adding
// anything: the calendar extends itself to a rolling horizon and nothing
// prunes what is behind. So it is paged on the server rather than fetched
// whole and sliced here - fetching whole is the part that stops scaling.
const EVENTS_PER_PAGE = 25;
const eventPage = ref(0);
const eventTotal = ref(0);

type Page<T> = { items: T[]; page: number; size: number; total: number };

const eventRange = computed(() => {
  if (eventTotal.value === 0) {
    return { first: 0, last: 0, total: 0 };
  }
  const first = eventPage.value * EVENTS_PER_PAGE + 1;
  return {
    first,
    last: Math.min(first + events.value.length - 1, eventTotal.value),
    total: eventTotal.value
  };
});

const hasNextEventPage = computed(
  () => (eventPage.value + 1) * EVENTS_PER_PAGE < eventTotal.value
);

const sortingItems = ref<SortingItem[]>([]);
const sortingError = ref("");

const summaryCards = computed(() => [
  { key: "schedule" as const, value: eventTotal.value },
  { key: "sorting" as const, value: sortingItems.value.length },
  { key: "notices" as const, value: notices.value.length }
]);

// --- Collection holidays ------------------------------------------------
//
// The days the city does not collect. Saving one rebuilds the generated
// calendar on the server, so the schedule panel above can change as a result
// of an edit here - which is why both lists are reloaded after a save.

interface Holiday {
  id: number;
  holidayDate: string;
  nameFr: string;
  nameEn: string;
  nameZh: string;
  shiftDays: number;
  sector: string;
  sourceUrl: string | null;
  active: boolean;
}

const holidays = ref<Holiday[]>([]);
const holidayError = ref("");

const emptyHolidayDraft = {
  holidayDate: "",
  nameFr: "",
  nameEn: "",
  nameZh: "",
  shiftDays: 1,
  sector: "all",
  sourceUrl: "",
  active: true
};

const holidayDraft = reactive({ ...emptyHolidayDraft });
const editingHolidayId = ref<number | null>(null);

async function loadHolidays() {
  try {
    holidays.value = await api.get<Holiday[]>("/admin/collection-holidays");
    holidayError.value = "";
  } catch (err) {
    holidayError.value = err instanceof Error ? err.message : "Failed to load holidays";
  }
}

async function saveHoliday() {
  const payload = {
    holidayDate: holidayDraft.holidayDate,
    nameFr: holidayDraft.nameFr,
    nameEn: holidayDraft.nameEn,
    nameZh: holidayDraft.nameZh,
    shiftDays: Number(holidayDraft.shiftDays),
    sector: holidayDraft.sector,
    sourceUrl: holidayDraft.sourceUrl || null,
    active: holidayDraft.active
  };

  try {
    if (editingHolidayId.value === null) {
      await api.post<Holiday>("/admin/collection-holidays", payload);
    } else {
      await api.put<Holiday>(`/admin/collection-holidays/${editingHolidayId.value}`, payload);
    }
    holidayError.value = "";
  } catch (err) {
    holidayError.value = err instanceof Error ? err.message : "Failed to save holiday";
    return;
  }

  cancelHolidayEdit();
  await loadHolidays();
  // The server moved collections off the closed day; the schedule shown above
  // is now stale.
  await loadEvents();
}

function startHolidayEdit(holiday: Holiday) {
  editingHolidayId.value = holiday.id;
  Object.assign(holidayDraft, {
    holidayDate: holiday.holidayDate,
    nameFr: holiday.nameFr,
    nameEn: holiday.nameEn,
    nameZh: holiday.nameZh,
    shiftDays: holiday.shiftDays,
    sector: holiday.sector,
    sourceUrl: holiday.sourceUrl ?? "",
    active: holiday.active
  });
}

function cancelHolidayEdit() {
  editingHolidayId.value = null;
  Object.assign(holidayDraft, emptyHolidayDraft);
}

async function deleteHoliday(id: number) {
  await api.delete(`/admin/collection-holidays/${id}`);
  await loadHolidays();
  await loadEvents();
}

function sectorLabel(code: string) {
  const sector = sectors.value.find((s) => s.code === code);
  if (!sector) return code;
  return language.value === "en" ? sector.nameEn : language.value === "zh" ? sector.nameZh : sector.nameFr;
}

function holidayName(holiday: Holiday) {
  return { fr: holiday.nameFr, en: holiday.nameEn, zh: holiday.nameZh }[language.value];
}

// --- Notices -----------------------------------------------------------

const emptyNoticeDraft = {
  startsOn: "",
  endsOn: "",
  titleFr: "",
  titleEn: "",
  titleZh: "",
  bodyFr: "",
  bodyEn: "",
  bodyZh: "",
  sourceUrl: "",
  active: true
};

const noticeDraft = reactive({ ...emptyNoticeDraft });
// null means "creating"; an id means the form is editing that row.
const editingNoticeId = ref<number | null>(null);

async function loadNotices() {
  try {
    notices.value = await api.get<Notice[]>("/admin/notices");
    noticeError.value = "";
  } catch (err) {
    noticeError.value = err instanceof Error ? err.message : "Failed to load notices";
  }
}

async function saveNotice() {
  const payload = {
    startsOn: noticeDraft.startsOn,
    endsOn: noticeDraft.endsOn,
    titleFr: noticeDraft.titleFr,
    titleEn: noticeDraft.titleEn,
    titleZh: noticeDraft.titleZh,
    bodyFr: noticeDraft.bodyFr,
    bodyEn: noticeDraft.bodyEn,
    bodyZh: noticeDraft.bodyZh,
    sourceUrl: noticeDraft.sourceUrl || null,
    active: noticeDraft.active
  };

  try {
    if (editingNoticeId.value === null) {
      await api.post<Notice>("/admin/notices", payload);
    } else {
      await api.put<Notice>(`/admin/notices/${editingNoticeId.value}`, payload);
    }
    noticeError.value = "";
  } catch (err) {
    // The API validates the date range, so a rejected edit has to say so
    // rather than silently leaving the form as it was.
    noticeError.value = err instanceof Error ? err.message : "Failed to save notice";
    return;
  }

  cancelNoticeEdit();
  await loadNotices();
}

function startNoticeEdit(notice: Notice) {
  editingNoticeId.value = notice.id;
  Object.assign(noticeDraft, {
    startsOn: notice.startsOn,
    endsOn: notice.endsOn,
    titleFr: notice.titleFr,
    titleEn: notice.titleEn,
    titleZh: notice.titleZh,
    bodyFr: notice.bodyFr,
    bodyEn: notice.bodyEn,
    bodyZh: notice.bodyZh,
    sourceUrl: notice.sourceUrl ?? "",
    active: notice.active
  });
}

function cancelNoticeEdit() {
  editingNoticeId.value = null;
  Object.assign(noticeDraft, emptyNoticeDraft);
}

async function deleteNotice(id: number) {
  await api.delete(`/admin/notices/${id}`);
  await loadNotices();
}

function noticeTitle(notice: Notice) {
  return { fr: notice.titleFr, en: notice.titleEn, zh: notice.titleZh }[language.value];
}

// --- Collection schedule -------------------------------------------------

const emptyEventDraft = {
  collectionDate: "",
  sector: "all",
  collectionType: "organic",
  binColor: "brown",
  noteFr: "",
  noteEn: "",
  noteZh: "",
  sourceUrl: ""
};

const eventDraft = reactive({ ...emptyEventDraft });
const editingEventId = ref<number | null>(null);

async function loadEvents() {
  try {
    const page = await api.get<Page<CollectionEvent>>(
      `/admin/collections?page=${eventPage.value}&size=${EVENTS_PER_PAGE}`
    );
    events.value = page.items;
    eventTotal.value = page.total;
    eventError.value = "";
  } catch (err) {
    eventError.value = err instanceof Error ? err.message : "Failed to load collections";
  }
}

async function goToEventPage(page: number) {
  eventPage.value = Math.max(0, page);
  await loadEvents();
}

async function saveEvent() {
  const payload = {
    collectionDate: eventDraft.collectionDate,
    sector: eventDraft.sector,
    collectionType: eventDraft.collectionType,
    binColor: eventDraft.binColor,
    // The notes are carried through rather than blanked: the generated
    // calendar rows have trilingual wording on them, and a date correction
    // must not strip it.
    noteFr: eventDraft.noteFr || null,
    noteEn: eventDraft.noteEn || null,
    noteZh: eventDraft.noteZh || null,
    sourceUrl: eventDraft.sourceUrl || null
  };

  try {
    if (editingEventId.value === null) {
      await api.post<CollectionEvent>("/admin/collections", payload);
    } else {
      await api.put<CollectionEvent>(`/admin/collections/${editingEventId.value}`, payload);
    }
    eventError.value = "";
  } catch (err) {
    eventError.value = err instanceof Error ? err.message : "Failed to save collection";
    return;
  }

  cancelEventEdit();
  await loadEvents();
}

function startEventEdit(event: CollectionEvent) {
  editingEventId.value = event.id;
  Object.assign(eventDraft, {
    collectionDate: event.collectionDate,
    sector: event.sector,
    collectionType: event.collectionType,
    binColor: event.binColor,
    noteFr: event.noteFr ?? "",
    noteEn: event.noteEn ?? "",
    noteZh: event.noteZh ?? "",
    sourceUrl: event.sourceUrl ?? ""
  });
}

function cancelEventEdit() {
  editingEventId.value = null;
  Object.assign(eventDraft, emptyEventDraft);
}

async function deleteEvent(id: number) {
  await api.delete(`/admin/collections/${id}`);
  await loadEvents();

  // Deleting the last row of the last page would otherwise leave an empty
  // table with no way back except the previous-page button.
  if (events.value.length === 0 && eventPage.value > 0) {
    await goToEventPage(eventPage.value - 1);
  }
}

// --- Sorting items ---------------------------------------------------------

const emptySortingDraft = {
  destinationType: "organic",
  binColor: "brown",
  sourceUrl: "",
  nameFr: "",
  nameEn: "",
  nameZh: "",
  instructionFr: "",
  instructionEn: "",
  instructionZh: "",
  locationFr: "",
  locationEn: "",
  locationZh: "",
  availabilityFr: "",
  availabilityEn: "",
  availabilityZh: "",
  examplesFr: "",
  examplesEn: "",
  examplesZh: "",
  keywordsFr: "",
  keywordsEn: "",
  keywordsZh: ""
};

const sortingDraft = reactive({ ...emptySortingDraft });
const editingSortingId = ref<number | null>(null);

async function loadSortingItems() {
  try {
    sortingItems.value = await api.get<SortingItem[]>("/admin/sorting-items");
    sortingError.value = "";
  } catch (err) {
    sortingError.value = err instanceof Error ? err.message : "Failed to load sorting items";
  }
}

/** Comma-separated input, for both keywords and the examples under a card. */
function splitList(value: string) {
  return value
    .split(",")
    .map((keyword) => keyword.trim())
    .filter((keyword) => keyword.length > 0);
}

async function saveSortingItem() {
  const payload = {
    destinationType: sortingDraft.destinationType,
    binColor: sortingDraft.binColor,
    sourceUrl: sortingDraft.sourceUrl || null,
    fr: {
      name: sortingDraft.nameFr,
      instruction: sortingDraft.instructionFr,
      location: sortingDraft.locationFr || null,
      availability: sortingDraft.availabilityFr || null,
      examples: splitList(sortingDraft.examplesFr)
    },
    en: {
      name: sortingDraft.nameEn,
      instruction: sortingDraft.instructionEn,
      location: sortingDraft.locationEn || null,
      availability: sortingDraft.availabilityEn || null,
      examples: splitList(sortingDraft.examplesEn)
    },
    zh: {
      name: sortingDraft.nameZh,
      instruction: sortingDraft.instructionZh,
      location: sortingDraft.locationZh || null,
      availability: sortingDraft.availabilityZh || null,
      examples: splitList(sortingDraft.examplesZh)
    },
    keywordsFr: splitList(sortingDraft.keywordsFr),
    keywordsEn: splitList(sortingDraft.keywordsEn),
    keywordsZh: splitList(sortingDraft.keywordsZh)
  };

  try {
    if (editingSortingId.value === null) {
      await api.post<SortingItem>("/admin/sorting-items", payload);
    } else {
      await api.put<SortingItem>(`/admin/sorting-items/${editingSortingId.value}`, payload);
    }
    sortingError.value = "";
  } catch (err) {
    sortingError.value = err instanceof Error ? err.message : "Failed to save sorting item";
    return;
  }

  cancelSortingEdit();
  await loadSortingItems();
}

function startSortingEdit(item: SortingItem) {
  editingSortingId.value = item.id;
  Object.assign(sortingDraft, {
    destinationType: item.destinationType,
    binColor: item.binColor,
    sourceUrl: item.sourceUrl ?? "",
    nameFr: item.fr.name,
    nameEn: item.en.name,
    nameZh: item.zh.name,
    instructionFr: item.fr.instruction,
    instructionEn: item.en.instruction,
    instructionZh: item.zh.instruction,
    locationFr: item.fr.location ?? "",
    locationEn: item.en.location ?? "",
    locationZh: item.zh.location ?? "",
    availabilityFr: item.fr.availability ?? "",
    availabilityEn: item.en.availability ?? "",
    availabilityZh: item.zh.availability ?? "",
    examplesFr: (item.fr.examples ?? []).join(", "),
    examplesEn: (item.en.examples ?? []).join(", "),
    examplesZh: (item.zh.examples ?? []).join(", "),
    keywordsFr: item.keywordsFr.join(", "),
    keywordsEn: item.keywordsEn.join(", "),
    keywordsZh: item.keywordsZh.join(", ")
  });
}

function cancelSortingEdit() {
  editingSortingId.value = null;
  Object.assign(sortingDraft, emptySortingDraft);
}

async function deleteSortingItem(id: number) {
  await api.delete(`/admin/sorting-items/${id}`);
  await loadSortingItems();
}

function sortingName(item: SortingItem) {
  return { fr: item.fr, en: item.en, zh: item.zh }[language.value].name;
}

onMounted(() => {
  loadNotices();
  loadHolidays();
  loadEvents();
  loadSortingItems();
});

// Every list on this page is one city's, and every save goes to whichever
// city is selected at the moment it is sent. Without this, switching city
// left the previous city's tables on screen while new saves already went to
// the new one - and a half-filled form kept the old city's sector.
watch(
  () => municipalities.current?.slug,
  (slug, previous) => {
    if (!slug || slug === previous || previous === undefined) return;
    cancelHolidayEdit();
    cancelEventEdit();
    cancelSortingEdit();
    cancelNoticeEdit();
    // A plan is executed against the city it was made for; leaving it on
    // screen under another city's name invites approving it by mistake.
    planRequest++;
    agentPlanning.value = false;
    agentError.value = "";
    agentPlan.value = null;
    agentExecution.value = null;
    eventPage.value = 0;
    // Notices too, since V27 made them per city.
    loadNotices();
    loadHolidays();
    loadEvents();
    loadSortingItems();
  }
);
</script>

<template>
  <section class="page">
    <div class="admin-hero">
      <span>{{ t("admin.adminOnly") }}</span>
      <h1>{{ t("admin.title") }}</h1>
      <p>{{ t("admin.subtitle") }}</p>
    </div>

    <p class="admin-note">{{ t("admin.prototypeNote") }}</p>

    <div class="admin-summary">
      <article v-for="card in summaryCards" :key="card.key" class="admin-stat">
        <span>{{ t(`admin.${card.key}`) }}</span>
        <strong>{{ card.value }}</strong>
        <small>{{ t("admin.complete") }}</small>
      </article>
    </div>

    <section class="agent">
      <h2>{{ t("agent.title") }}</h2>
      <p class="agent-hint">{{ t("agent.hint") }}</p>

      <form class="agent-form" @submit.prevent="proposePlan">
        <textarea
          v-model="agentInstruction"
          rows="2"
          maxlength="1000"
          :placeholder="t('agent.placeholder')"
        ></textarea>
        <button type="submit" :disabled="agentPlanning || !agentInstruction.trim()">
          {{ agentPlanning ? t("agent.planning") : t("agent.plan") }}
        </button>
      </form>

      <p v-if="agentError" class="auth-error">{{ agentError }}</p>

      <!--
        A plan is a proposal. It is rendered as a list an administrator can
        read line by line, and the confirm button is the only thing that
        touches the database.
      -->
      <article v-if="agentPlan" class="agent-plan">
        <p class="agent-narrative">{{ agentPlan.narrative }}</p>

        <template v-if="agentPlan.steps.length">
          <strong>{{ t("agent.proposed") }}</strong>
          <ol class="agent-steps">
            <li v-for="(step, index) in agentPlan.steps" :key="index">
              <code>{{ step.tool }}</code>
              <span>{{ step.summary }}</span>
            </li>
          </ol>

          <div class="agent-actions">
            <button type="button" :disabled="agentApplying" @click="approvePlan">
              {{ agentApplying ? t("agent.applying") : t("agent.approve") }}
            </button>
            <button type="button" class="agent-secondary" @click="discardPlan">
              {{ t("agent.discard") }}
            </button>
          </div>
        </template>

        <p v-else class="agent-empty">{{ t("agent.nothingProposed") }}</p>
      </article>

      <article
        v-if="agentExecution"
        class="agent-result"
        :class="{ partial: agentExecution.failure }"
      >
        <strong>
          {{ agentExecution.failure ? t("agent.partial") : t("agent.applied") }}
          ({{ agentExecution.completed }}/{{ agentExecution.total }})
        </strong>
        <ul>
          <li v-for="(result, index) in agentExecution.results" :key="index">{{ result }}</li>
        </ul>
        <!-- Steps run in order and stop at the first failure, so saying which
             step failed is what tells an administrator what to fix. -->
        <p v-if="agentExecution.failure" class="agent-failure">{{ agentExecution.failure }}</p>
      </article>
    </section>

    <div class="admin-layout">
      <section class="admin-panel">
        <div class="admin-panel-title">
          <h2>{{ t("admin.schedule") }}</h2>
        </div>

        <p v-if="eventError" class="auth-error">{{ eventError }}</p>

        <p v-if="editingEventId !== null" class="admin-note">
          {{ t("admin.editing") }} #{{ editingEventId }}
        </p>

        <form class="admin-form-grid" @submit.prevent="saveEvent">
          <label>
            {{ t("admin.date") }}
            <input v-model="eventDraft.collectionDate" type="date" required />
          </label>
          <label>
            {{ t("admin.sector") }}
            <select v-model="eventDraft.sector">
              <option v-for="sector in sectors" :key="sector.code" :value="sector.code">
                {{ sectorLabel(sector.code) }}
              </option>
            </select>
          </label>
          <label>
            {{ t("admin.type") }}
            <select v-model="eventDraft.collectionType">
              <option value="organic">organic</option>
              <option value="recycling">recycling</option>
              <option value="garbage">garbage</option>
              <option value="bulky">bulky</option>
              <option value="ecocentre">ecocentre</option>
              <option value="special">special</option>
            </select>
          </label>
          <label>
            {{ t("admin.bin") }}
            <select v-model="eventDraft.binColor">
              <option value="brown">brown</option>
              <option value="blue">blue</option>
              <option value="black">black</option>
              <option value="grey">grey</option>
              <option value="none">none</option>
            </select>
          </label>
          <label>
            {{ t("admin.sourceUrl") }}
            <input v-model="eventDraft.sourceUrl" type="url" />
          </label>
          <label>
            {{ t("admin.noticeBody") }} (FR)
            <input v-model="eventDraft.noteFr" type="text" />
          </label>
          <label>
            {{ t("admin.noticeBody") }} (EN)
            <input v-model="eventDraft.noteEn" type="text" />
          </label>
          <label>
            {{ t("admin.noticeBody") }} (ZH)
            <input v-model="eventDraft.noteZh" type="text" />
          </label>
          <div class="admin-form-actions">
            <button type="submit">
              {{ editingEventId === null ? t("admin.addEvent") : t("admin.save") }}
            </button>
            <button v-if="editingEventId !== null" type="button" @click="cancelEventEdit">
              {{ t("admin.cancel") }}
            </button>
          </div>
        </form>

        <table class="admin-table" v-if="events.length">
          <thead>
            <tr>
              <th>{{ t("admin.date") }}</th>
              <th>{{ t("admin.sector") }}</th>
              <th>{{ t("admin.type") }}</th>
              <th>{{ t("admin.bin") }}</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="event in events" :key="event.id">
              <td>{{ event.collectionDate }}</td>
              <td>{{ sectorLabel(event.sector) }}</td>
              <td>{{ event.collectionType }}</td>
              <td>{{ event.binColor }}</td>
              <td class="admin-row-actions">
                <button type="button" @click="startEventEdit(event)">{{ t("admin.edit") }}</button>
                <button type="button" @click="deleteEvent(event.id)">{{ t("admin.delete") }}</button>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else class="admin-note">{{ t("admin.noScheduleEvents") }}</p>

        <!--
          The schedule grows on its own, so this is the one table that needs
          a pager. Range and total rather than a page number: "26-50 of 118"
          says where you are; "page 2" does not.
        -->
        <div v-if="eventTotal > 0" class="admin-pager">
          <button
            type="button"
            :disabled="eventPage === 0"
            @click="goToEventPage(eventPage - 1)"
          >
            {{ t("admin.previous") }}
          </button>
          <span>
            {{ t("admin.showing") }} {{ eventRange.first }}-{{ eventRange.last }} / {{ eventRange.total }}
          </span>
          <button
            type="button"
            :disabled="!hasNextEventPage"
            @click="goToEventPage(eventPage + 1)"
          >
            {{ t("admin.next") }}
          </button>
        </div>
      </section>

      <section class="admin-panel">
        <div class="admin-panel-title">
          <h2>{{ t("admin.sorting") }}</h2>
        </div>

        <p v-if="sortingError" class="auth-error">{{ sortingError }}</p>

        <p v-if="editingSortingId !== null" class="admin-note">
          {{ t("admin.editing") }} #{{ editingSortingId }}
        </p>

        <form class="admin-form-grid" @submit.prevent="saveSortingItem">
          <label>
            {{ t("admin.type") }}
            <select v-model="sortingDraft.destinationType">
              <option value="organic">organic</option>
              <option value="recycling">recycling</option>
              <option value="garbage">garbage</option>
              <option value="ecocentre">ecocentre</option>
              <option value="bulky">bulky</option>
              <option value="special">special</option>
            </select>
          </label>
          <label>
            {{ t("admin.bin") }}
            <select v-model="sortingDraft.binColor">
              <option value="brown">brown</option>
              <option value="blue">blue</option>
              <option value="black">black</option>
              <option value="grey">grey</option>
              <option value="none">none</option>
            </select>
          </label>
          <label>
            {{ t("admin.sourceUrl") }}
            <input v-model="sortingDraft.sourceUrl" type="url" />
          </label>

          <label>
            {{ t("admin.nameFr") }}
            <input v-model="sortingDraft.nameFr" type="text" maxlength="255" required />
          </label>
          <label>
            {{ t("admin.instruction") }} (FR)
            <textarea v-model="sortingDraft.instructionFr" rows="2" required></textarea>
          </label>
          <label>
            {{ t("admin.location") }} (FR)
            <input v-model="sortingDraft.locationFr" type="text" />
          </label>
          <label>
            {{ t("admin.availability") }} (FR)
            <input v-model="sortingDraft.availabilityFr" type="text" />
          </label>
          <label>
            {{ t("admin.examples") }} (FR)
            <input v-model="sortingDraft.examplesFr" type="text" />
          </label>
          <label>
            {{ t("admin.keywords") }} (FR)
            <input v-model="sortingDraft.keywordsFr" type="text" />
          </label>

          <label>
            {{ t("admin.nameEn") }}
            <input v-model="sortingDraft.nameEn" type="text" maxlength="255" required />
          </label>
          <label>
            {{ t("admin.instruction") }} (EN)
            <textarea v-model="sortingDraft.instructionEn" rows="2" required></textarea>
          </label>
          <label>
            {{ t("admin.location") }} (EN)
            <input v-model="sortingDraft.locationEn" type="text" />
          </label>
          <label>
            {{ t("admin.availability") }} (EN)
            <input v-model="sortingDraft.availabilityEn" type="text" />
          </label>
          <label>
            {{ t("admin.examples") }} (EN)
            <input v-model="sortingDraft.examplesEn" type="text" />
          </label>
          <label>
            {{ t("admin.keywords") }} (EN)
            <input v-model="sortingDraft.keywordsEn" type="text" />
          </label>

          <label>
            {{ t("admin.nameZh") }}
            <input v-model="sortingDraft.nameZh" type="text" maxlength="255" required />
          </label>
          <label>
            {{ t("admin.instruction") }} (ZH)
            <textarea v-model="sortingDraft.instructionZh" rows="2" required></textarea>
          </label>
          <label>
            {{ t("admin.location") }} (ZH)
            <input v-model="sortingDraft.locationZh" type="text" />
          </label>
          <label>
            {{ t("admin.availability") }} (ZH)
            <input v-model="sortingDraft.availabilityZh" type="text" />
          </label>
          <label>
            {{ t("admin.examples") }} (ZH)
            <input v-model="sortingDraft.examplesZh" type="text" />
          </label>
          <label>
            {{ t("admin.keywords") }} (ZH)
            <input v-model="sortingDraft.keywordsZh" type="text" />
          </label>

          <div class="admin-form-actions">
            <button type="submit">
              {{ editingSortingId === null ? t("admin.addItem") : t("admin.save") }}
            </button>
            <button v-if="editingSortingId !== null" type="button" @click="cancelSortingEdit">
              {{ t("admin.cancel") }}
            </button>
          </div>
        </form>

        <table class="admin-table" v-if="sortingItems.length">
          <thead>
            <tr>
              <th>{{ t("admin.type") }}</th>
              <th>{{ t("admin.bin") }}</th>
              <th>{{ t("admin.nameFr") }}</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in sortingItems" :key="item.id">
              <td>{{ item.destinationType }}</td>
              <td>{{ item.binColor }}</td>
              <td>{{ sortingName(item) }}</td>
              <td class="admin-row-actions">
                <button type="button" @click="startSortingEdit(item)">{{ t("admin.edit") }}</button>
                <button type="button" @click="deleteSortingItem(item.id)">{{ t("admin.delete") }}</button>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else class="admin-note">{{ t("admin.noSortingItems") }}</p>
      </section>

      <section class="admin-panel">
        <div class="admin-panel-title">
          <h2>{{ t("admin.translations") }}</h2>
        </div>
        <p class="admin-note">
          {{ sortingItems.length }} {{ t("admin.translationsSummary") }}
        </p>
      </section>

      <section class="admin-panel">
        <div class="admin-panel-title">
          <h2>{{ t("admin.notices") }}</h2>
        </div>

        <p v-if="noticeError" class="auth-error">{{ noticeError }}</p>

        <p v-if="editingNoticeId !== null" class="admin-note">
          {{ t("admin.editing") }} #{{ editingNoticeId }}
        </p>

        <form class="admin-form-grid" @submit.prevent="saveNotice">
          <label>
            {{ t("admin.startsOn") }}
            <input v-model="noticeDraft.startsOn" type="date" required />
          </label>
          <label>
            {{ t("admin.endsOn") }}
            <input v-model="noticeDraft.endsOn" type="date" required />
          </label>
          <label>
            {{ t("admin.nameFr") }}
            <input v-model="noticeDraft.titleFr" type="text" maxlength="255" required />
          </label>
          <label>
            {{ t("admin.nameEn") }}
            <input v-model="noticeDraft.titleEn" type="text" maxlength="255" required />
          </label>
          <label>
            {{ t("admin.nameZh") }}
            <input v-model="noticeDraft.titleZh" type="text" maxlength="255" required />
          </label>
          <label>
            {{ t("admin.noticeBody") }} (FR)
            <textarea v-model="noticeDraft.bodyFr" rows="2" required></textarea>
          </label>
          <label>
            {{ t("admin.noticeBody") }} (EN)
            <textarea v-model="noticeDraft.bodyEn" rows="2" required></textarea>
          </label>
          <label>
            {{ t("admin.noticeBody") }} (ZH)
            <textarea v-model="noticeDraft.bodyZh" rows="2" required></textarea>
          </label>
          <label>
            {{ t("admin.sourceUrl") }}
            <input v-model="noticeDraft.sourceUrl" type="url" />
          </label>
          <label class="admin-checkbox">
            <input v-model="noticeDraft.active" type="checkbox" />
            {{ t("admin.active") }}
          </label>
          <div class="admin-form-actions">
            <button type="submit">
              {{ editingNoticeId === null ? t("admin.publishNotice") : t("admin.save") }}
            </button>
            <button v-if="editingNoticeId !== null" type="button" @click="cancelNoticeEdit">
              {{ t("admin.cancel") }}
            </button>
          </div>
        </form>

        <table class="admin-table" v-if="notices.length">
          <thead>
            <tr>
              <th>{{ t("admin.startsOn") }}</th>
              <th>{{ t("admin.endsOn") }}</th>
              <th>{{ t("admin.noticeTitle") }}</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="notice in notices" :key="notice.id">
              <td>{{ notice.startsOn }}</td>
              <td>{{ notice.endsOn }}</td>
              <td>{{ noticeTitle(notice) }}</td>
              <td class="admin-row-actions">
                <button type="button" @click="startNoticeEdit(notice)">{{ t("admin.edit") }}</button>
                <button type="button" @click="deleteNotice(notice.id)">{{ t("admin.delete") }}</button>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else class="admin-note">{{ t("admin.noNotices") }}</p>
      </section>

      <section class="admin-panel">
        <div class="admin-panel-title">
          <h2>{{ t("admin.holidays") }}</h2>
        </div>

        <p class="admin-note">{{ t("admin.holidaysHint") }}</p>
        <p v-if="holidayError" class="auth-error">{{ holidayError }}</p>

        <p v-if="editingHolidayId !== null" class="admin-note">
          {{ t("admin.editing") }} #{{ editingHolidayId }}
        </p>

        <form class="admin-form-grid" @submit.prevent="saveHoliday">
          <label>
            {{ t("admin.holidayDate") }}
            <input v-model="holidayDraft.holidayDate" type="date" required />
          </label>
          <label>
            {{ t("admin.shiftDays") }}
            <input v-model="holidayDraft.shiftDays" type="number" min="-7" max="7" required />
          </label>
          <label>
            {{ t("admin.sector") }}
            <select v-model="holidayDraft.sector">
              <option v-for="sector in sectors" :key="sector.code" :value="sector.code">
                {{ sectorLabel(sector.code) }}
              </option>
            </select>
          </label>
          <label>
            {{ t("admin.nameFr") }}
            <input v-model="holidayDraft.nameFr" type="text" maxlength="200" required />
          </label>
          <label>
            {{ t("admin.nameEn") }}
            <input v-model="holidayDraft.nameEn" type="text" maxlength="200" required />
          </label>
          <label>
            {{ t("admin.nameZh") }}
            <input v-model="holidayDraft.nameZh" type="text" maxlength="200" required />
          </label>
          <label>
            {{ t("admin.sourceUrl") }}
            <input v-model="holidayDraft.sourceUrl" type="url" />
          </label>
          <label class="admin-checkbox">
            <input v-model="holidayDraft.active" type="checkbox" />
            {{ t("admin.active") }}
          </label>
          <div class="admin-form-actions">
            <button type="submit">
              {{ editingHolidayId === null ? t("admin.addHoliday") : t("admin.save") }}
            </button>
            <button v-if="editingHolidayId !== null" type="button" @click="cancelHolidayEdit">
              {{ t("admin.cancel") }}
            </button>
          </div>
        </form>

        <table class="admin-table" v-if="holidays.length">
          <thead>
            <tr>
              <th>{{ t("admin.holidayDate") }}</th>
              <th>{{ t("admin.holidayName") }}</th>
              <th>{{ t("admin.shiftDays") }}</th>
              <th>{{ t("admin.sector") }}</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="holiday in holidays" :key="holiday.id">
              <td>{{ holiday.holidayDate }}</td>
              <td>{{ holidayName(holiday) }}</td>
              <td>{{ holiday.shiftDays }}</td>
              <td>{{ sectorLabel(holiday.sector) }}</td>
              <td class="admin-row-actions">
                <button type="button" @click="startHolidayEdit(holiday)">{{ t("admin.edit") }}</button>
                <button type="button" @click="deleteHoliday(holiday.id)">{{ t("admin.delete") }}</button>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else class="admin-note">{{ t("admin.noHolidays") }}</p>
      </section>
    </div>
  </section>
</template>
