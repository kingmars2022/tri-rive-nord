/**
 * Lowercase and without accents, for comparing what was typed with what is
 * written: residents type "boite" and "oeufs" for "boîte" and "œufs".
 */
export function foldText(text: string): string {
  return text.toLocaleLowerCase().normalize("NFD").replace(/\p{M}+/gu, "").replace(/œ/g, "oe").replace(/æ/g, "ae");
}
