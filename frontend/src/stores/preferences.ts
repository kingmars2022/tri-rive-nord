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
  /**
   * True when `sectorAssumed` was worked out from a save made before the app
   * recorded it, until the sector is next set. Such a "choice" is likely, not
   * certain.
   */
  sectorInferred: boolean;
  remindersEnabled: boolean;
};

const storageKey = "tri-rive-nord.preferences";

/** Where a browser starts before anybody has chosen anything. */
export const startingTown = "blainville";
const startingSector = "north";

function loadPreferences(): PreferenceState {
  const fallback: PreferenceState = {
    language: "fr",
    municipality: startingTown,
    sector: startingSector,
    sectorAssumed: true,
    sectorInferred: false,
    remindersEnabled: true
  };

  const raw = localStorage.getItem(storageKey);
  if (!raw) {
    return fallback;
  }

  try {
    const saved = JSON.parse(raw);
    if (typeof saved?.sector !== "string") {
      return { ...fallback, ...saved, sector: startingSector, sectorAssumed: true, sectorInferred: false };
    }
    if (typeof saved.sectorAssumed === "boolean") {
      return { ...fallback, ...saved };
    }
    // Saved before the app could tell a guess from a choice. Every change
    // saved everything, so the starting sector may never have been chosen;
    // any other one probably was. The guess made after switching town needs
    // the town's sectors to recognise: see the municipality store's load.
    const state = { ...fallback, ...saved, sectorInferred: true };
    state.sectorAssumed = state.municipality === startingTown && state.sector === startingSector;
    return state;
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
      this.sectorInferred = false;
      this.save();
    },
    /** The application's guess, until the resident chooses. */
    assumeSector(sector: Sector) {
      this.sector = sector;
      this.sectorAssumed = true;
      this.sectorInferred = false;
      this.save();
    },
    setRemindersEnabled(enabled: boolean) {
      this.remindersEnabled = enabled;
      this.save();
    }
  }
});

