import { defineStore } from "pinia";
import { ref } from "vue";
import { api } from "../api/client";
import type { Language } from "../i18n/messages";
import { useAuthStore } from "./auth";
import { useMunicipalityStore } from "./municipality";
import { usePreferenceStore, type Sector } from "./preferences";

/** The settings as the server stores them. The town and its sector always travel together. */
export type AccountPreferences = {
  municipality: string;
  sector: Sector;
  /** The sector is the app's guess, not the resident's answer. */
  sectorAssumed: boolean;
  languageCode: Language;
  reminderEnabled: boolean;
};

/** What this browser has now, in the server's terms. */
export function currentPreferences(): AccountPreferences {
  const preferences = usePreferenceStore();
  return {
    municipality: preferences.municipality,
    sector: preferences.sector,
    sectorAssumed: preferences.sectorAssumed,
    languageCode: preferences.language,
    reminderEnabled: preferences.remindersEnabled
  };
}

/**
 * Keeps a signed-in resident's settings and their account the same.
 *
 * <p>The town used to live only in this browser, and the settings page left
 * it out of what it saved, so every save was refused and nothing said so.
 * Notices are sent by the account's town, which stayed at the default.
 */
export const useAccountStore = defineStore("account", () => {
  const status = ref<"unknown" | "saved" | "failed">("unknown");
  let changes = 0;
  let saving: Promise<void> | null = null;

  async function saveUntilCurrent() {
    let sent: number;
    do {
      sent = changes;
      if (!useAuthStore().isAuthenticated) return;
      // A town with nothing loaded has no sector to save yet.
      if (!usePreferenceStore().sector) return;
      try {
        await api.put<AccountPreferences>("/preferences", currentPreferences());
        status.value = "saved";
      } catch {
        status.value = "failed";
      }
    } while (sent !== changes);
  }

  /**
   * Saves this browser's settings to the account. One request at a time, and
   * always a last one with the latest settings: two at once could arrive in
   * the wrong order and leave the account on the earlier town.
   */
  function push(): Promise<void> {
    if (!useAuthStore().isAuthenticated) return Promise.resolve();
    changes++;
    saving ??= saveUntilCurrent().finally(() => (saving = null));
    return saving;
  }

  /** Applies the account's settings here, unless the resident changes something meanwhile. */
  async function pull(): Promise<void> {
    if (!useAuthStore().isAuthenticated) return;
    const before = changes;
    let remote: AccountPreferences;
    try {
      remote = await api.get<AccountPreferences>("/preferences");
    } catch {
      return;
    }
    if (before !== changes) return;

    const preferences = usePreferenceStore();
    // Missing from an older server: what it stored was a real choice.
    const assumed = remote.sectorAssumed === true;
    const same =
      remote.municipality === preferences.municipality &&
      remote.sector === preferences.sector &&
      assumed === preferences.sectorAssumed;
    // The account only guessed and this browser has the resident's answer for
    // the same town: the answer wins, and the account learns it. An inferred
    // answer equal to the guess may just be that guess, read back earlier.
    const answeredHere =
      assumed &&
      remote.municipality === preferences.municipality &&
      preferences.sector !== "" &&
      !preferences.sectorAssumed &&
      !(preferences.sectorInferred && preferences.sector === remote.sector);
    preferences.setLanguage(remote.languageCode);
    preferences.setRemindersEnabled(remote.reminderEnabled);
    if (answeredHere) return push();
    if (!same) {
      preferences.setMunicipality(remote.municipality);
      // A guess stays a guess: applied as a choice, the home page's warning
      // went away and nothing said the dates might be another street's.
      if (assumed) preferences.assumeSector(remote.sector);
      else preferences.setSector(remote.sector);
      const municipalities = useMunicipalityStore();
      if (municipalities.loaded) municipalities.ensureValidSector();
    }
    status.value = "saved";
  }

  /** Brings the two together: what could not be saved is sent again before anything is read back. */
  function sync(): Promise<void> {
    return status.value === "failed" || saving ? push() : pull();
  }

  function reset() {
    status.value = "unknown";
  }

  return { status, push, pull, sync, reset };
});
