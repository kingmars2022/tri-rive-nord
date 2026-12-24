import { expect, it } from "vitest";
import { foldText } from "./text";

it("compares words without case or accents, and leaves Chinese alone", () => {
  expect(foldText("Boîte à pizza SOUILLÉE")).toBe("boite a pizza souillee");
  expect(foldText("Coquilles d'œufs")).toBe("coquilles d'oeufs");
  expect(foldText("披萨盒")).toBe("披萨盒");
});
