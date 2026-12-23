import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { flushPromises, mount, RouterLinkStub } from "@vue/test-utils";
import AdminView from "./AdminView.vue";
import HomeView from "./HomeView.vue";
import SortingView from "./SortingView.vue";
import { useMunicipalityStore } from "../stores/municipality";
import { usePreferenceStore } from "../stores/preferences";
import { deferred, town } from "../testing";

const get = vi.fn();
const post = vi.fn();
const planWithAgent = vi.fn();

vi.mock("../api/client", () => ({
  api: {
    get: (...args: unknown[]) => get(...args),
    post: (...args: unknown[]) => post(...args),
    put: vi.fn(),
    delete: vi.fn()
  },
  ApiError: class ApiError extends Error {}
}));

vi.mock("../api/agent", () => ({
  planWithAgent: (...args: unknown[]) => planWithAgent(...args),
  executeAgentPlan: vi.fn()
}));

const collection = (id: number, collectionDate: string, collectionType: string, binColor: string) => ({
  id, collectionDate, sector: "x", collectionType, binColor, noteFr: null, noteEn: null, noteZh: null, sourceUrl: null
});

const card = (id: number, name: string) => {
  const text = { name, instruction: "", examples: [], location: null, availability: null };
  return { id, itemKey: name, keywordsFr: [], keywordsEn: [], keywordsZh: [], destinationType: "garbage", binColor: "black", sourceUrl: null, fr: text, en: text, zh: text };
};

/** No page may show one town's answer under another town's name. */
describe("switching town", () => {
  beforeEach(() => {
    localStorage.clear();
    setActivePinia(createPinia());
    get.mockReset().mockResolvedValue([]);
    post.mockReset();
    planWithAgent.mockReset();
    const municipalities = useMunicipalityStore();
    municipalities.all = [
      town("blainville", ["north", "south"]),
      town("boisbriand", ["a-mardi", "a-vendredi"]),
      town("rosemere", ["secteur-1", "secteur-2"])
    ];
    municipalities.loaded = true;
  });

  const home = () => mount(HomeView, { global: { stubs: { RouterLink: RouterLinkStub } } });

  it("ignores the calendar of a town already left, however late it arrives", async () => {
    const wrapper = home();
    await flushPromises();
    const boisbriand = deferred<unknown>();
    const rosemere = deferred<unknown>();
    get.mockImplementation((path: string) =>
      path.includes("sector=a-mardi") ? boisbriand.promise : path.includes("sector=secteur-1") ? rosemere.promise : Promise.resolve([]));

    useMunicipalityStore().select("boisbriand");
    await flushPromises();
    useMunicipalityStore().select("rosemere");
    await flushPromises();
    rosemere.resolve([collection(2, "2030-01-02", "recycling", "blue")]);
    await flushPromises();
    boisbriand.resolve([collection(1, "2030-01-01", "garbage", "black")]);
    await flushPromises();

    expect(wrapper.find(".notice h1").text()).toBe("Bac bleu");
    expect(wrapper.text()).not.toContain("Bac noir");
  });

  it("announces every bin of the next date, and lists only later dates below", async () => {
    get.mockResolvedValue([
      collection(1, "2030-01-01", "garbage", "black"),
      collection(2, "2030-01-01", "recycling", "blue"),
      collection(3, "2030-01-08", "organic", "brown")
    ]);
    const wrapper = home();
    await flushPromises();

    expect(wrapper.findAll(".notice h1").map((h) => h.text())).toEqual(["Bac noir", "Bac bleu"]);
    expect(wrapper.find(".notice").text()).toContain("Sortez les bacs");
    expect(wrapper.findAll(".bin-card")).toHaveLength(1);
    expect(wrapper.find(".bin-card").text()).toContain("Bac brun");
  });

  it("names the sector, and says when nobody chose it", async () => {
    get.mockResolvedValue([collection(1, "2030-01-01", "garbage", "black")]);
    const wrapper = home();
    useMunicipalityStore().select("boisbriand");
    await flushPromises();

    expect(wrapper.find(".sector-line").text()).toContain("fr a-mardi");
    expect(wrapper.find(".sector-assumed").exists()).toBe(true);

    await wrapper.find(".sector-assumed button").trigger("click");
    expect(wrapper.find(".sector-assumed").exists()).toBe(false);
    expect(wrapper.find(".sector-line").text()).toContain("fr a-mardi");

    setActivePinia(createPinia());
    expect(usePreferenceStore().sectorAssumed).toBe(false);
  });

  it("asks again after another switch, even where the code is the same", () => {
    const municipalities = useMunicipalityStore();
    const preferences = usePreferenceStore();
    municipalities.all = [town("one", ["a", "b"]), town("two", ["a", "b"])];
    municipalities.select("one");
    preferences.setSector("b");
    municipalities.select("two");
    expect([preferences.sector, preferences.sectorAssumed]).toEqual(["a", true]);
  });

  it("reloads the sorting guide and drops the answer on screen and the one on its way", async () => {
    get.mockImplementation(async (path: string) =>
      path === "/photos/status" ? { enabled: false } : [card(1, usePreferenceStore().municipality + " guide")]);
    const wrapper = mount(SortingView);
    await flushPromises();
    expect(wrapper.text()).toContain("blainville guide");

    const late = deferred<unknown>();
    post.mockReturnValue(late.promise);
    await wrapper.find(".assistant-form input").setValue("pizza");
    await wrapper.find(".assistant-form").trigger("submit");
    useMunicipalityStore().select("rosemere");
    late.resolve({ answer: "Blainville: bac brun", grounded: true, provider: "template", sources: [] });
    await flushPromises();

    expect(wrapper.text()).toContain("rosemere guide");
    expect(wrapper.text()).not.toContain("blainville guide");
    expect(wrapper.text()).not.toContain("Blainville: bac brun");
  });

  it("drops an agent plan that comes back after the switch", async () => {
    get.mockImplementation(async (path: string) =>
      path.startsWith("/admin/collections") ? { items: [], page: 0, size: 25, total: 0 } : []);
    const plan = deferred<unknown>();
    planWithAgent.mockReturnValue(plan.promise);
    const wrapper = mount(AdminView);
    await flushPromises();
    const vm = wrapper.vm as unknown as {
      agentInstruction: string; agentPlan: unknown; agentPlanning: boolean; proposePlan(): Promise<void>;
    };
    vm.agentInstruction = "move Thursday's pickup";
    const asked = vm.proposePlan();
    expect(vm.agentPlanning).toBe(true);

    useMunicipalityStore().select("rosemere");
    await flushPromises();
    plan.resolve({ planId: "p", summary: "Blainville", steps: [] });
    await asked;
    await flushPromises();

    expect(vm.agentPlan).toBeNull();
    expect(vm.agentPlanning).toBe(false);
  });
});
