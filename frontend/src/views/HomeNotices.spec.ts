import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { flushPromises, mount, RouterLinkStub } from "@vue/test-utils";
import HomeView from "./HomeView.vue";
import { useAuthStore } from "../stores/auth";
import { useMunicipalityStore } from "../stores/municipality";
import { usePreferenceStore } from "../stores/preferences";
import { town } from "../testing";

const get = vi.fn();
const post = vi.fn();

vi.mock("../api/client", () => ({
  api: {
    get: (...args: unknown[]) => get(...args),
    post: (...args: unknown[]) => post(...args),
    put: vi.fn(),
    delete: vi.fn()
  },
  ApiError: class ApiError extends Error {}
}));

const words = (title: string) => ({
  titleFr: title, titleEn: title, titleZh: title, bodyFr: "", bodyEn: "", bodyZh: ""
});
const collection = (collectionDate: string) => ({
  id: 1, collectionDate, sector: "north", collectionType: "garbage", binColor: "black",
  noteFr: null, noteEn: null, noteZh: null, sourceUrl: null
});

describe("HomeView notices and the day", () => {
  let active: unknown[];
  let inbox: unknown[];
  let collections: unknown[];

  beforeEach(() => {
    localStorage.clear();
    setActivePinia(createPinia());
    active = [];
    inbox = [];
    collections = [];
    post.mockReset().mockResolvedValue({ unread: 0 });
    get.mockReset().mockImplementation(async (path: string) =>
      path === "/notices/active" ? active : path === "/notifications" ? inbox : collections);
    const municipalities = useMunicipalityStore();
    municipalities.all = [town("blainville", ["north", "south"])];
    municipalities.loaded = true;
  });
  afterEach(() => vi.useRealTimers());

  const signIn = () => useAuthStore().setSession({ token: "t", userId: 1, email: "r@test.local", role: "USER" });
  async function home() {
    const wrapper = mount(HomeView, { global: { stubs: { RouterLink: RouterLinkStub } } });
    await flushPromises();
    return wrapper;
  }
  const titles = (wrapper: Awaited<ReturnType<typeof home>>) =>
    wrapper.findAll(".notice-inbox strong").map((n) => n.text());

  it("shows the town's notices without an account, and keeps a closed one closed", async () => {
    active = [{ id: 7, ...words("Tempête") }];
    const wrapper = await home();
    expect(titles(wrapper)).toEqual(["Tempête"]);
    expect(get).not.toHaveBeenCalledWith("/notifications");

    await wrapper.find(".notice-inbox button").trigger("click");
    expect(titles(wrapper)).toEqual([]);
    wrapper.unmount();
    expect(titles(await home())).toEqual([]);
  });

  it("shows one card for a notice in the inbox, none once read, and those older than the account", async () => {
    signIn();
    active = [{ id: 7, ...words("Reçu") }, { id: 8, ...words("Lu") }, { id: 9, ...words("Avant le compte") }];
    inbox = [
      { id: 70, noticeId: 7, readAt: null, ...words("Reçu") },
      { id: 80, noticeId: 8, readAt: "2026-12-01T00:00:00Z", ...words("Lu") }
    ];
    const wrapper = await home();
    expect(titles(wrapper)).toEqual(["Reçu", "Avant le compte"]);

    await wrapper.find(".notice-inbox button").trigger("click");
    await flushPromises();
    expect(post).toHaveBeenCalledWith("/notifications/70/read");
    expect(titles(wrapper)).toEqual(["Avant le compte"]);
  });

  it("shows none to a resident who turned notices off", async () => {
    active = [{ id: 7, ...words("Tempête") }];
    usePreferenceStore().setRemindersEnabled(false);
    expect(titles(await home())).toEqual([]);
  });

  it("turns tomorrow into today on a page left open overnight", async () => {
    vi.useFakeTimers({ toFake: ["Date", "setInterval", "clearInterval"] });
    vi.setSystemTime(new Date(2027, 0, 12, 23, 59, 30));
    collections = [collection("2027-01-13")];
    const wrapper = await home();
    expect(wrapper.find(".notice .eyebrow").text()).toBe("Demain");

    vi.advanceTimersByTime(60_000);
    await flushPromises();
    expect(wrapper.find(".notice .eyebrow").text()).toBe("Aujourd'hui");
    wrapper.unmount();
  });
});
