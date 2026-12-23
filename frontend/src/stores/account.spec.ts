import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { flushPromises, mount } from "@vue/test-utils";
import SettingsView from "../views/SettingsView.vue";
import LoginView from "../views/LoginView.vue";
import { deferred, town } from "../testing";
import { useAccountStore } from "./account";
import { useAuthStore } from "./auth";
import { useMunicipalityStore } from "./municipality";
import { usePreferenceStore } from "./preferences";

const get = vi.fn();
const put = vi.fn();
const post = vi.fn();

vi.mock("../api/client", () => ({
  api: {
    get: (...args: unknown[]) => get(...args),
    put: (...args: unknown[]) => put(...args),
    post: (...args: unknown[]) => post(...args),
    delete: vi.fn()
  },
  ApiError: class ApiError extends Error {}
}));

vi.mock("vue-router", () => ({ useRouter: () => ({ push: vi.fn() }) }));

const session = { token: "t", userId: 1, email: "a@b.c", role: "USER" as const };
const blainvilleAccount = { municipality: "blainville", sector: "south", languageCode: "fr", reminderEnabled: true };

/**
 * A signed-in resident's settings and their account.
 *
 * Every save used to be refused for want of the town, silently, and the town
 * itself never left the browser: notices went by an account still on Blainville.
 */
