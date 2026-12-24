import type { Municipality } from "./api/municipalities";

/** A town for tests, with the wildcard sector every town lists first. */
export function town(slug: string, sectorCodes: string[]): Municipality {
  return {
    slug,
    name: slug,
    sourceUrl: null,
    calendarVerified: true,
    guideVerified: true,
    sectors: ["all", ...sectorCodes].map((code) => ({ code, nameFr: `fr ${code}`, nameEn: `en ${code}`, nameZh: `zh ${code}` })),
    hasStreetDirectory: false,
    binsOutFrom: "18:00",
    binsOutBy: "07:00",
    binsInBy: "22:00"
  };
}

/** A promise the test settles when it chooses, for answers that arrive late. */
export function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((yes, no) => {
    resolve = yes;
    reject = no;
  });
  return { promise, resolve, reject };
}
