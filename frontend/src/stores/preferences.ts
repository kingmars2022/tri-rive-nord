import { defineStore } from "pinia";
import type { Language } from "../i18n/messages";

/**
 * A sector code, not a fixed set.
 *
 * <p>This was `"north" | "south"`, which is Blainville's two halves of
 * boulevard de la Seigneurie. Sectors belong to a city now, so the valid
 * values arrive with the city rather than being known at compile time; the
 * municipality store is what keeps this in step with the city on screen.
 */
export type Sector = string;

type PreferenceState = {
  language: Language;
  /** Slug of the city every page shows. */
  municipality: string;
  sector: Sector;
  /**
   * True while the sector is the application's guess, not the resident's
   * answer. A guess puts the bins out on another street's day, so the home
   * page has to be able to say so.
   */
  sectorAssumed: boolean;
  remindersEnabled: boolean;
};

const storageKey = "tri-rive-nord.preferences";

function loadPreferences(): PreferenceState {
  const fallback: PreferenceState = {
    language: "fr",
    municipality: "blainville",
    sector: "north",
    sectorAssumed: true,
    remindersEnabled: true
  };

  const raw = localStorage.getItem(storageKey);
  if (!raw) {
    return fallback;
  }

  try {
    const saved = JSON.parse(raw);
    // Saved before the app could tell a guess from a choice: the sector was
    // the resident's, and calling it a guess put a warning in front of every
    // returning resident.
    const sectorAssumed = typeof saved?.sectorAssumed === "boolean" ? saved.sectorAssumed : false;
    return { ...fallback, ...saved, sectorAssumed };
  } catch {
    // Anything can end up in localStorage: a half-written value, a key reused
    // by something else, an extension. This runs while the first view is being
    // created, so an unguarded parse took the whole application down at
    // startup - for a stored language setting. The auth store already guarded
    // against it; this one did not.
    return fallback;
  }
}

export const usePreferenceStore = defineStore("preferences", {
  state: (): PreferenceState => loadPreferences(),
  actions: {
    save() {
      localStorage.setItem(storageKey, JSON.stringify(this.$state));
    },
    setLanguage(language: Language) {
      this.language = language;
      this.save();
    },
    setMunicipality(municipality: string) {
      this.municipality = municipality;
      this.save();
    },
    /** The resident's own choice. */
    setSector(sector: Sector) {
      this.sector = sector;
      this.sectorAssumed = false;
      this.save();
    },
    /** The application's guess, until the resident chooses. */
    assumeSector(sector: Sector) {
      this.sector = sector;
      this.sectorAssumed = true;
      this.save();
    },
    setRemindersEnabled(enabled: boolean) {
      this.remindersEnabled = enabled;
      this.save();
    }
  }
});

