/** Pure image geometry shared by the editor and exported page. Coordinates are normalized. */
export type Rectangle = [number, number, number, number];
export const MAX_IMAGES = 16,
  MAX_PAGES = 16,
  MIN_SIZE = 0.1,
  MIN_GAP = 0.015;
export const fullCrop = (): Rectangle => [0, 0, 1, 1];
export const clamp = (n: number, min: number, max: number) =>
  Math.min(max, Math.max(min, n));

/** Resize or move a crop while preserving its minimum extent and source bounds.
 * @param {Rectangle} crop @param {string} handle @param {number} dx @param {number} dy
 * @returns {Rectangle} */
export function moveCrop(
  crop: Rectangle,
  handle: string,
  dx: number,
  dy: number,
): Rectangle {
  let [l, t, r, b] = crop;
  if (handle === "move") {
    dx = clamp(dx, -l, 1 - r);
    dy = clamp(dy, -t, 1 - b);
    return [l + dx, t + dy, r + dx, b + dy];
  }
  if (handle.includes("w")) l = clamp(l + dx, 0, r - MIN_SIZE);
  if (handle.includes("e")) r = clamp(r + dx, l + MIN_SIZE, 1);
  if (handle.includes("n")) t = clamp(t + dy, 0, b - MIN_SIZE);
  if (handle.includes("s")) b = clamp(b + dy, t + MIN_SIZE, 1);
  return [l, t, r, b];
}
/** Equal normalized subdivisions; changing count resets page index in the caller. @param {number} count */
export function even(count: number): number[] {
  count = clamp(Math.round(count), 1, MAX_PAGES);
  return Array.from({ length: count - 1 }, (_, i) => (i + 1) / count);
}
/** Move one divider without crossing its neighbors. @param {number[]} cuts @param {number} i @param {number} p */
export function moveCut(cuts: number[], i: number, p: number) {
  const next = [...cuts];
  next[i] = clamp(
    p,
    (cuts[i - 1] ?? 0) + MIN_GAP,
    (cuts[i + 1] ?? 1) - MIN_GAP,
  );
  return next;
}
/** Round crop edges and allocate shared overlap rows exactly as Android PageLayout.
 * @param {Rectangle} crop @param {number[]} cuts @param {number} overlap
 * @param {number} index @param {number} width @param {number} height
 * @returns {Rectangle} */
export function bounds(
  crop: Rectangle,
  cuts: number[],
  overlap: number,
  index: number,
  width: number,
  height: number,
): Rectangle {
  const l = clamp(Math.round(crop[0] * width), 0, width - 1),
    t = clamp(Math.round(crop[1] * height), 0, height - 1);
  const r = clamp(Math.round(crop[2] * width), l + 1, width),
    b = clamp(Math.round(crop[3] * height), t + 1, height);
  const h = b - t,
    count = cuts.length + 1,
    edges = [0];
  cuts.forEach((c, i) =>
    edges.push(
      clamp(
        Math.round(h * c),
        edges[edges.length - 1] + (h >= count ? 1 : 0),
        h - (h >= count ? count - i - 1 : 0),
      ),
    ),
  );
  edges.push(h);
  /** @param {number} i */
  const shared = (i: number) =>
    Math.round(
      (Math.min(edges[i] - edges[i - 1], edges[i + 1] - edges[i]) * overlap) /
        100,
    );
  const top = clamp(
    edges[index] - (index ? Math.floor(shared(index) / 2) : 0),
    0,
    h - 1,
  );
  const bottom = clamp(
    edges[index + 1] +
      (index < count - 1 ? Math.ceil(shared(index + 1) / 2) : 0),
    top + 1,
    h,
  );
  return [l, t + top, r, t + bottom];
}
/** Flatten per-image pages in selection order, independent of the edited image. @param {{cuts:number[]}[]} images */
export function flatten(images: readonly { cuts: number[] }[]) {
  return images.flatMap((image, i) =>
    Array.from({ length: image.cuts.length + 1 }, (_, page) => ({
      image: i,
      page,
    })),
  );
}
/** Limit the rendered page without creating a giant concatenated bitmap. @param {number} w @param {number} h */
export function outputSize(w: number, h: number): [number, number] {
  const s = Math.min(1, 2048 / Math.max(w, h));
  return [Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s))];
}