describe("account settings", () => {
  beforeEach(() => {
    localStorage.clear();
    setActivePinia(createPinia());
    get.mockReset().mockResolvedValue(blainvilleAccount);
    put.mockReset().mockResolvedValue(undefined);
    post.mockReset().mockResolvedValue(session);
    const municipalities = useMunicipalityStore();
    municipalities.all = [town("blainville", ["north", "south"]), town("rosemere", ["secteur-1", "secteur-2"])];
    municipalities.loaded = true;
  });

  const signIn = () => useAuthStore().setSession(session);

  it("saves the town with everything else, which the server requires", async () => {
    signIn();
    const wrapper = mount(SettingsView);
    await flushPromises();

    await wrapper.findAll("select")[0]!.setValue("en");
    await flushPromises();

    expect(put).toHaveBeenLastCalledWith("/preferences", {
      municipality: "blainville", sector: "south", sectorAssumed: false, languageCode: "en", reminderEnabled: true
    });
    expect(wrapper.text()).toContain("Preferences synced");
  });

  it("does not claim to be synced when the save failed, and sends it again", async () => {
    signIn();
    put.mockRejectedValue(new Error("400"));
    const wrapper = mount(SettingsView);
    await flushPromises();
    await wrapper.findAll("select")[0]!.setValue("en");
    await flushPromises();

    expect(useAccountStore().status).toBe("failed");
    expect(wrapper.text()).not.toContain("Preferences synced");

    // Coming back to the page must not undo the unsaved change.
    put.mockResolvedValue(undefined);
    get.mockClear();
    mount(SettingsView);
    await flushPromises();
    expect(get).not.toHaveBeenCalledWith("/preferences");
    expect(usePreferenceStore().language).toBe("en");
    expect(useAccountStore().status).toBe("saved");
  });

  it("applies the account's sector together with the town it belongs to", async () => {
    const preferences = usePreferenceStore();
    useMunicipalityStore().select("rosemere");
    preferences.setSector("secteur-2");
    signIn();

    mount(SettingsView);
    await flushPromises();

    expect([preferences.municipality, preferences.sector]).toEqual(["blainville", "south"]);
  });

  it("saves the town when it is switched, and nothing when signed out", async () => {
    const municipalities = useMunicipalityStore();
    municipalities.select("rosemere");
    await flushPromises();
    expect(put).not.toHaveBeenCalled();

    municipalities.select("blainville");
    signIn();
    municipalities.select("rosemere");
    await flushPromises();
    expect(put).toHaveBeenCalledTimes(1);
    // Rosemère has two sectors, so the first is only a guess, and says so.
    expect(put.mock.calls[0]![1]).toMatchObject({ municipality: "rosemere", sector: "secteur-1", sectorAssumed: true });
  });

  it("ends on the last town chosen, however slowly the saves answer", async () => {
    signIn();
    const first = deferred<void>();
    put.mockReturnValueOnce(first.promise);
    const municipalities = useMunicipalityStore();
    municipalities.select("rosemere");
    municipalities.select("blainville");
    municipalities.select("rosemere");
    usePreferenceStore().setSector("secteur-2");
    expect(put).toHaveBeenCalledTimes(1);

    first.resolve();
    await flushPromises();
    expect(put).toHaveBeenCalledTimes(2);
    expect(put.mock.calls[1]![1]).toMatchObject({ municipality: "rosemere", sector: "secteur-2" });
  });

  it("keeps a town chosen while the account was still being read", async () => {
    signIn();
    const remote = deferred<typeof blainvilleAccount>();
    get.mockReturnValueOnce(remote.promise);
    const pulled = useAccountStore().pull();
    useMunicipalityStore().select("rosemere");
    remote.resolve(blainvilleAccount);
    await pulled;
    expect(usePreferenceStore().municipality).toBe("rosemere");
  });

  it("registers with the town already chosen in the header", async () => {
    useMunicipalityStore().select("rosemere");
    usePreferenceStore().setSector("secteur-2");
    const wrapper = mount(LoginView);
    await wrapper.find("button.link-button").trigger("click");
    await wrapper.find("form").trigger("submit");
    await flushPromises();

    expect(post).toHaveBeenCalledWith("/auth/register", expect.objectContaining({
      municipality: "rosemere", sector: "secteur-2", sectorAssumed: false, languageCode: "fr", reminderEnabled: true
    }));
  });

  it("keeps a guessed sector a guess after it comes back from the account", async () => {
    // Saved after switching town, then read back on another device: applied
    // as a choice, the home page stopped warning that the dates might be
    // another street's.
    get.mockResolvedValue({ municipality: "rosemere", sector: "secteur-1", sectorAssumed: true,
      languageCode: "fr", reminderEnabled: true });
    signIn();
    await useAccountStore().pull();

    const preferences = usePreferenceStore();
    expect([preferences.municipality, preferences.sector]).toEqual(["rosemere", "secteur-1"]);
    expect(preferences.sectorAssumed).toBe(true);
  });

  it("treats the account's sector as chosen when it says so", async () => {
    useMunicipalityStore().select("rosemere");
    get.mockResolvedValue({ municipality: "rosemere", sector: "secteur-1", sectorAssumed: false,
      languageCode: "fr", reminderEnabled: true });
    signIn();
    await useAccountStore().pull();

    expect(usePreferenceStore().sectorAssumed).toBe(false);
  });

  it("keeps the sector chosen here when the account only has a guess, and saves it", async () => {
    const preferences = usePreferenceStore();
    const guess = { municipality: "blainville", sector: "north", sectorAssumed: true, languageCode: "en", reminderEnabled: false };
    get.mockResolvedValue(guess);
    signIn();
    for (const chosen of ["south", "north"]) {
      preferences.setSector(chosen);
      await useAccountStore().pull();
      expect([preferences.sector, preferences.sectorAssumed]).toEqual([chosen, false]);
      expect(put).toHaveBeenLastCalledWith("/preferences", { ...guess, sector: chosen, sectorAssumed: false });
    }
  });

  it("does not confirm the account's guess with the same sector from an old save", async () => {
    localStorage.setItem("tri-rive-nord.preferences", JSON.stringify({ municipality: "blainville", sector: "south" }));
    setActivePinia(createPinia());
    get.mockResolvedValue({ ...blainvilleAccount, sectorAssumed: true });
    signIn();
    await useAccountStore().pull();
    expect(usePreferenceStore().sectorAssumed).toBe(true);
    expect(put).not.toHaveBeenCalled();
  });

  it("shows the account's town after signing in", async () => {
    useMunicipalityStore().select("rosemere");
    const wrapper = mount(LoginView);
    await wrapper.find("form").trigger("submit");
    await flushPromises();
    expect(usePreferenceStore().municipality).toBe("blainville");
    expect(usePreferenceStore().sector).toBe("south");
  });
});
