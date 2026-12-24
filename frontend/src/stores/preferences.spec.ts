import { beforeEach, describe, expect, it } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { usePreferenceStore } from "./preferences";

const STORAGE_KEY = "tri-rive-nord.preferences";

/**
 * Language and sector decide what every page shows, and they are read from
 * localStorage before anything is rendered — so what happens when that value
 * is not what the app expects is a startup question, not an edge case.
 */
describe("preference store", () => {
  beforeEach(() => {
    localStorage.clear();
    setActivePinia(createPinia());
  });

  it("starts French, north, reminders on", () => {
    const preferences = usePreferenceStore();

    expect(preferences.language).toBe("fr");
    expect(preferences.sector).toBe("north");
    expect(preferences.remindersEnabled).toBe(true);
  });

  it("persists each change so a reload keeps it", () => {
    const preferences = usePreferenceStore();
    preferences.setLanguage("zh");
    preferences.setSector("south");
    preferences.setRemindersEnabled(false);

    setActivePinia(createPinia());
    const reloaded = usePreferenceStore();

    expect(reloaded.language).toBe("zh");
    expect(reloaded.sector).toBe("south");
    expect(reloaded.remindersEnabled).toBe(false);
  });

  it("fills in anything a stored value is missing", () => {
    // A preference written by an older version of the app, before a field
    // existed. Reading it must not leave that field undefined.
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ language: "en" }));

    const preferences = usePreferenceStore();

    expect(preferences.language).toBe("en");
    expect(preferences.sector).toBe("north");
    expect(preferences.remindersEnabled).toBe(true);
  });

  it("treats a sector saved before guesses were marked as the resident's choice", () => {
    // Every returning resident would otherwise be told their sector is a guess.
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ language: "fr", municipality: "blainville", sector: "south" }));
    expect(usePreferenceStore().sectorAssumed).toBe(false);
  });

  it("treats an old save still on the starting sector, or without one, as a guess", () => {
    // Changing only the language used to save the default sector with it.
    for (const saved of [{ language: "en", municipality: "blainville", sector: "north" }, { language: "en" }, null]) {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(saved));
      setActivePinia(createPinia());
      expect(usePreferenceStore().sector).toBe("north");
      expect(usePreferenceStore().sectorAssumed).toBe(true);
    }
  });

  it("starts a brand-new browser on a guess", () => {
    expect(usePreferenceStore().sectorAssumed).toBe(true);
  });

  it("remembers a guess across reloads", () => {
    usePreferenceStore().assumeSector("north");
    setActivePinia(createPinia());
    expect(usePreferenceStore().sectorAssumed).toBe(true);
  });

  it("falls back to the defaults when the stored value is not readable", () => {
    // Anything can end up in localStorage: a half-written value, a key reused
    // by something else, a browser extension. The auth store already guards
    // against it; this one did not, and an unparseable string took the whole
    // application down at startup rather than costing a resident their
    // language setting.
    localStorage.setItem(STORAGE_KEY, "{not json");

    expect(() => usePreferenceStore()).not.toThrow();
    expect(usePreferenceStore().language).toBe("fr");
  });
});
